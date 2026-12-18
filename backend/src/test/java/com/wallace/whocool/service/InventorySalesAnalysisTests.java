package com.wallace.whocool.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.wallace.whocool.vo.InventoryModels;
import com.wallace.whocool.vo.SalesModels;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class InventorySalesAnalysisTests {
    private InventoryModels.Ledger ledger(InventoryModels.LedgerRow... rows) {
        return new InventoryModels.Ledger("id", 1, 2, 1, null, "2024-02", List.of(rows), null, null, "店名",
                LocalDate.parse("2024-01-31"), "盘点");
    }

    private InventoryModels.LedgerRow row(String code, Map<String, BigDecimal> values) {
        var material = new InventoryModels.Material(0, code, "鸡肉", "千克", new BigDecimal("100"), null, null, null);
        return new InventoryCalculator().row(material, values);
    }

    private SalesModels.Usage usage(SalesModels.Material... rows) {
        return new SalesModels.Usage(List.of(rows), List.of(), List.of(), List.of());
    }

    @Test
    void replacesCountWithAbsoluteThenAddsRelativeAndSubtractsScrapOnce() {
        var values = Map.of("G", new BigDecimal("75"), "K", new BigDecimal("80"), "L", new BigDecimal("2"),
                "C", new BigDecimal("20"), "transferIn", new BigDecimal("4"), "transferOut", new BigDecimal("2"),
                "I", new BigDecimal("5"), "E", new BigDecimal("30"));
        var row = row("001", values);
        var result = InventorySalesAnalysis.compare(ledger(row), usage(
                new SalesModels.Material("001", "鸡肉", "克", new BigDecimal("31000")),
                new SalesModels.Material("001", "鸡肉", "kg", BigDecimal.ONE.negate())));
        assertThat(result.period()).isEqualTo("2024-02-01 至 2024-02-29");
        assertThat(row.calculated().get("N")).isEqualByComparingTo("-5");
        assertThat(result.details().toString()).contains("调整后现存 82，报废 5，推算 35，理论 30，差额 5", "待核实");
    }

    @Test
    void keepsRealZeroAndDoesNotRequireLedgerSalesColumnOrDiscardReturns() {
        var record = ledger(row("1", Map.of("C", BigDecimal.ZERO, "G", new BigDecimal("100"))));
        var zero = InventorySalesAnalysis.compare(record, usage(new SalesModels.Material("1", "肉", "克", BigDecimal.ZERO)));
        assertThat(zero.details().toString()).contains("推算 0，理论 0，差额 0");
        var returns = InventorySalesAnalysis.compare(record, usage(new SalesModels.Material("1", "肉", "克", BigDecimal.TEN.negate())));
        assertThat(returns.details().toString()).contains("理论 -0.01，差额 0.01");
    }

    @Test
    void skipsAmbiguousIncompleteAndMixedUnits() {
        var inputs = Map.of("C", BigDecimal.ZERO, "G", BigDecimal.ONE);
        var record = ledger(row("001", inputs), row("001", inputs), row("2", inputs), row("3", Map.of()), row("4", inputs));
        var result = InventorySalesAnalysis.compare(record, usage(
                new SalesModels.Material("1", "肉", "千克", BigDecimal.ONE),
                new SalesModels.Material("2", "肉", "千克", BigDecimal.ONE),
                new SalesModels.Material("2", "肉", "袋", BigDecimal.ONE)));
        assertThat(result.details().toString()).contains("编码为空或重复", "单位不兼容", "缺少昨存", "台账未列出", "不能按零")
                .doesNotContain("，差额 0");
        var incomplete = new SalesModels.Usage(List.of(new SalesModels.Material("2", "肉", "千克", BigDecimal.ONE)),
                List.of(), List.of(new SalesModels.Issue("x", "商品", BigDecimal.ONE, "缺配方")), List.of());
        assertThat(InventorySalesAnalysis.compare(record, incomplete).details().toString())
                .contains("配方不完整").doesNotContain("，理论 1");
    }
}
