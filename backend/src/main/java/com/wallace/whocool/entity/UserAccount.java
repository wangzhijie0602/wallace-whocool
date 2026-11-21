package com.wallace.whocool.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.time.OffsetDateTime;

/** 持久化账号记录。控制器以 UserView 作为对外响应。 */
public record UserAccount(long id, String username, @JsonIgnore String passwordHash,
                          boolean enabled, OffsetDateTime createdAt, long credentialVersion, Long createdByUserId) {
    /** 诊断输出仅保留账号 ID 和状态，避免记录密码哈希。 */
    @Override
    public String toString() {
        return "UserAccount[id=" + id + ", enabled=" + enabled + "]";
    }
}
