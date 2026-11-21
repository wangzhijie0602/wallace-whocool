package com.wallace.whocool.config;

import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.mapper.UserMapper;
import java.security.SecureRandom;
import java.util.Base64;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class AdminBootstrap implements ApplicationRunner {
    private static final String INITIAL_USERNAME = "admin";
    private static final int INITIAL_PASSWORD_BYTES = 24;
    private final UserMapper users;
    private final AccessMapper access;
    private final PasswordEncoder passwords;
    private final TransactionTemplate transactions;

    public AdminBootstrap(UserMapper users, AccessMapper access, PasswordEncoder passwords,
            TransactionTemplate transactions) {
        this.users = users;
        this.access = access;
        this.passwords = passwords;
        this.transactions = transactions;
    }

    @Override
    public void run(ApplicationArguments arguments) {
        String initialPassword = transactions.execute(status -> initialize());
        if (initialPassword != null) {
            System.out.printf("Initial super administrator credentials (shown once)%nUsername: %s%nPassword: %s%n",
                    INITIAL_USERNAME, initialPassword);
        }
    }

    /**
     * 在管理写锁内创建唯一的初始账号。
     *
     * @return 首次创建时需交付的初始密码。现有超级管理员可用时返回 null
     */
    private String initialize() {
        access.lockAccessChanges();
        Long existingId = access.findSuperAdminId();
        if (existingId != null) {
            var existing = users.findById(existingId);
            if (existing == null || !existing.enabled()) {
                throw new IllegalStateException("The super administrator is unavailable");
            }
            return null;
        }
        if (users.findByUsername(INITIAL_USERNAME) != null) {
            throw new IllegalStateException("The initial super administrator username is already in use");
        }
        byte[] randomBytes = new byte[INITIAL_PASSWORD_BYTES];
        new SecureRandom().nextBytes(randomBytes);
        String password = Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
        var account = users.create(INITIAL_USERNAME, passwords.encode(password), null);
        access.assignRole(account.id(), access.findRoleByCode("SUPER_ADMIN").id());
        return password;
    }
}
