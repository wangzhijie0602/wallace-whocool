package com.wallace.whocool.dto;

import com.wallace.whocool.common.AccountIdentifier;
import com.wallace.whocool.common.ValidationLimits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** 请求模型中包含密码，诊断输出使用脱敏表示。 */
public record UpdateProfileRequest(
        @NotBlank @Pattern(regexp = ValidationLimits.USERNAME_PATTERN)
        @Size(max = ValidationLimits.USERNAME_MAX_LENGTH) String username,
        @NotBlank @Size(max = ValidationLimits.PASSWORD_MAX_LENGTH) String currentPassword) {
    public UpdateProfileRequest {
        username = AccountIdentifier.normalize(username);
    }

    @Override
    public String toString() {
        return "UpdateProfileRequest[REDACTED]";
    }
}
