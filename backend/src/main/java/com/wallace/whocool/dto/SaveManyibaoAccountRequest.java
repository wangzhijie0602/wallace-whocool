package com.wallace.whocool.dto;

import com.wallace.whocool.common.ValidationLimits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** 创建时须提供密码，更新时空密码表示保留现有凭据。城市为空表示只选择省份。 */
public record SaveManyibaoAccountRequest(
        @NotBlank @Size(max = ValidationLimits.MANYIBAO_USERNAME_MAX_LENGTH)
        @Pattern(regexp = "[^\\r\\n\\x00]+") String username,
        @Size(max = ValidationLimits.MANYIBAO_PASSWORD_MAX_LENGTH)
        @Pattern(regexp = "[^\\r\\n\\x00]*") String password,
        @Size(max = ValidationLimits.MANYIBAO_REMARK_MAX_LENGTH) @Pattern(regexp = "[^\\x00]*") String remark,
        @NotBlank @Pattern(regexp = "[0-9]{2}") String provinceCode,
        @Pattern(regexp = "(?:[0-9]{6})?") String cityCode) {
    public SaveManyibaoAccountRequest {
        username = username == null ? null : username.strip();
        remark = remark == null ? "" : remark.strip();
    }

    /** 请求诊断输出不包含外部账号密码。 */
    @Override
    public String toString() {
        return "SaveManyibaoAccountRequest[REDACTED]";
    }
}
