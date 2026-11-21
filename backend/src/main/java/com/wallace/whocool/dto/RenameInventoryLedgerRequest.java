package com.wallace.whocool.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** 重命名使用与单元格保存相同的版本凭证，避免并发编辑互相覆盖。 */
public record RenameInventoryLedgerRequest(@NotNull @Min(0) Long version,
        @NotBlank @Size(max=120) @Pattern(regexp="[^\\p{Cntrl}]*") String name) { }
