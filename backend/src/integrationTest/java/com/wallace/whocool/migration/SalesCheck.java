package com.wallace.whocool.migration;

import static com.wallace.whocool.migration.BusinessChecks.require;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.dto.RenameSalesRecordRequest;
import com.wallace.whocool.mapper.CatalogRecipeMapper;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.mapper.SalesRecordMapper;
import com.wallace.whocool.mapper.UserMapper;
import com.wallace.whocool.service.SalesRecordService;
import com.wallace.whocool.vo.SalesModels;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.session.SqlSession;
import tools.jackson.databind.json.JsonMapper;

/** 复用外层回滚事务和两条已有配方行，所有报表均在本地合成。 */
final class SalesCheck {
    private static final LocalDate START = LocalDate.of(2026, 1, 1);
    private static final OffsetDateTime FETCHED = OffsetDateTime.parse("2026-01-03T00:01:02.123456+08:00");

    private SalesCheck() {
    }

    static void verify(SqlSession session, String key) {
        var accounts = session.getMapper(ManyibaoAccountMapper.class);
        var data = session.getMapper(SalesRecordMapper.class);
        var service = new SalesRecordService(data, accounts, JsonMapper.builder().build());
        long owner = session.getMapper(UserMapper.class).findByUsername(key).id();
        long other = accounts.byUsername(owner, key).id();
        var account = accounts.create(owner, "sale-" + key, "test", "");
        long store = account.id();
        var end = START.plusDays(1);
        var from = START.minusDays(2);
        var to = START.minusDays(1);
        require(data.coverage(owner, store, from, to, START, end)
                .equals(new SalesRecordMapper.Coverage(0, 0, 0, null)), "空区间统计");
        var current = service.save(account, report(key, START, end, "4.123456789012345678", 4));
        String id = current.record().id();
        var detail = service.get(owner, store, id);
        require(detail.rawResponseJson().equals(current.rawResponseJson())
                && detail.record().fetchedAt().isEqual(FETCHED.plusSeconds(4)), "销售原件及获取时间");
        var net = new BigDecimal("3.123456789012345678");
        require(detail.usage().materials().getFirst().quantity().compareTo(net.multiply(new BigDecimal("2.25"))) == 0,
                "退货及多条配方合计精度");
        var recipes = session.getMapper(CatalogRecipeMapper.class);
        require(key.equals(recipes.product(key).get("name"))
                && "新品".equals(recipes.product("00" + key).get("name")), "补录保留前导零及已有名称");
        require(service.analysisSnapshot(owner, store, id).facts().details().stream()
                .anyMatch(line -> line.contains("缺少完整基期")), "区分基期缺失");
        service.save(account, report(key, from, to, "100", 1));
        var base = service.save(account, report(key, from, to, "2", 2));
        service.save(account, report(key, to, START, "90", 3));
        service.save(account, report(key, START, end, "500", 5));
        require(base.record().id().equals(data.latestPeriod(owner, store, from, to)), "同期取最新记录");
        require(data.coverage(owner, store, from, to, START, end)
                .equals(new SalesRecordMapper.Coverage(2, 2, 1, base.record().id())), "跨年重复和跨界记录分类");
        require(service.analysisSnapshot(owner, store, id).facts().details().stream()
                .anyMatch(line -> line.contains("净销量变化 +2.123456789012345678")), "只比较选中本期与最新基期");
        require(service.list(owner, store, 1).total() == 5 && data.list(owner, store, 1, 1).getFirst().id().equals(id),
                "分页及获取时间排序");
        AiCheck.sales(session, owner, store, other, service.analysisSnapshot(owner, store, id), base.record().id());
        var rename = new RenameSalesRecordRequest(0L, "  月报  ");
        require(data.detail(owner + 1, store, id) == null && data.delete(owner, other, id) == 0,
                "销售原件归属隔离");
        expect(404, "SALES_RECORD_NOT_FOUND", () -> service.rename(owner, other, id, rename));
        var updated = service.rename(owner, store, id, rename);
        require(updated.version() == 1 && "月报".equals(updated.name()), "销售改名及版本");
        expect(409, "SALES_RECORD_CONFLICT", () -> service.rename(owner, store, id, rename));
        service.delete(owner, store, id);
        expect(404, "SALES_RECORD_NOT_FOUND", () -> service.get(owner, store, id));
    }

    static void verifyRollback(SqlSession session, String key) {
        require(session.getMapper(CatalogRecipeMapper.class).product("00" + key) == null, "销售补录商品回滚");
    }

    private static SalesModels.Report report(String key, LocalDate start, LocalDate end, String amount, int seconds) {
        String raw = """
                {"status":0,"data":{"columns":[{"id":"item_num"},{"id":"item_name"},{"id":"item_count"}],
                "rows":[{"item_num":"%1$s","item_name":"改名","item_count":%2$s},
                        {"item_num":"%1$s","item_name":"退货","item_count":-1},
                        {"item_num":"00%1$s","item_name":"新品","item_count":0}]}}
                """.formatted(key, amount);
        return new SalesModels.Report(start, end, FETCHED.plusSeconds(seconds), List.of(), raw);
    }

    private static void expect(int status, String code, Runnable action) {
        try {
            action.run();
        } catch (ApiException error) {
            require(error.status().value() == status && code.equals(error.code()), code);
            return;
        }
        throw new IllegalStateException("预期销售业务异常 " + code);
    }
}
