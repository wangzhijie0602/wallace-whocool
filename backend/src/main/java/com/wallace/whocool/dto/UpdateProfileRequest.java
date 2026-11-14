package com.wallace.whocool.dto;

import com.wallace.whocool.common.AccountIdentifier;
import com.wallace.whocool.common.ValidationLimits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record UpdateProfileRequest(
        @NotBlank @Pattern(regexp = ValidationLimits.USERNAME_PATTERN)
        @Size(max = ValidationLimits.USERNAME_MAX_LENGTH) String username,
        @NotBlank @Size(max = ValidationLimits.PASSWORD_MAX_LENGTH) String currentPassword) {
    public UpdateProfileRequest {
        username = AccountIdentifier.normalize(username);
    }
}
