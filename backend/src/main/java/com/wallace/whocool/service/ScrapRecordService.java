package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.dto.RenameDemandRecordRequest;
import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.vo.PageView;
import com.wallace.whocool.vo.ScrapModels;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import org.springframework.http.HttpStatus;
import com.wallace.whocool.mapper.ScrapRecordMapper;
import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.mapper.SalesRecordMapper;
import com.wallace.whocool.vo.AnalysisReport.Facts;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
public class ScrapRecordService {
    private static final int PAGE_SIZE = 10;
    private static final int MAX_STORE_NAME_LENGTH = 46;
    private final ScrapRecordMapper mapper;
    private final ManyibaoAccountMapper accounts;
    private final JsonMapper json;

    private final SalesRecordMapper salesRecords;
    private final SalesRecordService sales;
    private final AccessMapper access;

    public ScrapRecordService(ScrapRecordMapper mapper, ManyibaoAccountMapper accounts, JsonMapper json,
            SalesRecordMapper salesRecords, SalesRecordService sales, AccessMapper access) {
        this.salesRecords = salesRecords;
        this.sales = sales;
        this.access = access;
        this.mapper = mapper;
        this.accounts = accounts;
        this.json = json;
    }

    /** 锁定账号再保存结果快照。审核中明细仅供实时查看，含审核中单据时不保存。 */
    @Transactional
    public Long save(ManyibaoAccount account, ScrapModels.Summary summary) {
        DemandService.unchanged(account, accounts.lock(account.ownerId(), account.id()));
        if (summary.sources().stream().anyMatch(source -> source.info().awaitingAmounts())) return null;
        var dates = summary.sources().stream().map(source -> source.info().billDate()).sorted().toList();
        LocalDate start = dates.getFirst(), end = dates.getLast();
        String range = start.equals(end) ? start.toString() : start + " 至 " + end;
        String store = account.remark() == null || account.remark().isBlank()
                ? summary.sources().getFirst().info().storeName() : account.remark();
        var storeName = store.replaceAll("\\p{Cntrl}", " ").strip().codePoints().limit(MAX_STORE_NAME_LENGTH).toArray();
        String name = new String(storeName, 0, storeName.length) + " " + range + " 报废";
        return mapper.save(account.ownerId(), account.id(), name, start, end, summary.billCount(), summary.lineCount(), json.writeValueAsString(summary));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageView<ScrapModels.SavedRecord> list(long owner, long account, int page) {
        if (accounts.find(owner, account) == null) throw missing();
        long total = mapper.count(owner, account);
        if (total == 0) return new PageView<>(List.of(), 0, page, PAGE_SIZE);
        var items = mapper.list(owner, account, PAGE_SIZE, (long) (page - 1) * PAGE_SIZE).stream().map(this::savedRecord).toList();
        return new PageView<>(items, total, page, PAGE_SIZE);
    }

    public ScrapModels.Summary get(long owner, long account, long id) {
        String snapshot = mapper.snapshot(owner, account, id);
        if (snapshot == null) throw missing();
        return json.readValue(snapshot, ScrapModels.Summary.class);
    }

    /** 金额仅供有单价权限的本次终态展示，不能写入会话。 */
    public record AnalysisSnapshot(long id, long version, Facts facts, List<String> amounts) { }

    /** 在同一只读快照中匹配同期销售。无销售权限时不查询销售记录或配方。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AnalysisSnapshot analysisSnapshot(long owner, long account, long id) {
        var row = mapper.analysis(owner, account, id);
        if (row == null) throw missing();
        var permissions = access.findUserPermissions(owner);
        boolean canReadSales = permissions.contains("sales:access");
        String salesId = canReadSales ? salesRecords.latestPeriod(owner, account, row.start(), row.end()) : null;
        var summary = json.readValue(row.snapshot(), ScrapModels.Summary.class);
        var result = ScrapAnalysis.summarize(summary, row.start(), row.end(), canReadSales,
                salesId == null ? null : sales.get(owner, account, salesId));
        return new AnalysisSnapshot(id, row.version(), result.facts(),
                permissions.contains("goods:price:view") ? result.amounts() : List.of());
    }

    /** 仅按打开编辑器时的版本重命名，避免多标签页互相覆盖。 */
    @Transactional
    public ScrapModels.SavedRecord rename(long owner, long account, long id, RenameDemandRecordRequest request) {
        if (mapper.rename(request.name().strip(), owner, account, id, request.version()) == 1) {
            // 更新行锁保持到事务结束，回查本次写入的版本和历史日期。
            return savedRecord(mapper.history(owner, account, id));
        }
        var exists = mapper.exists(owner, account, id);
        if (!Boolean.TRUE.equals(exists)) throw missing();
        throw new ApiException(HttpStatus.CONFLICT, "SCRAP_RECORD_CONFLICT", "记录名称已在其他页面更新，请刷新后再重命名");
    }

    private ScrapModels.SavedRecord savedRecord(ScrapRecordMapper.History row) {
        // 同日多单只显示一次，统一按 ISO 日期倒序，避免依赖数据库的 JSON 聚合顺序。
        var dates = Arrays.stream(json.readValue(row.dates(), String[].class))
                .distinct().sorted(Comparator.reverseOrder()).toList();
        return new ScrapModels.SavedRecord(row.id(), row.name(), row.version(), row.savedAt(), row.startDate(),
            row.endDate(), row.orderCount(), row.lineCount(), dates);
    }

    public void delete(long owner, long account, long id) {
        if (mapper.delete(owner, account, id) == 0) {
            throw missing();
        }
    }


    private ApiException missing() {
        return new ApiException(HttpStatus.NOT_FOUND, "SCRAP_RECORD_NOT_FOUND", "满意堡账号或报废记录不存在");
    }
}
