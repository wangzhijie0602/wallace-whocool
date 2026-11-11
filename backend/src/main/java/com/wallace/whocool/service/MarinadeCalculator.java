package com.wallace.whocool.service;

import com.wallace.whocool.vo.MarinadeModels;
import com.wallace.whocool.vo.SalesModels;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

final class MarinadeCalculator {
    private MarinadeCalculator() { }

    private record Preparation(String name, String unit, int size, List<String> sourceUnits, List<String> aliases) {
        String rule() {
            return unit.equals("包") ? size + " " + sourceUnits.getFirst() + " / 包" : "按" + unit + "计数";
        }
    }
    record DailySales(LocalDate date, boolean cached, List<SalesModels.Row> rows) { }

    private static final List<Preparation> PREPARATIONS = List.of(
        new Preparation("辣肉", "包", 25, List.of("片", "个"), List.of()),
        new Preparation("香肉", "包", 25, List.of("片", "个"), List.of()),
        new Preparation("原味鸡排", "包", 12, List.of("片", "个"), List.of("原味鸡排", "原味鸡排（小）", "原味鸡排(小)")),
        new Preparation("鸿运热辣鸡排", "包", 12, List.of("片", "个"),
            List.of("鸿运热辣鸡排", "鸿运热辣鸡排（小）", "鸿运热辣鸡排(小)", "红运热辣鸡排", "红运热辣鸡排（小）", "红运热辣鸡排(小)")),
        new Preparation("伴翅", "包", 32, List.of("个"), List.of("伴翅")),
        new Preparation("西装鸡", "包", 4, List.of("只", "个"), List.of("西装鸡")),
        new Preparation("九块鸡", "个", 1, List.of("块", "个"), List.of("九块鸡", "原味九块鸡")),
        new Preparation("翅中", "个", 1, List.of("个"), List.of("翅中")),
        new Preparation("翅根", "包", 18, List.of("个"), List.of("翅根")),
        new Preparation("鸡米花", "包", 1000, List.of("克", "g"), List.of("鸡米花", "肉丁")),
        new Preparation("烤翅", "对", 1, List.of("对"), List.of("烤翅", "切全翅")),
        new Preparation("鸡腿", "个", 1, List.of("个"), List.of("鸡腿", "原味鸡腿")),
        new Preparation("荆楚翅根", "个", 1, List.of("个"), List.of("荆楚翅根", "荆楚风味翅根")),
        new Preparation("新奥腿排", "个", 1, List.of("个", "片"),
            List.of("新奥腿排", "新奥尔良腿排", "新奥尔良鸡腿排", "板烧风味鸡腿排")),
        new Preparation("面包", "包", 20, List.of("个"), List.of("汉堡面包", "面包"))
    );

    static MarinadeModels.Report calculate(List<DailySales> sales, Map<String, SalesUsageCalculator.Product> products) {
        var items = PREPARATIONS.stream().map(item -> new MarinadeModels.Item(item.name(), item.unit(), item.rule())).toList();
        var days = new ArrayList<MarinadeModels.Day>();
        var issues = new ArrayList<MarinadeModels.Issue>();
        var details = new ArrayList<MarinadeModels.Detail>();
        for (var day : sales) {
            days.add(new MarinadeModels.Day(day.date(), day.cached(),
                day.rows().isEmpty() ? null : quantities(day, products, issues, details)));
        }
        return new MarinadeModels.Report(items, days, issues, details);
    }

    private static List<String> quantities(DailySales day, Map<String, SalesUsageCalculator.Product> products,
            List<MarinadeModels.Issue> issues, List<MarinadeModels.Detail> details) {
        var totals = new BigDecimal[PREPARATIONS.size()];
        Arrays.fill(totals, BigDecimal.ZERO);
        var usage = SalesUsageCalculator.calculate(day.rows(), products);
        usage.issues().forEach(issue -> issues.add(new MarinadeModels.Issue(day.date(), issue)));
        for (var detail : usage.details()) {
            int index = target(detail.materialName(), detail.productName());
            if (index < 0) continue;
            var item = PREPARATIONS.get(index);
            BigDecimal amount = inBaseUnits(detail.quantity(), detail.unit(), item);
            if (amount == null) {
                String reason = detail.materialName() + "单位无法换算：" + detail.unit() + " → " + item.unit();
                issues.add(new MarinadeModels.Issue(day.date(),
                    new SalesModels.Issue(detail.productCode(), detail.productName(), detail.salesQuantity(), reason)));
                continue;
            }
            totals[index] = totals[index].add(amount);
            var converted = amount.divide(BigDecimal.valueOf(item.size()), MathContext.DECIMAL128);
            details.add(new MarinadeModels.Detail(day.date(), detail, item.name(),
                converted.stripTrailingZeros().toPlainString(), item.unit()));
        }
        var quantities = new ArrayList<String>(totals.length);
        for (int i = 0; i < totals.length; i++) {
            quantities.add(totals[i].divide(BigDecimal.valueOf(PREPARATIONS.get(i).size()), 1, RoundingMode.HALF_UP).toPlainString());
        }
        return quantities;
    }

    private static int target(String material, String product) {
        if ("腿肉".equals(material)) return product.contains("辣") ? 0 : 1;
        for (int i = 2; i < PREPARATIONS.size(); i++) {
            if (PREPARATIONS.get(i).aliases().contains(material)) return i;
        }
        return -1;
    }

    private static BigDecimal inBaseUnits(BigDecimal quantity, String unit, Preparation item) {
        if (item.unit().equals(unit)) return quantity.multiply(BigDecimal.valueOf(item.size()));
        String normalized = unit.toLowerCase(Locale.ROOT);
        if (item.sourceUnits().contains(normalized)) return quantity;
        if ("鸡米花".equals(item.name()) && Set.of("千克", "kg").contains(normalized)) return quantity.movePointRight(3);
        return null;
    }
}
