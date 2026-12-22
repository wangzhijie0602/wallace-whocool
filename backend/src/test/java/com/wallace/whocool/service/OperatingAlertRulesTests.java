package com.wallace.whocool.service;

import static com.wallace.whocool.service.OperatingAlertRules.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class OperatingAlertRulesTests {
    @Test
    void medianRequiresThreePriorValues() {
        assertThat(median(List.of(BigDecimal.ONE, BigDecimal.TEN))).isNull();
        assertThat(median(List.of(BigDecimal.ONE, BigDecimal.TEN, BigDecimal.TWO))).isEqualByComparingTo("2");
        assertThat(median(List.of(BigDecimal.ONE, BigDecimal.TEN, BigDecimal.TWO, BigDecimal.ZERO)))
                .isEqualByComparingTo("1.5");
    }

    @Test
    void thresholdsIncludeBoundariesAndGuardSmallChanges() {
        assertThat(SALES.direction(BigDecimal.TEN, BigDecimal.ZERO)).isEqualTo("HIGH");
        assertThat(SALES.direction(BigDecimal.ONE, BigDecimal.ZERO)).isEqualTo("NORMAL");
        assertThat(SALES.direction(BigDecimal.valueOf(70), BigDecimal.valueOf(100))).isEqualTo("LOW");
        assertThat(SCRAP.direction(new BigDecimal("6.99"), BigDecimal.TWO)).isEqualTo("NORMAL");
        assertThat(SCRAP.direction(BigDecimal.valueOf(7), BigDecimal.TWO)).isEqualTo("HIGH");
        assertThat(DEMAND.direction(BigDecimal.valueOf(12), BigDecimal.TEN)).isEqualTo("HIGH");
        assertThat(DEMAND.direction(BigDecimal.valueOf(11), BigDecimal.TEN)).isEqualTo("NORMAL");
        assertThat(INVENTORY.direction(BigDecimal.TWO, BigDecimal.ONE)).isEqualTo("HIGH");
        assertThat(INVENTORY.direction(new BigDecimal("0.99"), BigDecimal.ZERO)).isEqualTo("NORMAL");
    }
}
