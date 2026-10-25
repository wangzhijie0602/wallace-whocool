package com.wallace.whocool.entity;

import java.time.OffsetDateTime;

/** Internal persistence model. Never return passwordHash from a controller. */
public record UserAccount(long id, String username, String email, String displayName, String passwordHash,
                          boolean enabled, OffsetDateTime createdAt) {
}
