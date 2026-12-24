package com.wallace.whocool.migration;

import static com.wallace.whocool.migration.BusinessChecks.require;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.dto.RenameSalesRecordRequest;
import com.wallace.whocool.mapper.CatalogAdministrationMapper;
import com.wallace.whocool.mapper.CatalogRecipeMapper;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.mapper.MarinadeMapper;
import com.wallace.whocool.mapper.SalesRecordMapper;
import com.wallace.whocool.mapper.UserMapper;
import com.wallace.whocool.service.CatalogTables;
import com.wallace.whocool.service.MarinadeForecastService;
import com.wallace.whocool.service.MarinadeService;
import com.wallace.whocool.service.SalesRecordService;
import com.wallace.whocool.vo.MarinadeForecast.Input;
import com.wallace.whocool.vo.MarinadeForecast.Request;
import com.wallace.whocool.vo.SalesModels;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.ibatis.session.SqlSession;
import tools.jackson.databind.json.JsonMapper;

/** 只从合成历史缓存计算腌制量和预测，不调用满意堡或模型。 */
final class MarinadeCheck {
    private static final LocalDate START = LocalDate.of(2024, 2, 28);
    private static final LocalDate END = START.plusDays(2);
    private static final BigDecimal EXACT = new BigDecimal("25.000000000000000001");

    private MarinadeCheck() {
    }

    static void verify(SqlSession session, String key) {
        var accounts = session.getMapper(ManyibaoAccountMapper.class);
        var data = session.getMapper(MarinadeMapper.class);
        var json = JsonMapper.builder().build();
        var sales = new SalesRecordService(session.getMapper(SalesRecordMapper.class), accounts, json);
        var service = new MarinadeService(accounts, null, null, sales, data, BusinessChecks.transactions(), json, null);
        String code = "yz-" + key;
        long owner = session.getMapper(UserMapper.class).create(code, "disabled-test-hash", null).id();
        long account = accounts.create(owner, code, "test", "").id();
        long other = accounts.create(owner, code + "b", "test", "").id();
        accounts.lock(owner, account);
        var catalog = session.getMapper(CatalogAdministrationMapper.class);
        var recipes = session.getMapper(CatalogRecipeMapper.class);
        catalog.create(CatalogTables.require("catalog_products"), Map.of("code", code, "name", "香辣鸡腿堡"));
        catalog.create(CatalogTables.require("catalog_materials"),
                Map.of("code", code, "name", "腿肉", "standard_unit", "片"));
        recipes.addLine(code, code, BigDecimal.ONE);
        var rows = List.of(new SalesModels.Row(code, "香辣鸡腿堡", EXACT));
        require(data.cacheDay(account, owner, START, json.writeValueAsString(rows)) == 1
                && data.cacheDay(account, owner, START, "[]") == 0
                && data.lockedDay(account, owner, START).contains(EXACT.toPlainString()), "首次逐日缓存不可覆盖");
        require(data.dailySales(other, owner, START) == null && data.dailySales(account, owner + 1, START) == null,
                "逐日销量归属隔离");
        data.cacheDay(account, owner, START.plusDays(1), "[]");
        data.cacheDay(account, owner, END, json.writeValueAsString(List.of(
                new SalesModels.Row(code, "香辣鸡腿堡", BigDecimal.valueOf(50)))));
        BusinessChecks.expectConstraint(() -> data.create(UUID.randomUUID(), owner, account, START, END,
                OffsetDateTime.now(), 0, "缺日", "[]"), "ck_marinade_snapshot_days");

        var created = service.query(owner, account, START, END);
        UUID id = created.record().id();
        var history = service.list(owner, account, 1);
        require(history.total() == 1 && id.equals(history.items().getFirst().id())
                && history.items().getFirst().lineCount() == 2, "腌制 UUID 和分页摘要");
        var saved = service.get(owner, account, id);
        AiCheck.history(session, AiCheck.conversations(session).marinade(owner, account, saved, null), id.toString());
        var days = saved.report().days();
        require(days.size() == 3 && days.stream().allMatch(day -> day.cached())
                && days.get(1).date().equals(START.plusDays(1)) && days.get(1).quantities() == null,
                "闰日无销量仍保留位置");
        require("1.0".equals(days.getFirst().quantities().getFirst())
                && "2.0".equals(days.getLast().quantities().getFirst())
                && EXACT.equals(saved.report().details().getFirst().ingredient().salesQuantity()), "配方折算与销量精度");
        require(data.detail(owner + 1, account, id) == null && data.rename("错", owner, other, id, 0) == 0
                && data.delete(owner, other, id) == 0, "历史记录归属隔离");
        expect(404, "MARINADE_RECORD_NOT_FOUND", () -> service.get(owner, other, id));
        String raw = data.detail(owner, account, id).dailySales();
        verifyForecast(service, json, recipes, code, owner, account, id);
        var request = new RenameSalesRecordRequest(0L, "  闰日腌制  ");
        var changed = service.rename(owner, account, id, request);
        require(changed.version() == 1 && "闰日腌制".equals(changed.name())
                && raw.equals(data.detail(owner, account, id).dailySales()), "改名及配方变更不修改原始销量");
        expect(409, "MARINADE_RECORD_CONFLICT", () -> service.rename(owner, account, id, request));
        service.delete(owner, account, id);
        expect(404, "MARINADE_RECORD_NOT_FOUND", () -> service.get(owner, account, id));
        require(data.dailySales(account, owner, START) != null, "删除历史保留独立日缓存");
    }

    private static void verifyForecast(MarinadeService service, JsonMapper json, CatalogRecipeMapper recipes,
            String code, long owner, long account, UUID id) {
        var forecast = new MarinadeForecastService(service, null, json);
        var plan = forecast.forecast(owner, account, id, new Request(0L, null, Map.of(), false));
        require(plan.target().equals(END.plusDays(1)) && plan.incompleteDays() == 1, "预测排除无销量日");
        var input = new Input(new BigDecimal("3.25"), new BigDecimal("1.10"));
        var request = new Request(0L, plan.fingerprint(), Map.of("辣肉", input), false);
        var trial = forecast.forecast(owner, account, id, request);
        require("2.2".equals(trial.lines().getFirst().suggestion()), "先扣库存再按包向上取整");
        var line = recipes.lines(code).getFirst();
        recipes.updateLine(code, BigDecimal.valueOf(2), code, line.get("id"));
        var reopened = service.open(owner, account, id);
        require("4.0".equals(reopened.report().days().getLast().quantities().getFirst()), "重开后使用当前配方");
        expect(409, "FORECAST_CHANGED", () -> forecast.forecast(owner, account, id, request));
    }

    private static void expect(int status, String code, Runnable action) {
        try {
            action.run();
        } catch (ApiException error) {
            require(error.status().value() == status && code.equals(error.code()), code);
            return;
        }
        throw new IllegalStateException("预期腌制业务异常 " + code);
    }
}
