package com.wallace.whocool.service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Stream;
import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.vo.AnalysisReport.Facts;
import com.wallace.whocool.vo.PageView;
import com.wallace.whocool.vo.SalesModels;
import org.springframework.http.HttpStatus;
import com.wallace.whocool.mapper.SalesRecordMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
public class SalesRecordService {
    private static final int MAX_STORE_NAME_LENGTH = 60;
    private static final int HISTORY_PAGE_SIZE = 10;
    private final SalesRecordMapper mapper;
    private final ManyibaoAccountMapper accounts;
    private final JsonMapper json;
    public SalesRecordService(SalesRecordMapper mapper,ManyibaoAccountMapper accounts,JsonMapper json) {
        this.mapper=mapper;this.accounts=accounts;
        this.json=json.rebuild().enable(tools.jackson.databind.cfg.JsonNodeFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .disable(tools.jackson.databind.cfg.JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES).build();
    }
    private void requireAccount(long owner,long account) {
        if(accounts.find(owner,account)==null) throw missing();
    }
    @Transactional(isolation=Isolation.REPEATABLE_READ)
    public SalesModels.Detail save(ManyibaoAccount account,SalesModels.Report report) {
        DemandService.unchanged(account,accounts.lock(account.ownerId(),account.id()));
        if(report==null || report.rawResponseJson()==null) throw SalesReportProtocol.invalid();
        var parsed=SalesReportProtocol.parse(json.readTree(report.rawResponseJson()),report.startDate(),report.endDate());
        supplementProducts(parsed.rows().stream());
        String id=UUID.randomUUID().toString();
        String name=defaultName(account,report.startDate(),report.endDate(),"销售",id);
        var record=new SalesModels.Record(id,report.startDate(),report.endDate(),report.fetchedAt(),parsed.rows().size(),name,0);
        mapper.save(record.id(), account.ownerId(), account.id(), record.startDate(), record.endDate(), record.fetchedAt(), record.lineCount(), report.rawResponseJson(), record.name());
        return detail(record,parsed.rows(),report.rawResponseJson());
    }
    /** 销售和腌制记录共用名称规则，截断门店备注时保留完整的 Unicode 字符。 */
    static String defaultName(ManyibaoAccount account, LocalDate start, LocalDate end, String label, String id) {
        String store = account.remark() == null ? "" : account.remark().replaceAll("\\p{Cntrl}", " ").strip();
        if (store.isEmpty()) {
            store = account.username().replaceAll("\\p{Cntrl}", " ").strip();
        }
        if (store.length() > MAX_STORE_NAME_LENGTH) {
            int endIndex = MAX_STORE_NAME_LENGTH;
            if (Character.isHighSurrogate(store.charAt(endIndex - 1))) {
                endIndex--;
            }
            store = store.substring(0, endIndex);
        }
        return store + " " + start + " 至 " + end + " " + label + " · " + id.substring(0, 8);
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public PageView<SalesModels.Record> list(long owner,long account,int page) {
        requireAccount(owner,account);
        if(page<1 || page>1000000) throw new ApiException(HttpStatus.BAD_REQUEST,"INVALID_PAGE","销售记录页码无效");
        long total=mapper.count(owner, account);
        if (total == 0) {
            return new PageView<>(List.of(), total, page, HISTORY_PAGE_SIZE);
        }
        var rows = mapper.list(owner, account, HISTORY_PAGE_SIZE, (long) (page - 1) * HISTORY_PAGE_SIZE);
        return new PageView<>(rows, total, page, HISTORY_PAGE_SIZE);
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public SalesModels.Detail get(long owner,long account,String id) {
        requireAccount(owner,account);
        var saved = mapper.detail(owner, account, id);
        if (saved == null) throw missing();
        var record = saved.summary();
        var report = SalesReportProtocol.parse(json.readTree(saved.raw()), record.startDate(), record.endDate());
        return detail(record, report.rows(), saved.raw());
    }
    /** 同一快照中的本期版本和两期统计，模型调用在只读事务结束后执行。 */
    public record AnalysisSnapshot(String id, long version, Facts facts) { }

    /** 仅读取当前用户同店保存的两份销售原件，不拉取上游，也不加载配方。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AnalysisSnapshot analysisSnapshot(long owner, long account, String id) {
        requireAccount(owner, account);
        var saved = mapper.detail(owner, account, id);
        if (saved == null) throw missing();
        var period = new SalesAnalysis.Period(saved.startDate(), saved.endDate());
        var base = period.previous();
        var coverage = mapper.coverage(owner, account, base.start(), base.end(), period.start(), period.end());
        List<SalesModels.Row> previous = coverage.previousId() == null ? List.of()
                : analysisRows(mapper.detail(owner, account, coverage.previousId()));
        return new AnalysisSnapshot(id, saved.version(), SalesAnalysis.compare(period, coverage, analysisRows(saved), previous));
    }

    // 日报与跨期分析共用原件解析，不查询配方或更新商品资料。
    List<SalesModels.Row> analysisRows(SalesRecordMapper.DetailRow row) {
        return SalesReportProtocol.parse(json.readTree(row.raw()), row.startDate(), row.endDate()).rows();
    }

    /** 条件更新和摘要回查共用一个事务，成功时持有行锁直到返回新版本。 */
    @Transactional
    public SalesModels.Record rename(long owner,long account,String id,com.wallace.whocool.dto.RenameSalesRecordRequest request) {
        requireAccount(owner,account);
        String name=request.name().strip();
        if(name.isBlank()) throw new ApiException(HttpStatus.BAD_REQUEST,"INVALID_SALES_NAME","请输入销售名称");
        int changed = mapper.rename(name, owner, account, id, request.version());
        var renamed = mapper.summary(owner, account, id);
        if (renamed == null) throw missing();
        if (changed != 1) {
            throw new ApiException(HttpStatus.CONFLICT,"SALES_RECORD_CONFLICT","销售名称已在其他页面更新，请刷新后再重命名");
        }
        return renamed;
    }
    @Transactional
    public void delete(long owner,long account,String id) {
        requireAccount(owner,account);
        if(mapper.delete(owner, account, id)==0)
            throw missing();
    }
    void supplementProducts(Stream<SalesModels.Row> rows) {
        // 同一编码只补一次；按编码排序写入，已有名称、标签和配方均不覆盖。
        var products=new TreeMap<String,String>();
        rows.forEach(row->products.putIfAbsent(row.code(),row.name()));
        var values=products.entrySet().stream().map(entry->new SalesRecordMapper.Product(entry.getKey(), entry.getValue())).toList();
        for (int start = 0; start < values.size(); start += 500) {
            mapper.insertProducts(values.subList(start, Math.min(start + 500, values.size())));
        }
    }
    private SalesModels.Detail detail(SalesModels.Record record,List<SalesModels.Row> rows,String raw) {
        var products=loadProducts(rows.stream().map(SalesModels.Row::code).toList());
        return new SalesModels.Detail(record,rows,SalesUsageCalculator.calculate(rows,products),raw);
    }
    Map<String,SalesUsageCalculator.Product> loadProducts(Collection<String> productCodes) {
        var products=new HashMap<String,SalesUsageCalculator.Product>();
        var codes=productCodes.stream().distinct().sorted().toList();
        for(int offset=0;offset<codes.size();offset+=500) {
            var batch=codes.subList(offset,Math.min(offset+500,codes.size()));
            mapper.ingredients(batch).forEach(row -> {
                var product = products.computeIfAbsent(row.code(),
                    key -> new SalesUsageCalculator.Product(row.status(), new ArrayList<>()));
                if (row.materialCode() != null) product.ingredients().add(new SalesUsageCalculator.Ingredient(
                    row.materialCode(), row.materialName(), row.unit(), row.quantity()));
            });
        }
        return products;
    }
    private static ApiException missing() { return new ApiException(HttpStatus.NOT_FOUND,"SALES_RECORD_NOT_FOUND","销售记录或满意堡账号不存在"); }
}
