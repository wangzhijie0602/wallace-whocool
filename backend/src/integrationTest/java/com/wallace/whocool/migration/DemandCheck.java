package com.wallace.whocool.migration;

import static com.wallace.whocool.migration.BusinessChecks.require;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.dto.RenameDemandRecordRequest;
import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.mapper.CatalogAdministrationMapper;
import com.wallace.whocool.mapper.DailyReportMapper;
import com.wallace.whocool.mapper.DemandDeliveryPendingMapper;
import com.wallace.whocool.mapper.DemandLedgerMapper;
import com.wallace.whocool.mapper.DemandMapper;
import com.wallace.whocool.mapper.DemandRecordMapper;
import com.wallace.whocool.mapper.DemandSupplierMapper;
import com.wallace.whocool.mapper.InventoryMapper;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.mapper.MaterialPriceMapper;
import com.wallace.whocool.mapper.UserMapper;
import com.wallace.whocool.service.CatalogTables;
import com.wallace.whocool.service.DemandCacheService;
import com.wallace.whocool.service.DemandDeliveryPendingService;
import com.wallace.whocool.service.DemandLedgerService;
import com.wallace.whocool.service.DemandRecordService;
import com.wallace.whocool.service.DemandSummaryCalculator;
import com.wallace.whocool.service.DemandSummaryService;
import com.wallace.whocool.service.DemandSupplierService;
import com.wallace.whocool.service.ManyibaoResponseParser;
import com.wallace.whocool.service.MaterialPriceService;
import com.wallace.whocool.vo.DemandModels;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.session.SqlSession;
import tools.jackson.databind.json.JsonMapper;

/** 只使用外层回滚事务内的合成单据，未提供远端客户端，意外未命中缓存时直接失败。 */
final class DemandCheck {
    private static final LocalDate START = LocalDate.of(2026, 1, 30);
    private static final BigDecimal EXACT = new BigDecimal("123456789012.12345678");

    private DemandCheck() {
    }

    static void verify(SqlSession session, String key) {
        var accounts = session.getMapper(ManyibaoAccountMapper.class);
        var docs = session.getMapper(DemandMapper.class);
        var data = session.getMapper(DemandRecordMapper.class);
        var daily = session.getMapper(DailyReportMapper.class);
        String code = "dem-" + key;
        long owner = session.getMapper(UserMapper.class).create(code, "disabled-test-hash", null).id();
        long store = accounts.create(owner, code, "test", "").id();
        long other = accounts.create(owner, code + "b", "test", "").id();
        var catalog = session.getMapper(CatalogAdministrationMapper.class);
        catalog.create(CatalogTables.require("catalog_materials"),
                Map.of("code", code, "name", "样本", "standard_unit", "克"));
        catalog.create(CatalogTables.require("catalog_delivery_options"), Map.of("delivery_code", code,
                "delivery_name", "配送样本", "material_code", code, "delivery_unit", "袋", "conversion_unit", "克",
                "conversion_factor", 2));
        var json = JsonMapper.builder().build();
        var tx = BusinessChecks.transactions();
        var calculator = new DemandSummaryCalculator();
        var prices = new MaterialPriceService(session.getMapper(MaterialPriceMapper.class), calculator);
        var records = new DemandRecordService(data, accounts, session.getMapper(InventoryMapper.class), json,
                session.getMapper(AccessMapper.class), prices);
        var cache = new DemandCacheService(accounts, docs, null, null, tx, new ManyibaoResponseParser(json), null, null);
        var summary = new DemandSummaryService(accounts, docs, cache, calculator,
                new DemandSupplierService(session.getMapper(DemandSupplierMapper.class), accounts),
                new DemandDeliveryPendingService(session.getMapper(DemandDeliveryPendingMapper.class), tx), tx, prices,
                new DemandLedgerService(session.getMapper(DemandLedgerMapper.class)), records);
        accounts.lock(owner, store);
        add(docs, owner, store, code, "01", START);
        add(docs, owner, store, code, "02", START.plusDays(2));
        add(docs, owner, store, code, "03", START);
        var wrong = new DemandModels.Delivery("01", "02", "异店", "PS01", "", START, "9", "供应商", "YQS");
        require(docs.upsert(owner, store, wrong) == null && docs.document(owner, other, "01") == null
                && docs.document(owner + 1, store, "01") == null && docs.saveRawList(owner, other, "01", "{}") == 0,
                "拒绝跨门店覆盖和越权读写");
        var result = summary.summarizeAndSave(owner, store, List.of("01", "02", "03"));
        require(result.cachedCount() == 3 && EXACT.multiply(BigDecimal.valueOf(6))
                .compareTo(result.stock().getFirst().quantity()) == 0, "要货缓存精度及标准单位换算");
        var current = records.list(owner, store, 1).items().getFirst();
        long id = current.id();
        require(current.deliveryDates().equals(List.of("2026-02-01", "2026-01-30")), "配送日去重倒序");
        var snapshot = records.get(owner, store, id);
        require(snapshot.ledger() != null && EXACT.equals(snapshot.summary().sources().getFirst().lines().getFirst().quantity()),
                "台账及原始数量回查");
        require(data.previous(owner, store, START, 2) == null && daily.demand(owner, store, START) == null,
                "缺失基期且不得将跨日汇总当作日报");
        verifyPeriods(data, daily, records, owner, store, other, id, json.writeValueAsString(snapshot));
        verifyPriceAccess(session.getMapper(AccessMapper.class), records, owner, store, id, code);
        var rename = new RenameDemandRecordRequest(0L, "  月末要货  ");
        require(data.analysis(owner, other, id) == null && data.delete(owner, other, id) == 0
                && data.rename("错", owner, other, id, 0) == 0, "要货分析与写入归属隔离");
        var renamed = records.rename(owner, store, id, rename);
        require(renamed.version() == 1 && "月末要货".equals(renamed.name())
                && renamed.deliveryDates().equals(current.deliveryDates()), "要货改名回查");
        expect(409, "DEMAND_RECORD_CONFLICT", () -> records.rename(owner, store, id, rename));
        AiCheck.history(session, AiCheck.conversations(session).demand(owner, store,
                records.analysisSnapshot(owner, store, id), null), Long.toString(id));
        records.delete(owner, store, id);
        expect(404, "MANYIBAO_ACCOUNT_NOT_FOUND", () -> records.get(owner, store, id));
    }

    private static void verifyPriceAccess(AccessMapper access, DemandRecordService records, long owner, long store,
            long id, String code) {
        var before = records.analysisSnapshot(owner, store, id);
        var role = access.createRole(code, code);
        var permission = access.findPermissions().stream().filter(item -> "goods:price:view".equals(item.code()))
                .findFirst().orElseThrow();
        access.grantPermission(role.id(), permission.id());
        access.assignRole(owner, role.id());
        var after = records.analysisSnapshot(owner, store, id);
        require(before.prices().isEmpty() && !after.prices().isEmpty() && before.facts().equals(after.facts()),
                "单价权限仅影响本次价格复核，不影响模型摘要");
    }

    private static void verifyPeriods(DemandRecordMapper data, DailyReportMapper daily, DemandRecordService records,
            long owner, long store, long other, long id, String snapshot) {
        var from = START.minusDays(6);
        var to = START.minusDays(4);
        long first = data.save(owner, store, from, to, "旧基期", 3, 3, snapshot);
        long latest = data.save(owner, store, from, to, "新基期", 3, 3, snapshot);
        require(latest > first && Long.toString(latest).equals(daily.demandPeriod(owner, store, from, to).id()),
                "主键回填和同段最新记录");
        records.rename(owner, store, latest, new RenameDemandRecordRequest(0L, "选中基期"));
        data.save(owner, store, START.minusDays(1), START.minusDays(1), "跨度不同", 3, 3, snapshot);
        data.save(owner, store, START.minusDays(2), START, "相交", 3, 3, snapshot);
        data.save(owner, other, START.minusDays(3), START.minusDays(1), "异店", 3, 3, snapshot);
        var previous = data.previous(owner, store, START, 2);
        require(previous.version() == 1 && previous.start().equals(from) && !previous.summary().contains("\"ledger\""),
                "最近不重叠等长基期，只读汇总");
        var analysis = records.analysisSnapshot(owner, store, id);
        require(analysis.prices().isEmpty() && analysis.facts().details().stream()
                .anyMatch(line -> line.contains("基期 " + previous.period())), "要货基期与价格权限");
    }

    private static void add(DemandMapper docs, long owner, long store, String code, String id, LocalDate day) {
        var item = new DemandModels.Delivery(id, "01", "门店", "PS" + id, "", day, "9", "供应商", "YQS");
        require(docs.upsert(owner, store, item) != null, "要货原单写入");
        String raw = """
                {"code":200,"data":{"info":{"id":"%1$s","storeId":"01","storeName":"门店","billNo":"PS%1$s",
                "deliverDate":"%2$s","supplierId":"9","supplierName":"供应商","billType":"YQS"},
                "list":[{"id":"1","materialNum":"%3$s","materialName":"样本","unitName":"袋",
                "materialDeliveryQty":123456789012.12345678,"price":2}]}}
                """.formatted(id, day, code);
        require(docs.saveRawList(owner, store, id, raw) == 1 && docs.cache(owner, store, id, raw) == 1
                && docs.cache(owner, store, id, "{}") == 0
                && raw.equals(docs.upsert(owner, store, item).rawDetailJson()), "首次缓存后禁止覆盖");
    }

    private static void expect(int status, String code, Runnable action) {
        try {
            action.run();
        } catch (ApiException error) {
            require(error.status().value() == status && code.equals(error.code()), code);
            return;
        }
        throw new IllegalStateException("预期要货业务异常 " + code);
    }
}
