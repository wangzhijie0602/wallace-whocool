package com.wallace.whocool.config;

import com.wallace.whocool.common.ValidationLimits;
import com.wallace.whocool.common.AccountPolicy;
import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.mapper.UserMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** 每次启动确认内置超级管理员存在；首次创建必须显式提供初始密码。 */
@Component
public class AdminBootstrap implements ApplicationRunner {
    private final UserMapper users;
    private final AccessMapper access;
    private final PasswordEncoder passwords;
    private final TransactionTemplate transactions;
    private final String username;
    private final String password;
    private final String displayName;

    public AdminBootstrap(UserMapper users, AccessMapper access, PasswordEncoder passwords,
            TransactionTemplate transactions,
            @Value("${app.bootstrap-admin.username}") String username,
            @Value("${app.bootstrap-admin.password}") String password,
            @Value("${app.bootstrap-admin.display-name}") String displayName) {
        this.users = users;
        this.access = access;
        this.passwords = passwords;
        this.transactions = transactions;
        this.username = username;
        this.password = password;
        this.displayName = displayName;
    }

    @Override
    public void run(ApplicationArguments arguments) {
        if (!AccountPolicy.SUPER_USERNAME.equals(username)) {
            throw new IllegalStateException("The built-in super administrator username must be admin");
        }
        if (users.findByUsername(username) != null) {
            transactions.executeWithoutResult(status -> {
                access.lockAdminRole();
                var existing = users.findByUsername(username);
                boolean isSuper = access.findUserRoles(existing.id()).stream().anyMatch(role -> role.code().equals("SUPER_ADMIN"));
                if (!isSuper || !existing.enabled()) throw new IllegalStateException("Built-in admin is unavailable or lacks SUPER_ADMIN");
            });
            return;
        }
        if (password.isEmpty()) throw new IllegalStateException("Set APP_BOOTSTRAP_ADMIN_PASSWORD to initialize the built-in admin");
        if (password.isBlank()
                || password.length() < ValidationLimits.PASSWORD_MIN_LENGTH
                || password.length() > ValidationLimits.PASSWORD_MAX_LENGTH
                || displayName.isBlank() || displayName.strip().length() < ValidationLimits.DISPLAY_NAME_MIN_LENGTH
                || displayName.strip().length() > ValidationLimits.DISPLAY_NAME_MAX_LENGTH) {
            throw new IllegalStateException("Invalid bootstrap admin: use a "
                    + ValidationLimits.ADMIN_USERNAME_MIN_LENGTH + "-" + ValidationLimits.ADMIN_USERNAME_MAX_LENGTH
                    + " character lowercase username, a "
                    + ValidationLimits.PASSWORD_MIN_LENGTH + "-" + ValidationLimits.PASSWORD_MAX_LENGTH
                    + " character password and a "
                    + ValidationLimits.DISPLAY_NAME_MIN_LENGTH + "-" + ValidationLimits.DISPLAY_NAME_MAX_LENGTH
                    + " character name");
        }
        transactions.executeWithoutResult(status -> {
            access.lockAdminRole();
            var existing = users.findByUsername(username);
            if (existing != null) {
                boolean isAdmin = access.findUserRoles(existing.id()).stream().anyMatch(role -> role.code().equals("SUPER_ADMIN"));
                if (!isAdmin || !existing.enabled()) {
                    throw new IllegalStateException("Bootstrap username belongs to an unavailable or non-admin account");
                }
                // 重启时不重设密码，也不将已有普通账号自动提升为管理员。
                return;
            }
            var account = users.create(username, null, displayName.strip(), passwords.encode(password));
            access.assignRole(account.id(), access.findRoleByCode("SUPER_ADMIN").id());
        });
    }
}
