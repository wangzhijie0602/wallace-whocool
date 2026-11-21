package com.wallace.whocool.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.time.OffsetDateTime;
import org.apache.ibatis.annotations.AutomapConstructor;

/** 仅内部持久化使用，不直接返回密码密文。 */
public record ManyibaoAccount(long id, long ownerId, String username, @JsonIgnore String passwordCiphertext,
        String remark, OffsetDateTime createdAt, OffsetDateTime updatedAt, String provinceCode, String cityCode) {
    @AutomapConstructor
    public ManyibaoAccount {
    }

    public ManyibaoAccount(long id, long ownerId, String username, String passwordCiphertext, String remark,
                           OffsetDateTime createdAt, OffsetDateTime updatedAt) {
        this(id, ownerId, username, passwordCiphertext, remark, createdAt, updatedAt, null, null);
    }
    @Override
    public String toString() {
        return "ManyibaoAccount[id=" + id + "]";
    }
}
