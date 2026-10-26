package com.wallace.whocool.security;

import java.io.Serial;
import java.io.Serializable;
import java.security.Principal;

/** 会话仅保存账号身份，不保存密码或密码哈希。 */
public record SessionPrincipal(long id, String username, long credentialVersion) implements Principal, Serializable {
    @Serial private static final long serialVersionUID = 1L;

    @Override public String getName() { return username; }
}
