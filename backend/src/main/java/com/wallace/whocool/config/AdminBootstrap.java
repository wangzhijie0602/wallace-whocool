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
        byte[] randomBytes = new byte[24];
        new SecureRandom().nextBytes(randomBytes);
        String password = Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
        var account = users.create(INITIAL_USERNAME, null, "超级管理员", passwords.encode(password));
        access.assignRole(account.id(), access.findRoleByCode("SUPER_ADMIN").id());
        return password;
    }
}
