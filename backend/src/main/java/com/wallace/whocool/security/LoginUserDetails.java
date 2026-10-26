package com.wallace.whocool.security;

import java.io.Serial;
import java.util.List;
import com.wallace.whocool.entity.UserAccount;
import org.springframework.security.core.userdetails.User;

/** 仅用于密码验证；保存登录会话前会替换为不含密码信息的身份对象。 */
public class LoginUserDetails extends User {
    @Serial private static final long serialVersionUID = 1L;
    private final long userId;
    private final long credentialVersion;

    public LoginUserDetails(UserAccount account) {
        super(account.username(), account.passwordHash(), account.enabled(), true, true, true, List.of());
        this.userId = account.id();
        this.credentialVersion = account.credentialVersion();
    }

    public long userId() { return userId; }
    public long credentialVersion() { return credentialVersion; }
}
