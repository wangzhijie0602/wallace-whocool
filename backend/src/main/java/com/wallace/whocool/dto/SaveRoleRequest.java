package com.wallace.whocool.dto;

import java.util.Set;
import com.wallace.whocool.common.ValidationLimits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/** 创建或更新角色。更新时省略可分配清单表示保留原值，空集合表示清空。 */
public record SaveRoleRequest(
        @NotBlank @Size(max = 80) String name,
        @NotNull @Size(max = ValidationLimits.ROLE_PERMISSIONS_MAX_COUNT) Set<@NotNull @Positive Long> permissionIds,
        @Size(max = ValidationLimits.ROLE_PERMISSIONS_MAX_COUNT) Set<@NotNull @Positive Long> assignableRoleIds) {
    public SaveRoleRequest {
        name = name == null ? null : name.strip();
    }
}
