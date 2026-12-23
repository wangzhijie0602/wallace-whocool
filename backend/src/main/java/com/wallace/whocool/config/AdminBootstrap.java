package com.wallace.whocool.config;

import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.mapper.UserMapper;
import java.security.SecureRandom;
import java.util.Base64;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

// HTTP 联调使用临时普通用户，不能创建或重置已有管理员。
@Component
@Profile("!mysql-dev-check")
public class AdminBootstrap implements ApplicationRunner {
    private static final String INITIAL_USERNAME = "admin";
    private static final String RESET_PASSWORD_OPTION = "reset-super-admin-password";
    private static final int INITIAL_PASSWORD_BYTES = 24;
    private final SecureRandom random = new SecureRandom();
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
        boolean resetPassword = arguments.containsOption(RESET_PASSWORD_OPTION);
        if (resetPassword && !arguments.getOptionValues(RESET_PASSWORD_OPTION).isEmpty()) {
            throw new IllegalArgumentException("参数 --" + RESET_PASSWORD_OPTION + " 无需指定值");
        }
        Credentials credentials = transactions.execute(status -> initialize(resetPassword));
        if (credentials != null) {
            // 仅在事务提交后交付凭据，且只写启动控制台，避免进入应用日志文件。
            System.out.printf("Super administrator credentials (shown once)%nUsername: %s%nPassword: %s%n",
                    credentials.username(), credentials.password());
        }
    }

    /**
     * 在管理写锁内补建账号，或恢复已有账号并撤销旧会话。
     *
     * @param resetPassword 是否由本次启动显式请求重置现有密码
     * @return 新发放的凭据。沿用现有凭据时返回 null
     */
    private Credentials initialize(boolean resetPassword) {
        access.lockAccessChanges();
        Long existingId = access.findSuperAdminId();
        if (existingId == null) {
            String username = findAvailableUsername();
            String password = generatePassword();
            var account = users.create(username, passwords.encode(password), null);
            access.assignRole(account.id(), access.findRoleByCode("SUPER_ADMIN").id());
            return new Credentials(username, password);
        }

        var existing = users.findById(existingId);
        if (existing == null) {
            throw new IllegalStateException("超级管理员角色关联的账号不存在");
        }
        if (existing.enabled() && !resetPassword) {
            return null;
        }

        // 正常写入受数据库触发器保护。若从异常数据恢复停用账号，同时轮换密码。
        if (!existing.enabled()) {
            users.setEnabled(existing.id(), true);
        }
        String password = generatePassword();
        users.updatePassword(existing.id(), passwords.encode(password));
        users.deleteSessions(existing.username());
        return new Credentials(existing.username(), password);
    }

    private String findAvailableUsername() {
        String username = INITIAL_USERNAME;
        // 保留占用候选名的账号及其权限，按顺序选择第一个空闲用户名。
        for (long suffix = 1; users.findByUsername(username) != null; suffix++) {
            username = INITIAL_USERNAME + "-" + suffix;
        }
        return username;
    }

    private String generatePassword() {
        byte[] randomBytes = new byte[INITIAL_PASSWORD_BYTES];
        random.nextBytes(randomBytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
    }

    private record Credentials(String username, String password) {
    }
}
