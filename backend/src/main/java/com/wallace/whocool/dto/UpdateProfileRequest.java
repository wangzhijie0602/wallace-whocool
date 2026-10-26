package com.wallace.whocool.dto;

import com.wallace.whocool.common.AccountIdentifier;
import com.wallace.whocool.common.ValidationLimits;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record UpdateProfileRequest(
        @NotBlank @Email @Size(max = ValidationLimits.EMAIL_MAX_LENGTH) String email,
        @NotBlank @Size(min = ValidationLimits.DISPLAY_NAME_MIN_LENGTH, max = ValidationLimits.DISPLAY_NAME_MAX_LENGTH) String displayName,
        @NotBlank @Size(max = ValidationLimits.PASSWORD_MAX_LENGTH) String currentPassword) {
    public UpdateProfileRequest {
        email = AccountIdentifier.normalize(email);
        displayName = displayName == null ? null : displayName.strip();
    }
}
