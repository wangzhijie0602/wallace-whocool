package com.wallace.whocool.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.wallace.whocool.vo.DemandModels.Goods;
import com.wallace.whocool.vo.DemandModels.Line;
import com.wallace.whocool.vo.DemandModels.Mapping;
import com.wallace.whocool.vo.DemandModels.Source;
import com.wallace.whocool.vo.DemandModels.Summary;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DemandAnalysisTests {
    private final Map<String, MaterialPriceService.Price> prices =
            Map.of("m", new MaterialPriceService.Price("m", "千克", new BigDecimal("37.5")));

    private Goods goods(String spec, String unit, String quantity, String amount) {
        var mapping = new Mapping("m", "鸡肉", unit, BigDecimal.ONE, "千克", new BigDecimal(quantity), "已匹配");
        return new Goods("D", "鸡肉", spec, "箱", BigDecimal.ONE, 0, mapping, null,
                amount == null ? null : new BigDecimal(amount), false, null);
    }

    private Summary summary(Goods... goods) {
        return new Summary(1, 1, goods.length, 0, 0, List.of(goods), List.of(), List.of());
    }

    private DemandAnalysis.Result compare(Summary now, Summary before) {
        return DemandAnalysis.compare(now, "本期", before, "基期", true, prices);
    }

    @Test
    void alignsUnitsAndWeightsPricesWithoutExposingMoney() {
        var now = summary(goods("1KG * 2", "千克", "1", "20"), goods("1kg×2", "千克", "3", "100"));
        var base = summary(goods("１０００g×２", "克", "2000", "48"));
        var report = compare(now, base);
        assertThat(report.facts().details().toString()).contains("2 → 4", "采购量变化 +2（100%）");
        assertThat(report.prices().toString()).contains("本店基期 24，本期 30", "进价变化 +6（25%）", "共享参考价 37.5");
        var hidden = DemandAnalysis.compare(now, "本期", base, "基期", false, Map.of());
        assertThat(hidden.facts()).isEqualTo(report.facts());
        assertThat(hidden.prices()).isEmpty();
    }

    @Test
    void ranksPriceMovementsSeparatelyFromModelQuantities() {
        var old = new java.util.ArrayList<Goods>();
        var now = new java.util.ArrayList<Goods>();
        for (int i = 1; i <= 21; i++) {
            old.add(item(i, 1, 1));
            now.add(item(i, i, i * (22 - i)));
        }
        var current = summary(now.toArray(Goods[]::new));
        var base = summary(old.toArray(Goods[]::new));
        var report = compare(current, base);
        assertThat(report.prices()).hasSize(20);
        assertThat(report.prices().getFirst()).startsWith("物料1（");
        assertThat(report.facts().details().toString()).containsSubsequence("物料21（", "物料20（").doesNotContain("物料1（");
        assertThat(DemandAnalysis.compare(current, "本期", base, "基期", false, Map.of()).facts()).isEqualTo(report.facts());
    }

    private Goods item(int index, int quantity, int amount) {
        var mapping = new Mapping("m" + index, "物料" + index, "袋", BigDecimal.ONE, "袋",
                BigDecimal.valueOf(quantity), "已匹配");
        return new Goods("d" + index, "物料", "1袋", "袋", BigDecimal.valueOf(quantity), 0, mapping, null,
                BigDecimal.valueOf(amount), false, null);
    }

    @Test
    void missingPriceNeverUsesReferenceAndZeroRemainsZero() {
        var base = summary(goods("2袋", "克", "500", "0"));
        var incomplete = compare(summary(goods("2袋", "克", "500", null)), base);
        assertThat(incomplete.prices().toString()).contains("本店基期 0，本期 —", "缺价", "共享参考价 0.0375");
        assertThat(compare(summary(goods("2袋", "克", "500", "25")), base).prices().toString())
                .contains("基期非正，不计算涨跌幅");
        assertThat(compare(base, null).facts().details().toString()).contains("缺少同店更早");
    }

    @Test
    void refusesChangedMixedOrIncompatiblePacks() {
        var base = summary(goods("2袋", "克", "500", "25"));
        var changed = compare(summary(goods("4袋", "克", "1000", "60")), base);
        assertThat(changed.facts().details().toString()).contains("规格或换算关系变化").doesNotContain("采购量变化");
        assertThat(changed.prices().toString()).doesNotContain("进价变化");
        assertThat(compare(summary(goods("2袋", "升", "1", "25")), base).prices().toString()).contains("单位无法统一");
        var lines = List.of(new Line("1", "D", "鸡肉", "2袋", "箱", BigDecimal.ONE, null, null, null),
                new Line("2", "D", "鸡肉", "4袋", "箱", BigDecimal.ONE, null, null, null));
        var mixed = new Summary(1, 1, 2, 0, 0, base.goods(), List.of(), List.of(new Source(null, null, false, lines)));
        assertThat(compare(mixed, base).prices().toString()).contains("本期 —", "混合规格").doesNotContain("进价变化");
    }
}
