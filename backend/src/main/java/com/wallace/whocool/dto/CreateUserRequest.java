package com.wallace.whocool.dto;

import java.util.Set;
import com.wallace.whocool.common.AccountIdentifier;
import com.wallace.whocool.common.ValidationLimits;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record CreateUserRequest(
        @NotBlank @Email @Size(max = ValidationLimits.EMAIL_MAX_LENGTH) String email,
        @NotBlank @Size(min = ValidationLimits.DISPLAY_NAME_MIN_LENGTH, max = ValidationLimits.DISPLAY_NAME_MAX_LENGTH) String displayName,
        @NotBlank @Size(min = ValidationLimits.PASSWORD_MIN_LENGTH, max = ValidationLimits.PASSWORD_MAX_LENGTH) String password,
        @NotEmpty @Size(max = ValidationLimits.USER_ROLES_MAX_COUNT) Set<@NotNull @Positive Long> roleIds) {
    public CreateUserRequest {
        email = AccountIdentifier.normalize(email);
        displayName = displayName == null ? null : displayName.strip();
    }
}
