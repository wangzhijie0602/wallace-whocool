package com.wallace.whocool.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.Map;

/** 保存完整手填输入和按物料行索引提交的备注。省略备注字段时保留原备注，空对象清除备注。 */
public record SaveInventoryLedgerRequest(@NotNull @Min(0) Long version,
        @NotNull @Size(max = 2000) Map<String, Map<String, BigDecimal>> inputs,
        @Size(max = 2000) Map<String, String> remarks) { }
