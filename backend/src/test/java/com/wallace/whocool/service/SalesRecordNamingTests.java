package com.wallace.whocool.service;

import com.wallace.whocool.entity.ManyibaoAccount;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SalesRecordNamingTests {
    @Test
    void truncationKeepsUnicodeCharactersWhole() {
        String prefix = "店".repeat(59);
        var account = account(prefix + Character.toString(0x1F3EA));
        LocalDate day = LocalDate.of(2026, 10, 1);

        assertThat(SalesRecordService.defaultName(account, day, day, "销售", "1234567890"))
                .isEqualTo(prefix + " 2026-10-01 至 2026-10-01 销售 · 12345678");
    }

    @Test
    void emptySanitizedRemarkFallsBackToTheAccountName() {
        var account = account("\u0001\u0002");
        LocalDate day = LocalDate.of(2026, 10, 1);

        assertThat(SalesRecordService.defaultName(account, day, day, "腌制消耗", "1234567890"))
                .startsWith("store 2026-10-01");
    }

    private static ManyibaoAccount account(String remark) {
        OffsetDateTime timestamp = OffsetDateTime.parse("2026-10-01T12:00:00+08:00");
        return new ManyibaoAccount(11, 1, "store", "encrypted", remark, timestamp, timestamp);
    }
}
