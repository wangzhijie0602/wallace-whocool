package com.wallace.whocool.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.wallace.whocool.vo.SalesModels;
import com.wallace.whocool.vo.ScrapModels;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ScrapAnalysisTests {
    private final LocalDate day = LocalDate.parse("2026-03-01");

    private ScrapModels.Source source(String status, String unit, BigDecimal amount) {
        var bill = new ScrapModels.Bill("id", "store", "门店", "单号", day, status, "原因", null);
        var line = new ScrapModels.Line("1", "2", "m", "鸡肉", unit, BigDecimal.ONE, null, amount);
        return new ScrapModels.Source(bill, List.of(line), null, false);
    }

    private final ScrapModels.Summary summary = new ScrapModels.Summary(4, 4, 4, 0, List.of(), List.of(
            source("reviewing", "克", null), source("approved", "克", BigDecimal.ZERO),
            source("approved", "克", BigDecimal.ZERO), source("approved", "袋", BigDecimal.TEN)));

    private SalesModels.Detail sales(int count, boolean recipe) {
        var rows = List.of(new SalesModels.Row("p", "商品", BigDecimal.valueOf(count)));
        var ingredient = new SalesUsageCalculator.Ingredient("m", "鸡肉", "克", BigDecimal.ONE);
        var product = new SalesUsageCalculator.Product("已记录", List.of(ingredient));
        var usage = SalesUsageCalculator.calculate(rows, recipe ? Map.of("p", product) : Map.of());
        return new SalesModels.Detail(null, rows, usage, "");
    }

    @Test
    void separatesApprovalUnitsMissingAndZeroAndDoesNotFlagExactlyOneHundredPercent() {
        var result = ScrapAnalysis.summarize(summary, day, day, true, sales(2, true));
        assertThat(result.facts().details().toString()).contains("督导审批中 1 单", "督导审批通过 3 单",
                "报废 2克", "报废率 100%", "单位未匹配", "不计入报废率").doesNotContain("（异常高值）", "元");
        assertThat(result.amounts().toString()).contains("估价缺失 1 行", "：0 元", "：10 元");
    }

    @Test
    void avoidsInvalidRatesAndWarnsAboutIncompleteData() {
        assertThat(details(0, true)).contains("无销量").doesNotContain("%");
        assertThat(details(-2, true)).contains("净耗用为零或负数").doesNotContain("报废率 -");
        assertThat(details(1, false)).contains("配方不完整").doesNotContain("%");
        assertThat(details(1, true)).contains("部分日期", "报废率 200%（异常高值）");
        var partial = new ScrapModels.Summary(5, 5, 0, 0, List.of(), summary.sources());
        assertThat(ScrapAnalysis.summarize(partial, day, day, true, sales(1, true)).facts().details().toString())
                .contains("报废明细不完整").doesNotContain("%");
    }

    @Test
    void doesNotReuseOneSalesDenominatorForTwoMaterialIds() {
        var first = source("approved", "克", BigDecimal.ONE);
        var second = new ScrapModels.Source(first.info(), List.of(
                new ScrapModels.Line("2", "3", "m", "鸡肉", "克", BigDecimal.ONE, null, null)), null, false);
        var duplicate = new ScrapModels.Summary(2, 2, 0, 0, List.of(), List.of(first, second));
        assertThat(ScrapAnalysis.summarize(duplicate, day, day, true, sales(2, true)).facts().details().toString())
                .contains("对应多个品类").doesNotContain("报废率 50%");
    }

    private String details(int count, boolean recipe) {
        return ScrapAnalysis.summarize(summary, day, day.plusDays(1), true, sales(count, recipe)).facts().details().toString();
    }
}
