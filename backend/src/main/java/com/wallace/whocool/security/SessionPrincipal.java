package com.wallace.whocool.security;

import java.io.Serial;
import java.io.Serializable;
import java.security.Principal;

/** The session stores account identity, never a password or password hash. */
public record SessionPrincipal(long id, String username) implements Principal, Serializable {
    @Serial private static final long serialVersionUID = 1L;

    @Override public String getName() { return username; }
}
