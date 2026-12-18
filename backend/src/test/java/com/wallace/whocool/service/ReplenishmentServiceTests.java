package com.wallace.whocool.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.vo.Replenishment.Input;
import com.wallace.whocool.vo.Replenishment.Item;
import com.wallace.whocool.vo.Replenishment.Pack;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class ReplenishmentServiceTests {
    private static final BigDecimal ZERO = BigDecimal.ZERO;
    private static final BigDecimal ONE = BigDecimal.ONE;
    private static final Item ITEM = new Item("1", "鸡肉", "千克", "0.66666667", List.of(new Pack("A", "箱", "2")));

    @Test
    void roundsOnlyAfterSubtractingAvailableStock() {
        var exact = new Input("1", "A", null, ZERO, ZERO, ZERO, 3);
        var line = ReplenishmentService.line(ITEM, exact, new BigDecimal("2"), 3, 3);
        assertThat(line.packs()).isEqualTo("1");
        assertThat(line.warnings()).isEmpty();
        var manual = new Input("1", "A", ONE, new BigDecimal("1.1"), ONE, ONE, 2);
        var result = ReplenishmentService.line(ITEM, manual, ZERO, 3, 3);
        assertThat(result.gap()).isEqualTo("2.1");
        assertThat(result.packs()).isEqualTo("2");
        assertThat(result.quantity()).isEqualTo("4");
        assertThat(result.warnings()).hasSize(2);
    }

    @Test
    void missingInventoryIsDifferentFromNoShortage() {
        var unknown = new Input("1", "A", null, ZERO, null, null, null);
        var line = ReplenishmentService.line(ITEM, unknown, ONE, 1, 1);
        assertThat(line.packs()).isNull();
        assertThat(line.warnings()).contains("缺少现存", "缺少在途数量", "到货剩余保质期未知");
        var enough = new Input("1", "A", null, ZERO, ONE, ONE, null);
        assertThat(ReplenishmentService.line(ITEM, enough, ONE, 1, 1).packs()).isEqualTo("0");
    }

    @Test
    void expiredOnArrivalCannotSupplyTheGap() {
        var expired = new Input("1", "A", ONE, ZERO, ZERO, ZERO, 0);
        var line = ReplenishmentService.line(ITEM, expired, ONE, 1, 3);
        assertThat(line.packs()).isNull();
        assertThat(line.warnings()).contains("到货即过期，请更换批次");
    }

    @Test
    void requiresUsableDailyAndKnownPack() {
        var item = new Item("1", "鸡肉", "千克", null, List.of());
        var input = new Input("1", null, null, ZERO, ZERO, ZERO, null);
        assertThat(ReplenishmentService.line(item, input, ONE.negate(), 1, 1).warnings())
                .contains("缺少可换算的配送规格", "请补充预期日耗");
        var forged = new Input("1", "B", ONE, ZERO, ZERO, ZERO, null);
        assertThatThrownBy(() -> ReplenishmentService.line(ITEM, forged, ONE, 1, 1)).isInstanceOf(ApiException.class);
    }
}
