package com.wallace.whocool.dto;

import com.wallace.whocool.common.AccountIdentifier;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RegisterRequest(
        @NotBlank @Email @Size(max = 254) String email,
        @NotBlank @Size(min = 12, max = 128) String password,
        @NotBlank @Size(min = 2, max = 40) String displayName) {
    public RegisterRequest {
        email = AccountIdentifier.normalize(email);
        displayName = displayName == null ? null : displayName.strip();
    }
}
