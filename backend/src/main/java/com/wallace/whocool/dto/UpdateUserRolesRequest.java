package com.wallace.whocool.dto;

import java.util.Set;
import com.wallace.whocool.common.ValidationLimits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record UpdateUserRolesRequest(
        @NotNull @Size(max = ValidationLimits.USER_ROLES_MAX_COUNT) Set<@NotNull @Positive Long> roleIds) {
}
