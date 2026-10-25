package com.wallace.whocool.dto;

import com.wallace.whocool.common.AccountIdentifier;
import com.wallace.whocool.common.ValidationLimits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record LoginRequest(@NotBlank @Size(max = ValidationLimits.USERNAME_MAX_LENGTH) String account,
                           @NotBlank @Size(max = ValidationLimits.PASSWORD_MAX_LENGTH) String password) {
    public LoginRequest { account = AccountIdentifier.normalize(account); }
}
