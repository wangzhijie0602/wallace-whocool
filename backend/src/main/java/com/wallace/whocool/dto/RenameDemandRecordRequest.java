package com.wallace.whocool.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record RenameDemandRecordRequest(
        @NotNull @Min(0) Long version,
        @NotBlank @Size(max=120) @Pattern(regexp="[^\\p{Cntrl}]*") String name) { }