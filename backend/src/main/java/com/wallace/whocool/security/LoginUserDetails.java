package com.wallace.whocool.security;

import java.io.Serial;
import java.util.List;
import com.wallace.whocool.entity.UserAccount;
import org.springframework.security.core.userdetails.User;

/** Used only during password verification; replaced before session persistence. */
public class LoginUserDetails extends User {
    @Serial private static final long serialVersionUID = 1L;
    private final long userId;

    public LoginUserDetails(UserAccount account) {
        super(account.username(), account.passwordHash(), account.enabled(), true, true, true, List.of());
        this.userId = account.id();
    }

    public long userId() { return userId; }
}
