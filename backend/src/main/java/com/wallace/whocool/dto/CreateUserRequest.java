package com.wallace.whocool.dto;

import java.util.Set;
import com.wallace.whocool.common.AccountIdentifier;
import com.wallace.whocool.common.ValidationLimits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record CreateUserRequest(
        @NotBlank @Pattern(regexp = ValidationLimits.USERNAME_PATTERN)
        @Size(max = ValidationLimits.USERNAME_MAX_LENGTH) String username,
        @NotBlank @Size(min = ValidationLimits.PASSWORD_MIN_LENGTH, max = ValidationLimits.PASSWORD_MAX_LENGTH) String password,
        @NotNull @Size(max = ValidationLimits.USER_ROLES_MAX_COUNT) Set<@NotNull @Positive Long> roleIds) {
    public CreateUserRequest {
        username = AccountIdentifier.normalize(username);
    }
}
