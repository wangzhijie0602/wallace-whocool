package com.wallace.whocool.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record RenameInventoryLedgerRequest(@Min(0) long version,
        @NotBlank @Size(max=120) @Pattern(regexp="[^\\p{Cntrl}]*") String name) { }
