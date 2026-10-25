package com.wallace.whocool.config;

import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.mapper.UserMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Creates a named administrator only when an initial password is explicitly configured. */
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
        if (password.isEmpty()) return;
        if (!username.matches("[a-z][a-z0-9._-]{2,39}") || password.isBlank()
                || password.length() < 12 || password.length() > 128
                || displayName.isBlank() || displayName.strip().length() < 2 || displayName.strip().length() > 40) {
            throw new IllegalStateException("Invalid bootstrap admin: use a 3-40 character lowercase username, a 12-128 character password and a 2-40 character name");
        }
        transactions.executeWithoutResult(status -> {
            access.lockAdminRole();
            var existing = users.findByUsername(username);
            if (existing != null) {
                boolean isAdmin = access.findUserRoles(existing.id()).stream().anyMatch(role -> role.code().equals("ADMIN"));
                if (!isAdmin || !existing.enabled()) {
                    throw new IllegalStateException("Bootstrap username belongs to an unavailable or non-admin account");
                }
                // A restart never resets passwords or promotes a pre-existing public account.
                return;
            }
            var account = users.create(username, null, displayName.strip(), passwords.encode(password));
            access.assignRole(account.id(), access.findRoleByCode("ADMIN").id());
        });
    }
}
