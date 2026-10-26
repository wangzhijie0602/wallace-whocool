package com.wallace.whocool.dto;

import com.wallace.whocool.common.ValidationLimits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ChangePasswordRequest(
        @NotBlank @Size(max = ValidationLimits.PASSWORD_MAX_LENGTH) String currentPassword,
        @NotBlank @Size(min = ValidationLimits.PASSWORD_MIN_LENGTH, max = ValidationLimits.PASSWORD_MAX_LENGTH) String newPassword) { }
