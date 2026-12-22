package com.wallace.whocool.migration;

import static com.wallace.whocool.migration.MysqlDevCheck.require;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.dto.RenameInventoryLedgerRequest;
import com.wallace.whocool.dto.SaveInventoryLedgerRequest;
import com.wallace.whocool.mapper.InventoryMapper;
import com.wallace.whocool.mapper.InventoryMaterialSyncMapper;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.mapper.ManyibaoBusinessCacheMapper;
import com.wallace.whocool.mapper.MaterialPriceMapper;
import com.wallace.whocool.mapper.UserMapper;
import com.wallace.whocool.service.DemandSummaryCalculator;
import com.wallace.whocool.service.InventoryCalculator;
import com.wallace.whocool.service.InventoryMaterialSyncService;
import com.wallace.whocool.service.InventoryService;
import com.wallace.whocool.service.ManyibaoResponseParser;
import com.wallace.whocool.service.MaterialPriceService;
import com.wallace.whocool.vo.InventoryModels;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.session.SqlSession;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** 仅使用本次验证创建的账号和合成盘点单，不发起第三方请求。 */
final class InventoryCheck {
    private static final BigDecimal EXACT = new BigDecimal("123456789012.12345678");

    private InventoryCheck() {
    }

    interface Samples {
        @Insert("""
                INSERT INTO background_tasks(id, owner_id, account_id, kind, request, status)
                VALUES (#{task}, #{owner}, #{account}, 'INVENTORY_DETAIL', CAST(#{doc} AS JSON), 'SUCCEEDED')
                """)
        void task(@Param("task") UUID task, @Param("owner") long owner, @Param("account") long account,
                @Param("doc") String document);

        @Select("SELECT raw_list_json FROM inventory_documents WHERE id=#{id}")
        String listRaw(long id);
    }

    static InventoryService service(SqlSession session) {
        var accounts = session.getMapper(ManyibaoAccountMapper.class);
        var data = session.getMapper(InventoryMapper.class);
        var json = JsonMapper.builder().build();
        // 由外层 SqlSession 统一提交或回滚，内部不单独提交。
        var transactions = new TransactionTemplate() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return action.doInTransaction(new SimpleTransactionStatus());
            }
        };
        return new InventoryService(accounts, data, null, null, new InventoryCalculator(), transactions, json,
                new InventoryMaterialSyncService(session.getMapper(InventoryMaterialSyncMapper.class), json),
                new MaterialPriceService(session.getMapper(MaterialPriceMapper.class), new DemandSummaryCalculator()),
                new ManyibaoResponseParser(json), null, null);
    }

    static String detail(String key) {
        return """
                {"code":200,"data":{"info":{"id":"01","storeId":"01","storeName":"店一","busiDate":"2025-12-31",
                "orgCode":"001","billNo":"单一"},"list":[{"materialNum":"inv-%s","materialName":"测试",
                "unitName":"克","factQty":123456789012.12345678}]}}
                """.formatted(key);
    }

    static void verify(SqlSession session, String key) {
        var accounts = session.getMapper(ManyibaoAccountMapper.class);
        var data = session.getMapper(InventoryMapper.class);
        var samples = session.getMapper(Samples.class);
        long owner = session.getMapper(UserMapper.class).findByUsername(key).id();
        long account = accounts.byUsername(owner, key).id();
        long other = accounts.create(owner, key + "b", "test", "").id();
        var service = service(session);
        var item = summary("01", "店一", "单一", "待审");
        accounts.lock(owner, account);
        data.writeDocument(owner, account, item);
        long doc = data.writtenDocument(owner, account, item).id();
        expect(409, "INVENTORY_DETAIL_REQUIRED", () -> service.createLedger(owner, account, doc));
        String raw = detail(key);
        verifyCache(session.getMapper(ManyibaoBusinessCacheMapper.class), key, raw);
        data.saveRawList(owner, account, doc, raw);
        require(raw.equals(samples.listRaw(doc)), "盘点列表原文");
        data.saveRawDetail(owner, account, doc, "001", raw);
        data.writeDocument(owner, account, summary("01", "店一", "单一", "通过"));
        var wrong = summary("02", "店二", "单二", "待审");
        data.writeDocument(owner, account, wrong);
        require(data.writtenDocument(owner, account, wrong) == null, "拒绝跨门店覆盖");
        var current = data.document(owner, account, doc);
        require(raw.equals(current.rawDetailJson()) && "通过".equals(current.status()), "仅状态变化保留明细");
        require(data.saveRawDetail(owner, other, doc, "002", "{}") == 0, "原单写隔离");
        UUID task = UUID.randomUUID();
        samples.task(task, owner, account, Long.toString(doc));
        var created = service.createLedgerWithNotice(owner, account, doc, task);
        var ledger = created.ledger();
        String id = ledger.id();
        require(created.noticeId().equals(task.toString()) && ledger.name().contains("2026-01"), "任务关联与跨年名称");
        require(EXACT.equals(ledger.rows().getFirst().source().factQty()), "原始实盘数精度");
        require(service.documents(owner, account, 1, 10).items().getFirst().ledgers().getFirst().id().equals(id),
                "盘点单关联台账");
        require(data.stores(owner, List.of(account, other)).getFirst().storeName().equals("店一"), "最近门店");
        require(data.ledger(owner, other, id) == null && data.ledger(owner + 1, account, id) == null
                && data.deleteLedger(owner, other, id, 0) == 0 && data.renameLedger(owner, other, id, 0, "错") == 0
                && data.saveLedger(owner, other, id, 0, "{}", null) == 0, "台账归属隔离");
        var second = service.createLedgerWithNotice(owner, account, doc, task);
        require(second.noticeId().equals(second.ledger().id()), "首次关联不可覆盖");
        data.writeDocument(owner, account, summary("01", "店一", "新单号", "通过"));
        var changed = data.document(owner, account, doc);
        require(changed.rawDetailJson() == null && changed.detailFetchedAt() == null, "原单变更使详情失效");
        require(raw.equals(data.ledger(owner, account, id).rawSourceJson()), "历史台账不受原单变更影响");
        var input = Map.of("0", Map.of("C", EXACT));
        var save = new SaveInventoryLedgerRequest(0L, input, Map.of("0", "复核"));
        var saved = service.save(owner, account, id, save);
        require(saved.version() == 1 && EXACT.equals(saved.rows().getFirst().inputs().get("C")), "输入保存精度");
        expect(409, "INVENTORY_LEDGER_CONFLICT", () -> service.save(owner, account, id, save));
        var keep = service.save(owner, account, id, new SaveInventoryLedgerRequest(1L, input, null));
        require("复核".equals(keep.rows().getFirst().remark()), "省略备注时保留");
        var clear = service.save(owner, account, id, new SaveInventoryLedgerRequest(2L, input, Map.of()));
        require(clear.rows().getFirst().remark() == null, "空对象清除备注");
        var rename = new RenameInventoryLedgerRequest(3L, "  月盘  ");
        var renamed = service.rename(owner, account, id, rename);
        require(renamed.version() == 4 && "月盘".equals(renamed.name()), "重命名与版本");
        expect(409, "INVENTORY_LEDGER_CONFLICT", () -> service.rename(owner, account, id, rename));
        expect(409, "INVENTORY_LEDGER_CONFLICT", () -> service.deleteLedger(owner, account, id, 3));
        var from = LocalDate.of(2025, 12, 1);
        var previous = data.comparisonLedgers(owner, account, "01", from, from.plusMonths(1));
        require(previous.size() == 1 && id.equals(previous.getFirst().id()), "同月最新台账");
        require(data.comparisonLedgers(owner, account, "02", from, from.plusMonths(1)).isEmpty(), "同店月盘隔离");
        require(service.ledgers(owner, account, 1, 1).total() == 2, "列表分页");
        service.deleteLedger(owner, account, id, 4);
        expect(404, "INVENTORY_NOT_FOUND", () -> service.ledger(owner, account, id));
    }

    static InventoryModels.Summary summary(String store, String name, String bill, String status) {
        return new InventoryModels.Summary("01", store, name, "001", LocalDate.of(2025, 12, 31), bill, status);
    }

    private static void verifyCache(ManyibaoBusinessCacheMapper cache, String key, String raw) {
        String args = "[\"单据\",\"01\"]";
        cache.save("INVENTORY", key, "01", args, "{}");
        cache.save("INVENTORY", key, "01", args, raw);
        require(raw.equals(cache.find("INVENTORY", key, "01", args).raw()), "共享缓存更新及原文精度");
        require(cache.find("INVENTORY", key, "02", args) == null, "缓存隔离");
        cache.delete("INVENTORY", key, "01", args);
        require(cache.find("INVENTORY", key, "01", args) == null, "缓存清理");
    }

    private static void expect(int status, String code, Runnable operation) {
        try {
            operation.run();
        } catch (ApiException error) {
            require(error.status().value() == status && code.equals(error.code()), code);
            return;
        }
        throw new IllegalStateException("预期业务异常 " + code);
    }
}
