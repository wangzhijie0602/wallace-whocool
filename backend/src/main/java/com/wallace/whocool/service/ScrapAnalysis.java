package com.wallace.whocool.service;

import static com.wallace.whocool.service.AnalysisFacts.label;
import static com.wallace.whocool.service.AnalysisFacts.number;

import com.wallace.whocool.vo.AnalysisReport.Facts;
import com.wallace.whocool.vo.AnalysisReport.Metric;
import com.wallace.whocool.vo.SalesModels;
import com.wallace.whocool.vo.ScrapModels;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 只使用保存时的审批状态和数量。估价单独返回，不能进入模型或历史。 */
final class ScrapAnalysis {
    private static final String APPROVED = "督导审批通过";
    private static final int LIMIT = 20;
    private static final String SALES = "同期销售记录";

    private ScrapAnalysis() { }

    /** 预警复用完整的已审批报废率，不从限长的模型摘要反推数值。 */
    record Rate(String code, String name, String unit, BigDecimal percent) { }
    record Result(Facts facts, List<String> amounts, List<Rate> rates) { }
    private record Key(String status, String materialId, String code, String unit) { }
    private record Material(String code, String unit) { }
    private record Finding(String detail, String amount, boolean high, Rate rate) { }

    // 已生成的问答也可能包含销售耗用，读取历史与调用工具时需复核销售权限。
    static boolean usesSales(Facts facts) {
        return facts.metrics().stream().anyMatch(m -> SALES.equals(m.label()) && m.value() > 0);
    }

    /** sales 为空表示没有完整同期记录或无权读取，不代表零销售。 */
    static Result summarize(ScrapModels.Summary summary, LocalDate start, LocalDate end,
            boolean canReadSales, SalesModels.Detail sales) {
        var groups = new LinkedHashMap<Key, Group>();
        var counts = new LinkedHashMap<String, Integer>();
        var dates = new HashSet<LocalDate>();
        int lines = 0;
        for (var source : summary.sources()) {
            String status = source.info().status();
            dates.add(source.info().billDate());
            counts.merge(status, 1, Integer::sum);
            for (var line : source.lines()) {
                var key = new Key(status, line.materialId(), line.code(), line.unit());
                groups.computeIfAbsent(key, ignored -> new Group(line.name())).add(line);
                lines++;
            }
        }
        var details = new ArrayList<String>();
        details.add("仅统计所选快照，无法确认全店单据是否齐全。报废率 = 督导审批通过的报废量 ÷ 同期销售按当前配方折算的同单位耗用量。");
        counts.forEach((status, count) -> details.add(label(status) + " " + count + " 单"));
        if (dates.size() < ChronoUnit.DAYS.between(start, end) + 1) {
            details.add("部分日期没有所选单据，不能推断当天报废为零。");
        }
        var usage = new HashMap<Material, BigDecimal>();
        if (lines != summary.lineCount() || summary.sources().size() != summary.billCount()
                || summary.sources().stream().anyMatch(s -> s.lines().isEmpty())) {
            details.add("报废明细不完整，不计算报废率。");
        } else if (!canReadSales) {
            details.add("无销售权限，未读取同期销售，不计算报废率。");
        } else if (sales == null) {
            details.add("缺少同店同起止日的销售记录，请补取完整期间的销售，不计算报废率。");
        } else if (sales.rows().stream().allMatch(row -> row.quantity().signum() == 0)) {
            details.add("同期无销量，不计算报废率。");
        } else if (sales.usage().issues().stream().anyMatch(issue -> issue.quantity().signum() != 0)) {
            details.add("同期销售的商品匹配或配方不完整，不计算报废率。");
        } else {
            details.add("同期销售取同段最新记录，含退货，分类直计商品不参与配方折算。超过 100% 提示异常高值，请核对单据和配方。");
            for (var row : sales.usage().materials()) {
                usage.merge(new Material(row.code(), row.unit()), row.quantity(), BigDecimal::add);
            }
            if (usage.isEmpty()) details.add("同期销售没有可折算的物料耗用，不计算报废率。");
        }
        // 同一编码和单位若指向多个已通过品类，不能把整份耗用分别用作每个品类的分母。
        var matched = new HashSet<Material>();
        boolean hasUsage = !usage.isEmpty();
        for (Key key : groups.keySet()) {
            var material = new Material(key.code(), key.unit());
            if (APPROVED.equals(key.status()) && !matched.add(material)) {
                usage.remove(material);
            }
        }
        var findings = new ArrayList<Finding>();
        groups.forEach((key, group) -> findings.add(group.finding(key, usage, hasUsage)));
        // 优先展示异常组，保留相同优先级的单据顺序，限制模型输入和历史摘要大小。
        findings.sort(Comparator.comparing(Finding::high).reversed());
        if (findings.size() > LIMIT) details.add("仅列前 " + LIMIT + " 组，异常高值优先。");
        findings.stream().limit(LIMIT).map(Finding::detail).forEach(details::add);
        var metrics = List.of(new Metric("所选单据", summary.sources().size()),
                new Metric("已通过单据", counts.getOrDefault(APPROVED, 0)), new Metric("状态物料组", groups.size()),
                new Metric(SALES, sales == null ? 0 : 1),
                new Metric("异常高值组", (int) findings.stream().filter(Finding::high).count()));
        var facts = new Facts("报废分析 · 审批状态与报废率", start + " 至 " + end, metrics, List.copyOf(details));
        return new Result(facts, findings.stream().limit(LIMIT).map(Finding::amount).toList(),
                findings.stream().map(Finding::rate).filter(java.util.Objects::nonNull).toList());
    }

    private static final class Group {
        private final String name;
        private BigDecimal quantity = BigDecimal.ZERO;
        private BigDecimal amount = BigDecimal.ZERO;
        private int missing;

        private Group(String name) {
            this.name = label(name);
        }

        private void add(ScrapModels.Line line) {
            quantity = quantity.add(line.quantity());
            // 原始零金额有效。缺金额时才允许用原单价补算，部分缺价不能显示为完整合计。
            if (line.amount() != null) amount = amount.add(line.amount());
            else if (line.price() != null) amount = amount.add(line.price().multiply(line.quantity()));
            else missing++;
        }

        private Finding finding(Key key, Map<Material, BigDecimal> usage, boolean hasUsage) {
            String unit = label(key.unit());
            String title = label(key.status()) + " · " + (name.isBlank() ? "未命名物料" : name);
            String text = title + "，报废 " + number(quantity) + unit;
            String cost = title + "（" + unit + "）：" + (missing > 0 ? "估价缺失 " + missing + " 行" : number(amount) + " 元");
            Rate computed = null;
            boolean high = false;
            if (!APPROVED.equals(key.status())) {
                text += "，未通过审批，不计入报废率";
            } else if (hasUsage) {
                var denominator = usage.get(new Material(key.code(), key.unit()));
                if (label(key.code()).isBlank() || unit.isBlank() || denominator == null) {
                    text += "，物料编码或单位未匹配，或对应多个品类，不计算报废率";
                } else if (denominator.signum() <= 0) {
                    text += "，同期净耗用为零或负数，不计算报废率";
                } else {
                    high = quantity.compareTo(denominator) > 0;
                    var rate = quantity.movePointRight(2).divide(denominator, 2, RoundingMode.HALF_UP);
                    computed = new Rate(key.code(), name, key.unit(), rate);
                    text += "，同期耗用 " + number(denominator) + unit + "，报废率 " + number(rate) + "%"
                            + (high ? "（异常高值）" : "");
                }
            }
            return new Finding(text, cost, high, computed);
        }
    }
}
