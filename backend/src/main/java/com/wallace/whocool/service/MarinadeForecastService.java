package com.wallace.whocool.service;

import static com.wallace.whocool.service.AnalysisFacts.number;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.mapper.AiConversationMapper.Scope;
import com.wallace.whocool.vo.AnalysisReport.Facts;
import com.wallace.whocool.vo.AnalysisReport.Metric;
import com.wallace.whocool.vo.MarinadeForecast.Baseline;
import com.wallace.whocool.vo.MarinadeForecast.Input;
import com.wallace.whocool.vo.MarinadeForecast.Line;
import com.wallace.whocool.vo.MarinadeForecast.Plan;
import com.wallace.whocool.vo.MarinadeForecast.Request;
import com.wallace.whocool.vo.MarinadeModels.SavedReport;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/** 使用当前配方重算的逐日理论消耗做滚动回测，误差不代表实盘损耗。 */
@Service
public class MarinadeForecastService {
    private static final int BACKTEST_DAYS = 28;
    private static final int MIN_TESTS = 3;
    private final MarinadeService marinade;
    private final AnalysisService analysis;
    private final JsonMapper json;

    public MarinadeForecastService(MarinadeService marinade, AnalysisService analysis, JsonMapper json) {
        this.marinade = marinade;
        this.analysis = analysis;
        this.json = json;
    }

    /** 仅从本人同店已保存记录读取，不补录商品、不查询上游。调用模型时已释放读取事务。 */
    public Plan forecast(long owner, long account, UUID id, Request request) {
        var saved = marinade.get(owner, account, id);
        if (saved.record().version() != request.version()) throw changed();
        var plan = calculate(saved, request);
        if (!Boolean.TRUE.equals(request.explain())) return plan;
        var report = analysis.generate(new Scope(owner, account, "forecast"), facts(plan),
                "请解释次日腌制预测的样本和回测误差，列出缺失输入与需人工复核的品类。不得修改数量。", List.of());
        return new Plan(plan.target(), plan.fingerprint(), plan.incompleteDays(), plan.issueDays(),
                plan.lines(), report.analysis(), report.notice());
    }

    private static ApiException changed() {
        return new ApiException(HttpStatus.CONFLICT, "FORECAST_CHANGED", "腌制记录或配方耗用已变化，请重选记录");
    }

    Plan calculate(SavedReport saved, Request request) {
        var report = saved.report();
        var target = saved.record().endDate().plusDays(1);
        var savedDay = saved.record().savedAt().atZoneSameInstant(ZoneId.of("Asia/Shanghai")).toLocalDate();
        var issues = new HashSet<LocalDate>();
        for (var issue : report.issues()) {
            if (issue.sale().quantity().signum() != 0) issues.add(issue.date());
        }
        // 已保存的当日数据可能只是半天销售，即使以后再打开也不能视作完整日。
        var valid = new HashMap<LocalDate, List<String>>();
        int incomplete = 0;
        int unresolved = 0;
        for (var day : report.days()) {
            if (day.date().isBefore(target.minusDays(2L * BACKTEST_DAYS)) || !day.date().isBefore(target)) continue;
            if (!day.date().isBefore(savedDay) || day.quantities() == null) incomplete++;
            else if (issues.contains(day.date())) unresolved++;
            else valid.put(day.date(), day.quantities());
        }
        var names = new HashSet<String>();
        var lines = new ArrayList<Line>();
        for (int index = 0; index < report.items().size(); index++) {
            var item = report.items().get(index);
            names.add(item.name());
            var history = new HashMap<LocalDate, BigDecimal>();
            for (var day : valid.entrySet()) {
                var quantity = new BigDecimal(day.getValue().get(index));
                // 退货造成的负数不代表负备料需求，零消耗仍是有效观察。
                if (quantity.signum() >= 0) history.put(day.getKey(), quantity);
            }
            var input = request.inputs().getOrDefault(item.name(), new Input(null, null));
            lines.add(line(item.name(), item.unit(), target, history, input));
        }
        if (!names.containsAll(request.inputs().keySet())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "UNKNOWN_PREPARATION", "请核对腌制品类");
        }
        var key = TrialFingerprint.of(json, List.of(saved.record().id(), saved.record().version(), target,
                report.items(), new java.util.TreeMap<>(valid), incomplete, unresolved));
        if ((!request.inputs().isEmpty() || Boolean.TRUE.equals(request.explain()) || request.fingerprint() != null)
                && !key.equals(request.fingerprint())) throw changed();
        return new Plan(target, key, incomplete, unresolved, lines, "", "");
    }

    private record Window(int count, BigDecimal average) { }

    // 使用日历位置而非最近若干条记录，缺日不会令同星期样本错位。
    private static Window window(Map<LocalDate, BigDecimal> history, LocalDate target, int count, int step) {
        int used = 0;
        BigDecimal total = BigDecimal.ZERO;
        for (int i = 1; i <= count; i++) {
            var quantity = history.get(target.minusDays((long) i * step));
            if (quantity == null) continue;
            used++;
            total = total.add(quantity);
        }
        return new Window(used, average(total, used));
    }

    private static BigDecimal average(BigDecimal total, int count) {
        return count == 0 ? null : total.divide(BigDecimal.valueOf(count), 2, RoundingMode.HALF_UP);
    }

    private static String show(BigDecimal value) {
        return value == null ? null : number(value);
    }

    // 两个窗口都至少覆盖约七成才比较。回测也使用相同门槛，不能让两种算法各挑容易预测的日期。
    private static boolean sufficient(Window recent, Window weekday) {
        return recent.count() >= 5 && weekday.count() >= 3;
    }

    static Line line(String name, String unit, LocalDate target, Map<LocalDate, BigDecimal> history, Input input) {
        var recent = window(history, target, 7, 1);
        var weekday = window(history, target, 4, 7);
        int tests = 0;
        var recentLoss = BigDecimal.ZERO;
        var weekdayLoss = BigDecimal.ZERO;
        for (int offset = 1; offset <= BACKTEST_DAYS; offset++) {
            var day = target.minusDays(offset);
            var actual = history.get(day);
            if (actual == null) continue;
            var last = window(history, day, 7, 1);
            var same = window(history, day, 4, 7);
            if (!sufficient(last, same)) continue;
            tests++;
            recentLoss = recentLoss.add(actual.subtract(last.average()).abs());
            weekdayLoss = weekdayLoss.add(actual.subtract(same.average()).abs());
        }
        var recentError = average(recentLoss, tests);
        var weekdayError = average(weekdayLoss, tests);
        BigDecimal prediction = null;
        String method = "样本不足，请补录需求";
        if (sufficient(recent, weekday)) {
            // 少于三次共同回测或误差相同，不根据单日偶然表现选择算法。
            if (tests < MIN_TESTS || recentError.compareTo(weekdayError) == 0) {
                prediction = average(recent.average().add(weekday.average()), 2);
                method = tests < MIN_TESTS ? "回测不足，两项均值" : "误差相同，两项均值";
            } else if (recentError.compareTo(weekdayError) < 0) {
                prediction = recent.average();
                method = "近7天误差较小";
            } else {
                prediction = weekday.average();
                method = "同星期误差较小";
            }
        }
        var demand = input.demand() == null ? prediction : input.demand();
        BigDecimal suggestion = null;
        if (demand != null && input.stock() != null) {
            // 先扣库存再取整。包沿用腌制报表的一位小数，个、对按完整单位准备。
            suggestion = demand.subtract(input.stock()).max(BigDecimal.ZERO)
                    .setScale("包".equals(unit) ? 1 : 0, RoundingMode.CEILING);
        }
        return new Line(name, unit, new Baseline(recent.count(), show(recent.average()), show(recentError)),
                new Baseline(weekday.count(), show(weekday.average()), show(weekdayError)), tests, method,
                show(prediction), show(demand), show(input.stock()), show(suggestion));
    }

    private static Facts facts(Plan plan) {
        var details = new ArrayList<String>();
        int insufficient = 0;
        int unknown = 0;
        for (var line : plan.lines()) {
            if (line.prediction() == null) insufficient++;
            if (line.stock() == null) unknown++;
            details.add("%s（%s）近7天 %d 天，同星期 %d 天，回测 %d 天，平均绝对误差分别为 %s、%s。%s，预测 %s，采用需求 %s，库存 %s，建议新增 %s"
                    .formatted(line.name(), line.unit(), line.recent().count(), line.weekday().count(), line.tests(),
                            known(line.recent().error()), known(line.weekday().error()), line.method(), known(line.prediction()),
                            known(line.demand()), known(line.stock()), known(line.suggestion())));
        }
        return new Facts("次日腌制用量预测 · 按当前配方理论消耗回测", plan.target().toString(),
                List.of(new Metric("品类数", plan.lines().size()), new Metric("样本不足", insufficient),
                        new Metric("库存未知", unknown), new Metric("待核对日", plan.issueDays())), details);
    }

    private static String known(String value) {
        return value == null ? "未知" : value;
    }
}
