package com.wallace.whocool.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.Map;

public record SaveInventoryLedgerRequest(@Min(0) long version,
        @NotNull @Size(max = 2000) Map<String, Map<String, BigDecimal>> inputs) { }
