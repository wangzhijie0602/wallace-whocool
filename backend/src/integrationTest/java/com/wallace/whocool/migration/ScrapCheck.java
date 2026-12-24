package com.wallace.whocool.migration;

import static com.wallace.whocool.migration.BusinessChecks.require;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.dto.RenameDemandRecordRequest;
import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.mapper.DailyReportMapper;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.mapper.MaterialPriceMapper;
import com.wallace.whocool.mapper.SalesRecordMapper;
import com.wallace.whocool.mapper.ScrapMapper;
import com.wallace.whocool.mapper.ScrapRecordMapper;
import com.wallace.whocool.mapper.UserMapper;
import com.wallace.whocool.service.DemandSummaryCalculator;
import com.wallace.whocool.service.ManyibaoResponseParser;
import com.wallace.whocool.service.MaterialPriceService;
import com.wallace.whocool.service.SalesRecordService;
import com.wallace.whocool.service.ScrapListings;
import com.wallace.whocool.service.ScrapRecordService;
import com.wallace.whocool.service.ScrapService;
import com.wallace.whocool.vo.SalesModels;
import com.wallace.whocool.vo.ScrapModels;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.session.SqlSession;
import tools.jackson.databind.json.JsonMapper;

/** 在外层回滚事务内复用合成配方，全部原单从账号缓存读取，不调用上游。 */
final class ScrapCheck {
    private static final LocalDate DAY = LocalDate.of(2026, 2, 28);
    private static final BigDecimal EXACT = new BigDecimal("123456789012.12345678");

    private ScrapCheck() {
    }

    static void verify(SqlSession session, String key) {
        var accounts = session.getMapper(ManyibaoAccountMapper.class);
        var docs = session.getMapper(ScrapMapper.class);
        var data = session.getMapper(ScrapRecordMapper.class);
        var access = session.getMapper(AccessMapper.class);
        var salesData = session.getMapper(SalesRecordMapper.class);
        var daily = session.getMapper(DailyReportMapper.class);
        var json = JsonMapper.builder().build();
        var sales = new SalesRecordService(salesData, accounts, json);
        var records = new ScrapRecordService(data, accounts, json, salesData, sales, access);
        var prices = new MaterialPriceService(session.getMapper(MaterialPriceMapper.class), new DemandSummaryCalculator());
        var service = new ScrapService(accounts, docs, null, null, BusinessChecks.transactions(), prices,
                new ManyibaoResponseParser(json), new ScrapListings(), null, null, records);
        long owner = session.getMapper(UserMapper.class).create("bf-" + key, "disabled-test-hash", null).id();
        var account = accounts.create(owner, "bf-" + key, "test", "");
        long store = account.id();
        long other = accounts.create(owner, "bf2-" + key, "test", "").id();
        accounts.lock(owner, store);
        verifyDocuments(docs, owner, store, other, key);
        var summary = service.summarizeAndSave(owner, store, List.of("01", "02"));
        require(summary.cachedCount() == 2 && prices.prices().get(key).value().compareTo(BigDecimal.valueOf(2)) == 0,
                "原件命中及物料单价学习");
        var first = records.list(owner, store, 1).items().getFirst();
        require(first.billDates().equals(List.of(DAY.toString())), "同日报废去重");
        require(EXACT.equals(records.get(owner, store, first.id()).sources().getLast().lines().getFirst().amount()),
                "报废金额精度");
        var pending = new ScrapModels.Source(bill("01", "approving"), summary.sources().getFirst().lines(), null, false);
        require(records.save(account, new ScrapModels.Summary(1, 1, 0, 1, List.of(), List.of(pending))) == null
                && data.count(owner, store) == 1, "审核中不保存历史");
        long id = records.save(account, summary);
        require(id > first.id() && daily.scrap(owner, store, DAY).id().equals(Long.toString(id))
                && daily.scrapPeriod(owner, store, DAY, DAY.plusDays(1)) == null, "日报完整同段取最新");
        require(data.snapshot(owner + 1, store, id) == null && data.analysis(owner, other, id) == null
                && data.rename("错", owner, other, id, 0) == 0 && data.delete(owner, other, id) == 0, "历史归属隔离");
        var rename = new RenameDemandRecordRequest(0L, "  月底报废  ");
        var updated = records.rename(owner, store, id, rename);
        require(updated.version() == 1 && "月底报废".equals(updated.name())
                && updated.billDates().equals(first.billDates()), "改名回查");
        expect(409, "SCRAP_RECORD_CONFLICT", () -> records.rename(owner, store, id, rename));

        // 现有测试配方每份耗用 1.25 + 1 千克，4 份共 9 千克，已通过的 0.9 千克应占 10%。
        String raw = """
                {"status":0,"data":{"columns":[{"id":"item_num"},{"id":"item_name"},{"id":"item_count"}],
                "rows":[{"item_num":"%s","item_name":"测试商品","item_count":4}]}}
                """.formatted(key);
        sales.save(account, new SalesModels.Report(DAY, DAY, OffsetDateTime.now(), List.of(), raw));
        verifyAnalysis(access, records, owner, store, id, key);
        AiCheck.history(session, AiCheck.conversations(session).scrap(owner, store,
                records.analysisSnapshot(owner, store, id), null), Long.toString(id));
        records.delete(owner, store, id);
        expect(404, "SCRAP_RECORD_NOT_FOUND", () -> records.get(owner, store, id));
    }

    private static void verifyAnalysis(AccessMapper access, ScrapRecordService records, long owner, long store,
            long id, String key) {
        var limited = records.analysisSnapshot(owner, store, id);
        require(limited.version() == 1 && limited.amounts().isEmpty() && limited.facts().details().stream()
                .anyMatch(line -> line.contains("无销售权限")), "无权限不披露耗用或金额");
        var role = access.createRole("bf-" + key, "bf-" + key);
        access.assignRole(owner, role.id());
        var permissions = access.findPermissions();
        access.grantPermission(role.id(), permissions.stream().filter(p -> "sales:access".equals(p.code()))
                .findFirst().orElseThrow().id());
        var rate = records.analysisSnapshot(owner, store, id);
        require(rate.amounts().isEmpty() && rate.facts().details().stream().anyMatch(line -> line.contains("报废率 10%"))
                && rate.facts().details().stream().anyMatch(line -> line.contains("未通过审批，不计入报废率")),
                "按同期耗用计算已通过报废率");
        access.grantPermission(role.id(), permissions.stream().filter(p -> "goods:price:view".equals(p.code()))
                .findFirst().orElseThrow().id());
        var priced = records.analysisSnapshot(owner, store, id);
        require(rate.facts().equals(priced.facts()) && priced.amounts().stream()
                .anyMatch(line -> line.contains(EXACT.toPlainString())), "金额复核不进入数量摘要");
    }

    private static void verifyDocuments(ScrapMapper docs, long owner, long store, long other, String key) {
        String catalog = "{\"code\":200,\"data\":[{\"id\":1234567890123456789012345,\"materialName\":\"原料\"}]}";
        docs.saveCatalog(owner, store, "{}");
        docs.saveCatalog(owner, store, catalog);
        docs.saveCatalog(owner + 1, store, "{}");
        require(catalog.equals(docs.catalog(owner, store)) && docs.catalog(owner, other) == null, "目录更新和归属校验");
        add(docs, owner, store, key, "01", "reviewing");
        var wrong = new ScrapModels.Bill("01", "02", "异店", "BF01", DAY, "approved", "", null);
        require(docs.upsert(owner, store, wrong) == null && docs.cached(owner, store, "01").rawDetailJson() != null
                && docs.delete(owner, other, "01") == 0, "身份冲突不改变缓存");
        docs.upsert(owner, store, bill("01", "approved"));
        var changed = docs.cached(owner, store, "01");
        require(changed.rawDetailJson() == null && changed.fetchedAt() == null, "审批变化使原件失效");
        add(docs, owner, store, key, "01", "approved");
        add(docs, owner, store, key, "02", "reviewing");
    }

    private static ScrapModels.Bill bill(String id, String status) {
        return new ScrapModels.Bill(id, "01", "门店", "BF" + id, DAY, status, "",
                "approved".equals(status) ? new BigDecimal("1.8") : EXACT);
    }

    private static void add(ScrapMapper docs, long owner, long store, String key, String id, String status) {
        var item = bill(id, status);
        String raw = """
                {"code":200,"data":{"info":{"id":"%1$s","storeId":"01","storeName":"门店","billNo":"BF%1$s",
                "billDate":"%2$s","scrapType":"1","auditStatus":"%3$s","scrapAmount":%4$s},
                "list":[{"id":"1","materialId":"99","materialNum":"%5$s","materialName":"原料","unitName":"千克",
                "scrapQuantity":0.9,"materialPrice":2,"scrapAmount":%4$s}]}}
                """.formatted(id, DAY, status, item.amount(), key);
        require(id.equals(docs.upsert(owner, store, item)) && docs.cache(owner, store, id, raw) == 1
                && docs.cache(owner, store, id, "{}") == 0 && id.equals(docs.upsert(owner, store, item))
                && raw.equals(docs.cached(owner, store, id).rawDetailJson()), "首次缓存及重复写入");
    }

    private static void expect(int status, String code, Runnable action) {
        try {
            action.run();
        } catch (ApiException error) {
            require(error.status().value() == status && code.equals(error.code()), code);
            return;
        }
        throw new IllegalStateException("预期报废业务异常 " + code);
    }
}
