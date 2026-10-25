package com.wallace.whocool.dto;

import java.util.Set;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record UpdateRolePermissionsRequest(
        @NotNull @Size(max = 100) Set<@NotNull @Positive Long> permissionIds) {
}
