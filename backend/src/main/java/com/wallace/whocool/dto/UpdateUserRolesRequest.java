package com.wallace.whocool.dto;

import java.util.Set;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record UpdateUserRolesRequest(
        @NotEmpty @Size(max = 20) Set<@NotNull @Positive Long> roleIds) {
}
