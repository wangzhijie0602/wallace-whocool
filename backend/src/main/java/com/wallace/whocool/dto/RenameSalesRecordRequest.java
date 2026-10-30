package com.wallace.whocool.dto;

import jakarta.validation.constraints.*;

public record RenameSalesRecordRequest(@NotNull @Min(0) Long version,
        @NotBlank @Size(max=120) @Pattern(regexp="[^\\p{Cntrl}]*") String name) { }
