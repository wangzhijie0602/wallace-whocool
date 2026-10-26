package com.wallace.whocool.entity;

import java.time.OffsetDateTime;

/** 仅供内部持久化使用；控制器不得向客户端返回 passwordHash。 */
public record UserAccount(long id, String username, String email, String displayName, String passwordHash,
                          boolean enabled, OffsetDateTime createdAt, long credentialVersion) {
}
