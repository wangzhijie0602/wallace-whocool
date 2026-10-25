package com.wallace.whocool.dto;

import com.wallace.whocool.common.AccountIdentifier;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record LoginRequest(@NotBlank @Size(max = 254) String account,
                           @NotBlank @Size(max = 128) String password) {
    public LoginRequest { account = AccountIdentifier.normalize(account); }
}
