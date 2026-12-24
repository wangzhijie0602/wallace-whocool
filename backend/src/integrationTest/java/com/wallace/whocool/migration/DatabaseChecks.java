package com.wallace.whocool.migration;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** 仅在独立的本机开发库运行。不同于随机前缀测试，这些检查会短暂提交样本并清理。 */
@Tag("database")
class DatabaseChecks {
    @BeforeAll
    static void initialize() throws Exception {
        MysqlTestDatabase.migrate();
        // 重复启动不能再次执行已应用的迁移。
        assertThat(MysqlTestDatabase.migrate()).isZero();
    }

    @Test
    void businessTransactions() throws Exception {
        BusinessChecks.runChecks();
    }

    @Test
    void concurrentInventoryUpdates() throws Exception {
        InventoryRaceCheck.runChecks();
    }

    @Test
    void concurrentTaskLeases() throws Exception {
        TaskQueueCheck.runChecks();
    }

    @Test
    void concurrentAiQuota() throws Exception {
        AiQuotaCheck.runChecks();
    }

    @Test
    void httpSessionAndPermissions() throws Exception {
        MysqlHttpCheck.runChecks();
    }
}
