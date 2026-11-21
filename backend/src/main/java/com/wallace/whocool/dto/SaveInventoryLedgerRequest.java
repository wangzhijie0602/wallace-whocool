package com.wallace.whocool.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.Map;

/** 保存完整手填输入。初次保存也必须显式提交读取时的台账版本。 */
public record SaveInventoryLedgerRequest(@NotNull @Min(0) Long version,
        @NotNull @Size(max = 2000) Map<String, Map<String, BigDecimal>> inputs) { }
