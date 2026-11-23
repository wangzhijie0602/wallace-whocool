package com.wallace.whocool.dto;

import com.wallace.whocool.common.AccountIdentifier;
import com.wallace.whocool.common.ValidationLimits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 请求模型中包含密码，诊断输出使用脱敏表示。
 *
 * @param rememberMe 仅为 true 时签发 30 天会话，缺省或 null 时使用普通会话
 */
public record LoginRequest(@NotBlank @Size(max = ValidationLimits.USERNAME_MAX_LENGTH) String account,
                           @NotBlank @Size(max = ValidationLimits.PASSWORD_MAX_LENGTH) String password,
                           Boolean rememberMe) {
    public LoginRequest {
        account = AccountIdentifier.normalize(account);
    }

    @Override
    public String toString() {
        return "LoginRequest[REDACTED]";
    }
}
