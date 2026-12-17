package com.wallace.whocool.service;

import com.wallace.whocool.service.InventoryService.AnalysisSnapshot;
import com.wallace.whocool.vo.InventoryModels.Ledger;
import com.wallace.whocool.vo.InventoryModels.LedgerRow;
import com.wallace.whocool.vo.InventoryModels.Material;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class InventoryComparisonTests {
    private final InventoryCalculator calculator = new InventoryCalculator();

    private Ledger ledger(int monthsAgo, LedgerRow... rows) {
        return new Ledger("ledger", 1, 1, 1, null, "", List.of(rows), null, null, "",
                LocalDate.of(2026, 1, 31).minusMonths(monthsAgo), "盘点");
    }

    private LedgerRow row(String code, String unit, int difference) {
        var material = new Material(0, code, "物料" + code, unit, BigDecimal.TEN, null, null, null);
        return calculator.row(material, Map.of("C", BigDecimal.ZERO, "E", BigDecimal.ZERO,
                "G", BigDecimal.valueOf(10 + difference)));
    }

    @Test
    void comparesExactKeysAcrossYearBoundaryWithoutUsingRowOrder() {
        var current = ledger(0, row("A", "个", -4), row("B", "千克", 1), row("C", "箱", -2));
        var last = ledger(1, row("B", "千克", -5), row("C", "箱", 0), row("A", "个", -2));
        var older = ledger(2, row("A", "个", -1));
        var review = InventoryComparison.facts(new AnalysisSnapshot(current, List.of(last, older))).review();
        assertThat(review.basis()).contains("2025-11-30", "2025-12-31", "2026-01-31", "可比 3 行");
        assertThat(review.signals()).hasSize(2);
        assertThat(review.signals().getFirst()).contains("连续 3 期", "幅度至少翻倍", "-1 → -2 → -4");
        assertThat(review.signals().getLast()).contains("正负反转", "-5 → 1");
    }

    @Test
    void missingMonthsDuplicateCodesIncompatibleUnitsAndBlankInputsBreakContinuity() {
        var a = row("A", "箱", -1);
        var current = ledger(0, a);
        var older = ledger(2, a);
        for (var last : List.of(ledger(1, a, a), ledger(1, row("A", "个", -1)),
                ledger(1, row("B", "箱", -1)), ledger(1, calculator.row(a.source(), Map.of())))) {
            assertThat(InventoryComparison.facts(new AnalysisSnapshot(current, List.of(last, older)))
                    .review().signals()).isEmpty();
        }
        assertThat(InventoryComparison.facts(new AnalysisSnapshot(current, List.of(older))).review().signals()).isEmpty();
        assertThat(InventoryComparison.facts(new AnalysisSnapshot(current, List.of(ledger(1, a))))
                .review().signals()).singleElement().asString().contains("连续 2 期").doesNotContain("突变");
    }

    @Test
    void ranksSignedLedgerAmountsAndAddsScrapOnlyOnce() {
        var source = row("A", "箱", 0).source();
        var manual = calculator.row(source, Map.of("C", BigDecimal.ZERO, "E", BigDecimal.ZERO,
                "G", BigDecimal.valueOf(5), "I", BigDecimal.valueOf(2), "O", new BigDecimal("2.25")), BigDecimal.TEN);
        var reference = calculator.row(row("B", "个", -1).source(), row("B", "个", -1).inputs(), BigDecimal.TEN);
        var current = ledger(0, manual, row("C", "个", 1), row("D", "箱", -5), reference);
        var lines = InventoryComparison.amounts(current);
        assertThat(lines).hasSize(3);
        assertThat(lines.getFirst()).contains("物料B", "参考价", "-10.00 元");
        assertThat(lines.get(1)).contains("物料A", "-3箱", "手填价", "-6.75 元");
        assertThat(lines.getLast()).contains("1 行负差异缺少单价");
        var facts = InventoryComparison.facts(new AnalysisSnapshot(current, List.of()));
        assertThat(facts.review().checks().toString()).contains("报废单", "不再扣减");
        assertThat(facts.toString()).doesNotContain("2.25", "6.75", "10.00");
    }
}
