package com.wallace.whocool.service;

import static com.wallace.whocool.service.AnalysisFacts.label;
import static com.wallace.whocool.service.AnalysisFacts.number;

import com.wallace.whocool.mapper.SalesRecordMapper.Coverage;
import com.wallace.whocool.vo.AnalysisReport.Facts;
import com.wallace.whocool.vo.AnalysisReport.Metric;
import com.wallace.whocool.vo.SalesModels.Row;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** 销售原件只有区间合计，按完整日期范围比较，不能切分跨期记录。 */
final class SalesAnalysis {
    private static final int LIMIT = 10;

    private SalesAnalysis() { }

    record Period(LocalDate start, LocalDate end) {
        long days() {
            return ChronoUnit.DAYS.between(start, end) + 1;
        }

        Period previous() {
            return new Period(start.minusDays(days()), start.minusDays(1));
        }

        String range() {
            return start + " 至 " + end;
        }
    }

    /** 基期缺失由覆盖统计判定。已获取的空报表计作无销售，不能与缺失混用。 */
    static Facts compare(Period period, Coverage coverage, List<Row> current, List<Row> previous) {
        boolean matched = coverage.previousCount() > 0;
        var products = new TreeMap<String, Product>();
        var now = collect(current, products, true);
        var base = collect(previous, products, false);
        var metrics = List.of(new Metric("每期天数", Math.toIntExact(period.days())),
                new Metric("本期商品数", now.products), new Metric("本期零值行", now.zeros),
                new Metric("本期退货行", now.returns), new Metric("基期记录数", coverage.previousCount()),
                new Metric("同段重复记录", coverage.currentCount() - 1 + Math.max(0, coverage.previousCount() - 1)),
                new Metric("其他重叠记录", coverage.overlaps()));
        var details = new ArrayList<String>();
        details.add("本期只取所选记录，重复与重叠记录不累加。" + now.summary());
        if (matched) {
            details.add("基期 " + period.previous().range() + "，取同段最新记录。" + base.summary());
            details.add("净销量变化 " + signed(now.net().subtract(base.net())) + "，" + growth(now.net(), base.net()));
            details.add("按净销量变化绝对值列前 " + LIMIT + " 项（基期 → 本期）。未列出商品按该期无贡献计算。");
        } else {
            details.add("缺少完整基期，请获取 " + period.previous().range() + " 的销售记录。仅列本期净销量绝对值前 " + LIMIT + " 项。");
        }
        details.add("按商品编码合并，结构占比按各期正向销量计算，退货单列。");
        // TreeMap 的编码顺序作为并列时的稳定次序，编码本身不进入模型。
        products.values().stream().sorted(Comparator.comparing((Product p) -> p.change().abs()).reversed())
                .limit(LIMIT).map(p -> p.describe(matched, now, base)).forEach(details::add);
        return new Facts("销售分析 · 净销量与商品结构", period.range(), metrics, List.copyOf(details));
    }

    private static Totals collect(List<Row> rows, Map<String, Product> products, boolean current) {
        var total = new Totals();
        for (var row : rows) {
            var product = products.computeIfAbsent(row.code(), key -> new Product(label(row.name())));
            var part = current ? product.now : product.base;
            if (!part.present) total.products++;
            part.add(row.quantity());
            total.add(row.quantity());
        }
        return total;
    }

    private static String signed(BigDecimal value) {
        return (value.signum() > 0 ? "+" : "") + number(value);
    }

    private static String growth(BigDecimal now, BigDecimal base) {
        if (base.signum() <= 0) return "基期净销量" + (base.signum() == 0 ? "为零" : "为负") + "，不计算增长率。";
        return "增长率 " + signed(now.subtract(base).movePointRight(2).divide(base, 2, RoundingMode.HALF_UP)) + "%。";
    }

    private static final class Product {
        private final String name;
        private final Totals now = new Totals();
        private final Totals base = new Totals();

        private Product(String name) {
            this.name = name;
        }

        private BigDecimal change() {
            return now.net().subtract(base.net());
        }

        private String describe(boolean matched, Totals current, Totals previous) {
            String value = now.value(current);
            if (!matched) return name + "：" + value;
            return name + "：" + base.value(previous) + " → " + value + "，贡献 " + signed(change());
        }
    }

    private static final class Totals {
        private BigDecimal positive = BigDecimal.ZERO;
        private BigDecimal returned = BigDecimal.ZERO;
        private int products;
        private int zeros;
        private int returns;
        private boolean present;

        private void add(BigDecimal quantity) {
            present = true;
            if (quantity.signum() < 0) {
                returned = returned.add(quantity);
                returns++;
            } else if (quantity.signum() > 0) {
                positive = positive.add(quantity);
            } else {
                zeros++;
            }
        }

        private BigDecimal net() {
            return positive.add(returned);
        }

        private String summary() {
            if (!present) return "空报表，无销售，净销量 0。";
            return "正向 " + number(positive) + "，退货 " + number(returned) + "，净销量 " + number(net())
                    + "，零值 " + zeros + " 行。";
        }

        private String value(Totals total) {
            if (!present) return "未列出";
            String share = total.positive.signum() == 0 ? "占比不可算"
                    : "占比 " + number(positive.movePointRight(2).divide(total.positive, 2, RoundingMode.HALF_UP)) + "%";
            return "净 " + number(net()) + (returns > 0 ? "（退货 " + number(returned) + "）" : "") + "，" + share;
        }
    }
}
