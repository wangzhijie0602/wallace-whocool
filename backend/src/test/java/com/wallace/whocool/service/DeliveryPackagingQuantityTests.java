package com.wallace.whocool.service;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.assertj.core.api.Assertions.assertThat;

class DeliveryPackagingQuantityTests {
    @Test
    @Timeout(5)
    void repeatedPackagingRelationshipsAreOnlyTraversedOnce() {
        String specification = ("3袋/箱；3盒/袋；3瓶/盒；3杯/瓶；3包/杯；3支/包；3个/支；3片/个；").repeat(8);
        var result = DeliveryPackagingQuantity.restore(
                new BigDecimal("0.00015242"), new BigDecimal("6561"), specification, "箱");

        assertThat(result.quantity()).isEqualByComparingTo("1");
        assertThat(result.note()).contains("1片");
    }

    @Test
    void contradictoryPackagingRelationshipsKeepTheOriginalQuantity() {
        var result = DeliveryPackagingQuantity.restore(
                new BigDecimal("0.333333"), new BigDecimal("12"), "3包/箱；4包/箱", "箱");

        assertThat(result.quantity()).isEqualByComparingTo("3.999996");
        assertThat(result.note()).isEmpty();
    }
}
