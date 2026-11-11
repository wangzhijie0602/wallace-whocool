package com.wallace.whocool.service;

import com.wallace.whocool.vo.SalesModels;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class MarinadeCalculatorTests {
    @Test
    void matchesHlsUnitsAndRoundsOnlyTheDailyTotals() {
        LocalDate date = LocalDate.of(2026, 10, 24);
        var commonRecipe = new SalesUsageCalculator.Product("已记录", List.of(
            ingredient("腿肉", "片", "1"), ingredient("原味鸡排（小）", "片", "0.4"),
            ingredient("肉丁", "kg", "0.1"), ingredient("翅中", "克", "5"),
            ingredient("鸡米花盒", "个", "1"), ingredient("切全翅", "对", "0.5"),
            ingredient("汉堡面包", "个", "1")));
        var products = Map.of("SP", commonRecipe, "PL", commonRecipe,
            "GIFT", new SalesUsageCalculator.Product("_礼品", commonRecipe.ingredients()));
        var result = MarinadeCalculator.calculate(List.of(
            new MarinadeCalculator.DailySales(date, false, List.of(
                row("SP", "香辣鸡腿堡", "1"), row("PL", "鸡腿堡", "1"),
                row("PL", "鸡腿堡", "-0.25"), row("GIFT", "礼品", "99"), row("UNKNOWN", "未匹配", "2"))),
            new MarinadeCalculator.DailySales(date.plusDays(1), true, List.of())), products);

        assertThat(result.items()).hasSize(15);
        assertThat(result.items().getFirst().rule()).isEqualTo("25 片 / 包");
        assertThat(result.items().getLast().name()).isEqualTo("面包");
        assertThat(result.items().getLast().rule()).isEqualTo("20 个 / 包");
        assertThat(result.days().getFirst().quantities()).containsExactly(
            "0.0", "0.0", "0.1", "0.0", "0.0", "0.0", "0.0", "0.0",
            "0.0", "0.2", "0.9", "0.0", "0.0", "0.0", "0.1");
        assertThat(result.days().getLast().quantities()).isNull();
        assertThat(result.issues()).hasSize(4).allSatisfy(issue -> assertThat(issue.date()).isEqualTo(date));
        assertThat(result.issues()).anySatisfy(issue -> assertThat(issue.sale().reason()).isEqualTo("商品编码未匹配"));
        assertThat(result.details()).anySatisfy(detail -> {
            assertThat(detail.preparation()).isEqualTo("鸡米花");
            assertThat(detail.ingredient().materialName()).isEqualTo("肉丁");
            assertThat(detail.ingredient().unit()).isEqualTo("kg");
            assertThat(detail.quantity()).isEqualTo("0.1");
        });
        assertThat(result.details()).anySatisfy(detail -> {
            assertThat(detail.preparation()).isEqualTo("面包");
            assertThat(detail.ingredient().materialName()).isEqualTo("汉堡面包");
            assertThat(detail.quantity()).isEqualTo("0.05");
            assertThat(detail.unit()).isEqualTo("包");
        });
    }

    private static SalesUsageCalculator.Ingredient ingredient(String name, String unit, String amount) {
        return new SalesUsageCalculator.Ingredient(name, name, unit, new BigDecimal(amount));
    }

    private static SalesModels.Row row(String code, String name, String quantity) {
        return new SalesModels.Row(code, name, new BigDecimal(quantity));
    }
}
