package com.wallace.whocool.service;

import static com.wallace.whocool.service.AnalysisFacts.label;
import static com.wallace.whocool.service.AnalysisFacts.number;

import com.wallace.whocool.vo.AnalysisReport.Facts;
import com.wallace.whocool.vo.AnalysisReport.Metric;
import com.wallace.whocool.vo.DemandModels.Goods;
import com.wallace.whocool.vo.DemandModels.Summary;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/** 数量使用保存时已做包装修正的换算结果，避免再次乘换算系数。所有价格仅供本次本地复核。 */
final class DemandAnalysis {
    private static final int LIMIT = 20;
    private static final int SCALE = 8;
    private static final Pattern MEASURE = Pattern.compile("(?<![0-9.])([0-9]{1,20}(?:[.][0-9]{1,12})?)(千克|毫升|kg|ml|克|升|g|l)(?![a-z])");

    private DemandAnalysis() { }

    record Result(Facts facts, List<String> prices) { }
    /** 仅供有单价权限的本地预警使用。缺价、无有效数量或混合规格时不输出价格。 */
    record Price(String code, String name, String unit, BigDecimal value) { }

    static List<Price> alertPrices(Summary summary) {
        var prices = new ArrayList<Price>();
        group(summary).forEach((code, total) -> {
            var price = total.price(total.quantity);
            if (price != null && price.signum() > 0 && total.unit != null && !total.unit.isBlank()
                    && total.packs.size() == 1) {
                prices.add(new Price(code, total.name, total.unit, price));
            }
        });
        return prices;
    }

    private record Delivery(String code, String unit) { }
    private record Pack(String specification, String deliveryUnit, String factor, String conversionUnit) { }
    private record Change(String text, BigDecimal magnitude) { }

    // 数量与价格分别排序，价格及其排名均不得影响模型摘要。不可比项、非正基期排在可算涨跌幅的项之后。
    private static List<String> ranked(List<Change> changes) {
        return changes.stream().sorted(Comparator.comparing(Change::magnitude, Comparator.reverseOrder()))
                .limit(LIMIT).map(Change::text).toList();
    }

    private static Change change(String text, String reason, BigDecimal current, BigDecimal previous) {
        BigDecimal magnitude = BigDecimal.valueOf(-1);
        if (reason.isEmpty() && current != null && previous != null && previous.signum() > 0) {
            magnitude = current.subtract(previous).abs().divide(previous, SCALE, RoundingMode.HALF_UP);
        }
        return new Change(text, magnitude);
    }

    /** 无基期时 previous 为空。共享参考价只作单列对照，不能填补门店采购金额。 */
    static Result compare(Summary current, String period, Summary previous, String baseline,
            boolean showPrices, Map<String, MaterialPriceService.Price> references) {
        var now = group(current);
        var before = previous == null ? Map.<String, Total>of() : group(previous);
        var codes = new TreeSet<>(now.keySet());
        codes.addAll(before.keySet());
        var details = new ArrayList<String>();
        var quantities = new ArrayList<Change>();
        var prices = new ArrayList<Change>();
        details.add("仅统计所选配送单，使用保存时的标准数量。未列出不代表采购为零。");
        details.add(previous == null ? "缺少同店更早的等长记录，仅展示本期。"
                : "基期 " + baseline + "，取最近不重叠的等长记录。数量按基期 → 本期展示。");
        int comparable = 0;
        int changed = 0;
        if (codes.size() > LIMIT) details.add("按采购量涨跌幅绝对值优先列前 " + LIMIT + " 项。");
        for (String code : codes) {
            Total a = before.get(code);
            Total b = now.get(code);
            Total target = b == null ? a : b;
            String unit = target.unit;
            BigDecimal oldQty = a == null ? null : a.quantityIn(unit);
            BigDecimal qty = b == null ? null : b.quantityIn(unit);
            String reason = "";
            if ((a != null && a.mixed) || (b != null && b.mixed)) {
                reason = "单期混合规格，需复核";
                changed++;
            } else if (b != null && b.quantity == null) reason = "数量缺失或单位无法统一";
            else if (a == null) reason = previous == null ? "无基期" : "基期未列出";
            else if (b == null) reason = "本期未列出";
            else if (oldQty == null || qty == null) reason = "数量缺失或单位无法统一";
            else if (!a.packs.equals(b.packs)) {
                reason = "规格或换算关系变化，需复核";
                changed++;
            } else comparable++;
            String name = target.name + "（" + label(unit) + "）";
            String values = previous == null ? value(qty) : value(oldQty) + " → " + value(qty);
            String detail = name + "：" + values + "，" + (reason.isEmpty()
                    ? "采购量变化 " + delta(qty, oldQty) : reason);
            quantities.add(change(detail, reason, qty, oldQty));
            if (showPrices) {
                var reference = MaterialPriceService.inUnit(references.get(code), unit);
                var oldPrice = a == null ? null : a.price(oldQty);
                var price = b == null ? null : b.price(qty);
                String movement = !reason.isEmpty() ? reason : oldPrice == null || price == null
                        ? "缺价或数量非正，不比较" : "进价变化 " + delta(price, oldPrice);
                String review = name + "：本店基期 " + value(oldPrice) + "，本期 " + value(price)
                        + "，" + movement + "；共享参考价 " + value(reference);
                prices.add(change(review, reason, price, oldPrice));
            }
        }
        details.addAll(ranked(quantities));
        int skipped = (int) current.goods().stream().filter(g -> !mapped(g)).count();
        if (skipped > 0) details.add("本期有 " + skipped + " 项未匹配物料，未纳入比较。");
        var metrics = List.of(new Metric("本期货单", current.orderCount()), new Metric("本期物料", now.size()),
                new Metric("可比物料", comparable), new Metric("规格变化", changed), new Metric("未匹配项", skipped));
        return new Result(new Facts("进货分析 · 采购量与规格", period, metrics, List.copyOf(details)), ranked(prices));
    }

    private static boolean mapped(Goods goods) {
        return goods.mapping() != null && goods.mapping().materialCode() != null && !goods.mapping().materialCode().isBlank();
    }

    private static Map<String, Total> group(Summary summary) {
        // 汇总行只保留第一种规格，须检查原始明细，防止同配送编码混入不同包装。
        var specs = new HashMap<Delivery, Set<String>>();
        for (var source : summary.sources()) {
            for (var line : source.lines()) {
                specs.computeIfAbsent(new Delivery(line.code(), line.unit()), ignored -> new HashSet<>())
                        .add(spec(line.specification()));
            }
        }
        var totals = new HashMap<String, Total>();
        for (var goods : summary.goods()) {
            if (!mapped(goods)) continue;
            var total = totals.computeIfAbsent(goods.mapping().materialCode(), ignored -> new Total(goods));
            var variants = specs.getOrDefault(new Delivery(goods.code(), goods.unit()), Set.of(spec(goods.specification())));
            total.add(goods, variants);
        }
        return totals;
    }

    private static String spec(String text) {
        String normalized = Normalizer.normalize(text == null ? "" : text, Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT).replaceAll("(?U)\\s+", "").replace('*', '×').replaceAll("(?<=\\d)x(?=\\d)", "×");
        // 只归一明确的质量、体积，不从自由文本推测箱、袋、片等包装系数。
        return MEASURE.matcher(normalized).replaceAll(match -> {
            String unit = match.group(2);
            String target = MaterialUnits.factor(unit, "克") != null ? "克" : "毫升";
            return number(new BigDecimal(match.group(1)).multiply(MaterialUnits.factor(unit, target))) + target;
        });
    }

    private static String value(BigDecimal n) {
        return n == null ? "—" : number(n);
    }

    private static String delta(BigDecimal current, BigDecimal previous) {
        var difference = current.subtract(previous);
        String change = (difference.signum() > 0 ? "+" : "") + number(difference);
        if (previous.signum() <= 0) return change + "（基期非正，不计算涨跌幅）";
        return change + "（" + number(difference.movePointRight(2).divide(previous, 2, RoundingMode.HALF_UP)) + "%）";
    }

    private static final class Total {
        private final String name;
        private final String unit;
        private final Set<Pack> packs = new HashSet<>();
        private boolean mixed;
        private BigDecimal quantity = BigDecimal.ZERO;
        private BigDecimal amount = BigDecimal.ZERO;

        private Total(Goods goods) {
            name = label(goods.mapping().materialName());
            unit = goods.mapping().standardUnit();
        }

        private void add(Goods goods, Set<String> variants) {
            var mapping = goods.mapping();
            var conversion = MaterialUnits.factor(mapping.standardUnit(), unit);
            // 缺少数量或出现混合规格时，不能用部分数量计算单价。
            mixed |= variants.size() != 1;
            if (conversion == null || mapping.quantity() == null || goods.missingQuantityLines() > 0 || mixed) {
                quantity = null;
            } else if (quantity != null) {
                quantity = quantity.add(mapping.quantity().multiply(conversion));
            }
            if (goods.amount() == null) amount = null;
            else if (amount != null) amount = amount.add(goods.amount());
            for (String variant : variants) {
                String factorUnit = mapping.conversionUnit();
                BigDecimal factor = mapping.factor();
                if (factor != null && MaterialUnits.factor(factorUnit, "克") != null) {
                    factor = factor.multiply(MaterialUnits.factor(factorUnit, "克"));
                    factorUnit = "克";
                } else if (factor != null && MaterialUnits.factor(factorUnit, "毫升") != null) {
                    factor = factor.multiply(MaterialUnits.factor(factorUnit, "毫升"));
                    factorUnit = "毫升";
                }
                packs.add(new Pack(variant, goods.unit(), value(factor), factorUnit));
            }
        }

        private BigDecimal quantityIn(String target) {
            var factor = MaterialUnits.factor(unit, target);
            return quantity == null || factor == null ? null : quantity.multiply(factor);
        }

        // 对合并的配送行先累计金额再除以统一数量，避免对不同批量的单价做算术平均。
        private BigDecimal price(BigDecimal qty) {
            return amount == null || qty == null || qty.signum() <= 0 ? null : amount.divide(qty, SCALE, RoundingMode.HALF_UP);
        }
    }
}
