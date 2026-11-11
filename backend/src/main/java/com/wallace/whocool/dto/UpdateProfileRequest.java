package com.wallace.whocool.dto;

import com.wallace.whocool.common.AccountIdentifier;
import com.wallace.whocool.common.ValidationLimits;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record UpdateProfileRequest(
        @Email @Size(max = ValidationLimits.EMAIL_MAX_LENGTH) String email,
        @NotBlank @Size(min = ValidationLimits.DISPLAY_NAME_MIN_LENGTH, max = ValidationLimits.DISPLAY_NAME_MAX_LENGTH) String displayName,
        @NotBlank @Size(max = ValidationLimits.PASSWORD_MAX_LENGTH) String currentPassword,
        @Pattern(regexp = ValidationLimits.ADMIN_USERNAME_PATTERN) String username) {
    public UpdateProfileRequest {
        email = AccountIdentifier.normalize(email);
        if ("".equals(email)) email = null;
        username = AccountIdentifier.normalize(username);
        displayName = displayName == null ? null : displayName.strip();
    }
}
