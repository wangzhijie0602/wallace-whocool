package com.wallace.whocool.entity;

import java.time.OffsetDateTime;

/** 仅内部持久化使用，不直接返回密码密文。 */
public record ManyibaoAccount(long id, long ownerId, String username, String passwordCiphertext,
                             String remark, OffsetDateTime createdAt, OffsetDateTime updatedAt) {
    @Override public String toString() { return "ManyibaoAccount[id=" + id + "]"; }
}
