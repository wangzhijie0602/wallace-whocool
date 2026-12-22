package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.dto.RenameDemandRecordRequest;
import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.mapper.InventoryMapper;
import com.wallace.whocool.vo.AnalysisReport.Facts;
import java.time.temporal.ChronoUnit;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.vo.DemandModels;
import com.wallace.whocool.vo.PageView;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;
import org.springframework.http.HttpStatus;
import com.wallace.whocool.mapper.DemandRecordMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
public class DemandRecordService {
    private static final int PAGE_SIZE = 10;
    private static final int MAX_STORE_NAME_LENGTH = 46;
    private final DemandRecordMapper mapper;
    private final ManyibaoAccountMapper accounts;
    private final InventoryMapper inventory;
    private final JsonMapper json;

    private final AccessMapper access;
    private final MaterialPriceService prices;

    public DemandRecordService(DemandRecordMapper mapper, ManyibaoAccountMapper accounts, InventoryMapper inventory,
            JsonMapper json, AccessMapper access, MaterialPriceService prices) {
        this.access = access;
        this.prices = prices;
        this.mapper = mapper;
        this.accounts = accounts;
        this.inventory = inventory;
        this.json = json;
    }

    /** 按实际配送日期和门店显示名生成默认名称，保存汇总及台账快照。 */
    long save(ManyibaoAccount account, DemandModels.Snapshot snapshot) {
        var summary = snapshot.summary();
        var dates = summary.sources().stream().map(source -> source.info().deliverDate()).sorted().toList();
        var firstDate = dates.getFirst();
        var lastDate = dates.getLast();
        String range = firstDate.equals(lastDate) ? firstDate.toString() : firstDate + " 至 " + lastDate;
        String name = storeName(account, summary.sources().getFirst().info().storeName()) + " " + range + " 要货";
        return mapper.save(account.ownerId(), account.id(), firstDate, lastDate, name, summary.orderCount(), summary.lineCount(), json.writeValueAsString(snapshot));
    }

    private String storeName(ManyibaoAccount account, String deliveryStoreName) {
        var stores = inventory.stores(account.ownerId(), List.of(account.id()));
        String inventoryStoreName = stores.isEmpty() ? null : stores.getFirst().storeName();
        String name = Stream.of(inventoryStoreName, account.remark(), deliveryStoreName, account.username())
            .filter(Objects::nonNull)
            .map(value -> value.replaceAll("\\p{Cntrl}", " ").strip())
            .filter(value -> !value.isEmpty())
            .findFirst().orElse("门店");
        var prefix = name.codePoints().limit(MAX_STORE_NAME_LENGTH).toArray();
        return new String(prefix, 0, prefix.length);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageView<DemandModels.SavedRecord> list(long owner, long account, int page) {
        requireAccount(owner, account);
        long total = mapper.count(owner, account);
        if (total == 0) {
            return new PageView<>(List.of(), total, page, PAGE_SIZE);
        }
        var rows = mapper.list(owner, account, PAGE_SIZE, (long) (page - 1) * PAGE_SIZE).stream().map(this::savedRecord).toList();
        return new PageView<>(rows, total, page, PAGE_SIZE);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public DemandModels.Snapshot get(long owner, long account, long id) {
        requireAccount(owner, account);
        String snapshot = mapper.snapshot(owner, account, id);
        if (snapshot == null) throw DemandService.missing();
        return json.readValue(snapshot, DemandModels.Snapshot.class);
    }

    /** 数量摘要可存入会话，采购价与共享参考价仅用于本次有权限的终态。 */
    public record AnalysisSnapshot(long id, long version, Facts facts, List<String> prices) { }

    /** 在同一只读事务中读取同店两期快照，不重新同步配送单，也不更新物料价格。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AnalysisSnapshot analysisSnapshot(long owner, long account, long id) {
        requireAccount(owner, account);
        var current = mapper.analysis(owner, account, id);
        if (current == null) throw DemandService.missing();
        var previous = mapper.previous(owner, account, current.start(), ChronoUnit.DAYS.between(current.start(), current.end()));
        boolean showPrices = access.findUserPermissions(owner).contains("goods:price:view");
        var result = DemandAnalysis.compare(json.readValue(current.summary(), DemandModels.Summary.class), current.period(),
                previous == null ? null : json.readValue(previous.summary(), DemandModels.Summary.class),
                previous == null ? null : previous.period(), showPrices, showPrices ? prices.prices() : java.util.Map.of());
        return new AnalysisSnapshot(id, current.version(), result.facts(), result.prices());
    }

    /** 按当前版本更新名称，只在凭证匹配时提交，保留历史快照内容。 */
    @Transactional
    public DemandModels.SavedRecord rename(long owner, long account, long id, RenameDemandRecordRequest request) {
        if (mapper.rename(request.name().strip(), owner, account, id, request.version()) == 1) {
            // 条件更新持有行锁，回查结果包含本次递增的版本。
            return savedRecord(mapper.history(owner, account, id));
        }
        var exists = mapper.exists(owner, account, id);
        if (!Boolean.TRUE.equals(exists)) throw DemandService.missing();
        throw new ApiException(HttpStatus.CONFLICT, "DEMAND_RECORD_CONFLICT", "记录名称已在其他页面更新，请刷新后再重命名");
    }


    private DemandModels.SavedRecord savedRecord(DemandRecordMapper.History row) {
        // 同一天可能有多个配送单，ISO 日期字符串按字典倒序即为最近日期优先。
        var dates = Stream.of(json.readValue(row.dates(), String[].class))
                .distinct().sorted(Comparator.reverseOrder()).toList();
        return new DemandModels.SavedRecord(row.id(), row.name(), row.version(), row.savedAt(), row.startDate(),
            row.endDate(), row.orderCount(), row.lineCount(), dates);
    }

    public void delete(long owner, long account, long id) {
        int deleted = mapper.delete(owner, account, id);
        if (deleted == 0) throw DemandService.missing();
    }

    private void requireAccount(long owner, long account) {
        if (accounts.find(owner, account) == null) throw DemandService.missing();
    }
}
