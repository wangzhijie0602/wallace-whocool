package com.wallace.whocool.service;

import static com.wallace.whocool.service.AnalysisFacts.label;
import static com.wallace.whocool.service.AnalysisFacts.number;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.mapper.DailyReportMapper;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.mapper.OperatingAlertMapper.Period;
import com.wallace.whocool.mapper.SalesRecordMapper;
import com.wallace.whocool.vo.AnalysisReport.Facts;
import com.wallace.whocool.vo.AnalysisReport.Metric;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class StoreComparisonService {
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final int MAX_STORES = 6;
    private static final int MAX_DAYS = 31;
    private static final int MODEL_ROWS = 10;

    /** 门店按请求顺序编号，仅本次有效。盘点必须选择单日。 */
    public record Request(List<Long> accounts, String module, LocalDate start, LocalDate end, boolean explain) { }
    /** 原件编号只用于本地核查。报废率另附同期销售编号。 */
    public record Source(String id, String salesId, int items, String note) { }
    /** 缺失时两个字段均为空，不按零参与中位数。 */
    public record Point(String value, String delta) { }
    /** 差值为本店减中位数，报废率差值的单位是百分点。 */
    public record Row(String code, String name, String unit, String median, int coverage, List<Point> points) { }
    /** 未达到两店覆盖的项目只统计数量。 */
    public record Summary(String title, List<Source> sources, int excluded, List<Row> rows) { }
    private record Key(String code, String unit) { }

    private final ManyibaoAccountMapper accounts;
    private final AccessMapper access;
    private final DailyReportMapper records;
    private final SalesRecordMapper sales;
    private final OperatingAlertSamples samples;

    StoreComparisonService(ManyibaoAccountMapper accounts, AccessMapper access, DailyReportMapper records,
            SalesRecordMapper sales, OperatingAlertSamples samples) {
        this.accounts = accounts;
        this.access = access;
        this.records = records;
        this.sales = sales;
        this.samples = samples;
    }

    /** 所有门店先完整验权再取数，任何一店越权都拒绝整份报告。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Summary compare(long owner, Request request) {
        var rule = validate(request);
        authorize(owner, request);
        var sources = new ArrayList<Source>();
        var groups = new TreeMap<Key, Map<Integer, OperatingAlertSamples.Value>>(
                Comparator.comparing(Key::code).thenComparing(Key::unit));
        for (int i = 0; i < request.accounts().size(); i++) {
            long account = request.accounts().get(i);
            var source = source(owner, account, rule, request);
            if (!source.note().isEmpty()) {
                sources.add(source);
                continue;
            }
            var period = new Period(source.id(), request.start(), request.end());
            var sample = samples.read(owner, account, rule, period, true);
            for (var entry : sample.values().entrySet()) {
                var item = entry.getKey();
                // 来源店号用于单店预警隔离，跨店只允许相同编码和完全相同的业务单位比较。
                var key = new Key(item.code(), item.unit());
                groups.computeIfAbsent(key, ignored -> new TreeMap<>()).put(i, entry.getValue());
            }
            sources.add(new Source(source.id(), sample.salesId(), sample.values().size(),
                    sample.values().isEmpty() ? "原件无有效指标" : ""));
        }
        var rows = new ArrayList<Row>();
        groups.forEach((key, values) -> {
            if (values.size() >= 2) rows.add(row(rule, key, values, sources.size()));
        });
        return new Summary(rule.title, sources, groups.size() - rows.size(), rows);
    }

    /** 权限由网站用户持有，账号归属逐个复核。无权查看价格时禁止读取要货快照。 */
    public void authorize(long owner, Request request) {
        if (!OperatingAlertRules.of(request.module()).allowed(access.findUserPermissions(owner))) {
            throw new ApiException(HttpStatus.FORBIDDEN, "COMPARISON_DENIED", "没有该指标的对比权限");
        }
        for (long account : request.accounts()) {
            if (accounts.findView(owner, account) == null) {
                throw new ApiException(HttpStatus.NOT_FOUND, "STORE_UNAVAILABLE", "所选门店不可用，请刷新后重新选择");
            }
        }
    }

    private static OperatingAlertRules validate(Request r) {
        var ids = r.accounts();
        if (ids == null || ids.size() < 2 || ids.size() > MAX_STORES || ids.stream().anyMatch(id -> id == null || id < 1)
                || new HashSet<>(ids).size() != ids.size()) throw invalid("请选择 2 至 6 家不同门店");
        if (r.start() == null || r.end() == null || r.start().getYear() < 1 || r.start().isAfter(r.end())
                || !r.end().isBefore(LocalDate.now(SHANGHAI)) || ChronoUnit.DAYS.between(r.start(), r.end()) >= MAX_DAYS) {
            throw invalid("请选择上海时间昨日及以前、最多 31 天的完整期间");
        }
        var rule = Arrays.stream(OperatingAlertRules.values()).filter(v -> v.module.equals(r.module()))
                .findFirst().orElseThrow(() -> invalid("请选择有效的对比指标"));
        if (rule == OperatingAlertRules.INVENTORY && !r.start().equals(r.end())) throw invalid("盘点仅支持同日对比");
        return rule;
    }

    private static ApiException invalid(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_COMPARISON", message);
    }

    private Source source(long owner, long account, OperatingAlertRules rule, Request r) {
        String sale = null;
        if (rule == OperatingAlertRules.SALES || rule == OperatingAlertRules.SCRAP) {
            sale = sales.latestPeriod(owner, account, r.start(), r.end());
            if (sale == null) return new Source(null, null, 0, "缺少完整同期销售");
            var fetched = sales.detail(owner, account, sale).fetchedAt().atZoneSameInstant(SHANGHAI);
            if (!fetched.toLocalDate().isAfter(r.end())) {
                return new Source(null, sale, 0, "销售获取时期间尚未结束");
            }
            if (rule == OperatingAlertRules.SALES) return new Source(sale, null, 0, "");
        }
        var source = switch (rule) {
            case SCRAP -> records.scrapPeriod(owner, account, r.start(), r.end());
            case DEMAND -> records.demandPeriod(owner, account, r.start(), r.end());
            case INVENTORY -> records.inventory(owner, account, r.start());
            default -> throw new IllegalStateException("未知指标");
        };
        return source == null ? new Source(null, sale, 0, "缺少同期记录") : new Source(source.id(), sale, 0, "");
    }

    private static Row row(OperatingAlertRules rule, Key key, Map<Integer, OperatingAlertSamples.Value> values, int count) {
        var sorted = values.values().stream().map(OperatingAlertSamples.Value::amount).sorted().toList();
        var median = sorted.get(sorted.size() / 2).add(sorted.get((sorted.size() - 1) / 2)).divide(BigDecimal.TWO);
        var points = new ArrayList<Point>();
        for (int index = 0; index < count; index++) {
            var value = values.get(index);
            points.add(value == null ? new Point(null, null)
                    : new Point(number(value.amount()), number(value.amount().subtract(median))));
        }
        String unit = switch (rule) {
            case SCRAP -> "%";
            case DEMAND -> "元/" + label(key.unit());
            default -> label(key.unit());
        };
        String name = label(values.values().iterator().next().name());
        if (rule == OperatingAlertRules.SCRAP) name += "（" + label(key.unit()) + "）";
        return new Row(label(key.code()), name, unit, number(median), sorted.size(), points);
    }

    /** 按页面编号引用前十项，不传门店、商品、单据标识或价格。 */
    public Facts facts(Request request, Summary summary) {
        if ("demand".equals(request.module())) throw invalid("进价仅供本地核对");
        int empty = (int) summary.sources().stream().filter(s -> s.items() == 0).count();
        var metrics = List.of(new Metric(request.module(), summary.sources().size()),
                new Metric("可比项数", summary.rows().size()), new Metric("无有效样本门店", empty));
        var lines = new ArrayList<String>();
        for (int i = 0; i < Math.min(MODEL_ROWS, summary.rows().size()); i++) {
            var row = summary.rows().get(i);
            var line = new StringBuilder("第").append(i + 1).append("项，覆盖").append(row.coverage())
                    .append("店，中位数").append(row.median());
            for (int j = 0; j < row.points().size(); j++) {
                var point = row.points().get(j);
                if (point.value() != null) line.append("，门店").append(j + 1).append("为").append(point.value());
            }
            lines.add(line.toString());
        }
        return new Facts("门店对比 · " + summary.title, request.start() + " 至 " + request.end(), metrics, lines);
    }
}
