package com.wallace.whocool;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 使用独立随机 schema 验证已有 V2 数据升级；不连接应用的 public schema。 */
@EnabledIfEnvironmentVariable(named = "TEST_DATABASE_URL", matches = "jdbc:postgresql:.*")
class UserModuleMigrationTests {
    @Test
    void upgradePreservesExistingPasswordsAccountsAndSessionsAndProtectsAdmin() throws Exception {
        try (var database = new IsolatedDatabase()) {
            database.migrate("2");
            try (Connection connection = database.connection()) {
                var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
                String hash = "{pbkdf2}" + Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8().encode("Legacy-password-42!");
                jdbc.update("INSERT INTO app_users (id, username, display_name, password_hash) VALUES (501, 'admin', '旧管理员', ?)", hash);
                jdbc.update("INSERT INTO app_users (id, username, email, display_name, password_hash) VALUES (502, 'legacy@example.com', 'legacy@example.com', '原有用户', ?)", hash);
                jdbc.update("INSERT INTO app_user_roles SELECT 501, id FROM app_roles WHERE code = 'ADMIN'");
                jdbc.update("INSERT INTO app_user_roles SELECT 502, id FROM app_roles WHERE code = 'USER'");
                jdbc.update("""
                    INSERT INTO spring_session (primary_id, session_id, creation_time, last_access_time, max_inactive_interval, expiry_time, principal_name)
                    VALUES (?, ?, 0, 0, 28800, 9999999999999, 'admin')
                    """, UUID.randomUUID().toString(), UUID.randomUUID().toString());
                database.migrate("3");

                assertThat(jdbc.queryForObject("SELECT count(*) FROM app_users", Long.class)).isEqualTo(2L);
                assertThat(jdbc.queryForObject("SELECT password_hash FROM app_users WHERE id = 501", String.class)).isEqualTo(hash);
                assertThat(jdbc.queryForObject("SELECT password_hash FROM app_users WHERE id = 502", String.class)).isEqualTo(hash);
                assertThat(jdbc.queryForObject("SELECT username FROM app_users WHERE id = 501", String.class)).isEqualTo("admin");
                assertThat(jdbc.queryForObject("SELECT email FROM app_users WHERE id = 502", String.class)).isEqualTo("legacy@example.com");
                assertThat(jdbc.queryForObject("SELECT credential_version FROM app_users WHERE id = 501", Long.class)).isZero();
                assertThat(jdbc.queryForObject("SELECT r.code FROM app_user_roles ur JOIN app_roles r ON r.id = ur.role_id WHERE ur.user_id = 501", String.class)).isEqualTo("SUPER_ADMIN");
                assertThat(jdbc.queryForObject("SELECT r.code FROM app_user_roles ur JOIN app_roles r ON r.id = ur.role_id WHERE ur.user_id = 502", String.class)).isEqualTo("USER");
                assertThat(jdbc.queryForObject("SELECT count(*) FROM spring_session WHERE principal_name = 'admin'", Long.class)).isEqualTo(1L);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM flyway_schema_history WHERE version IN ('1','2','3') AND success", Long.class)).isEqualTo(3L);
                assertThatThrownBy(() -> jdbc.update("UPDATE app_users SET enabled = FALSE WHERE id = 501"))
                        .isInstanceOf(org.springframework.dao.DataAccessException.class);
                assertThat(jdbc.queryForObject("SELECT enabled FROM app_users WHERE id = 501", Boolean.class)).isTrue();
            }
        }
    }

    @Test
    void migrationRejectsAnExistingNonAdminAccountWithoutPartialUpgrade() throws Exception {
        try (var database = new IsolatedDatabase()) {
            database.migrate("2");
            try (Connection connection = database.connection()) {
                var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
                jdbc.update("INSERT INTO app_users (id, username, display_name, password_hash) VALUES (601, 'admin', '同名普通用户', 'original-hash')");
                jdbc.update("INSERT INTO app_user_roles SELECT 601, id FROM app_roles WHERE code = 'USER'");

                assertThatThrownBy(() -> database.migrate("3")).isInstanceOf(FlywayException.class);
                assertThat(jdbc.queryForObject("SELECT password_hash FROM app_users WHERE id = 601", String.class)).isEqualTo("original-hash");
                assertThat(jdbc.queryForObject("SELECT r.code FROM app_user_roles ur JOIN app_roles r ON r.id = ur.role_id WHERE ur.user_id = 601", String.class)).isEqualTo("USER");
                assertThat(jdbc.queryForObject("SELECT count(*) FROM app_roles WHERE code = 'SUPER_ADMIN'", Long.class)).isZero();
                assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.columns WHERE table_schema = ? AND table_name = 'app_users' AND column_name = 'credential_version'", Long.class, database.schema)).isZero();
                assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.tables WHERE table_schema = ? AND table_name = 'app_user_permissions'", Long.class, database.schema)).isZero();
            }
        }
    }

    @Test
    void upgradeFromV3AddsPrivateAccountsWithoutChangingExistingUsers() throws Exception {
        try (var database = new IsolatedDatabase()) {
            database.migrate("3");
            try (Connection connection = database.connection()) {
                var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
                jdbc.update("INSERT INTO app_users (id, username, display_name, password_hash) VALUES (701, 'existing@example.com', '已有账号', 'unchanged-hash')");
                database.migrate("4");
                assertThat(jdbc.queryForObject("SELECT password_hash FROM app_users WHERE id = 701", String.class)).isEqualTo("unchanged-hash");
                assertThat(jdbc.queryForObject("SELECT count(*) FROM manyibao_accounts", Long.class)).isZero();
                jdbc.update("INSERT INTO manyibao_accounts (owner_id, username, password_ciphertext) VALUES (701, 'store', 'encrypted')");
                assertThatThrownBy(() -> jdbc.update("INSERT INTO manyibao_accounts (owner_id, username, password_ciphertext) VALUES (701, 'store', 'other')"))
                        .isInstanceOf(org.springframework.dao.DuplicateKeyException.class);
                jdbc.update("DELETE FROM app_users WHERE id = 701");
                assertThat(jdbc.queryForObject("SELECT count(*) FROM manyibao_accounts", Long.class)).isZero();
            }
        }
    }

    @Test
    void upgradeFromV4AddsInventoryScopesWithoutChangingAccountPasswords() throws Exception {
        try(var database=new IsolatedDatabase()) {
            database.migrate("4");
            try(Connection connection=database.connection()) {
                var jdbc=new JdbcTemplate(new SingleConnectionDataSource(connection,true));
                jdbc.update("INSERT INTO app_users(id,username,display_name,password_hash) VALUES (901,'inventory-a@example.com','A','hash'),(902,'inventory-b@example.com','B','hash')");
                jdbc.update("INSERT INTO manyibao_accounts(id,owner_id,username,password_ciphertext) VALUES (801,901,'store-a','unchanged-encrypted'),(802,902,'store-b','other-encrypted')");
                database.migrate("5");
                assertThat(jdbc.queryForObject("SELECT password_ciphertext FROM manyibao_accounts WHERE id=801",String.class)).isEqualTo("unchanged-encrypted");
                jdbc.update("INSERT INTO inventory_documents(id,owner_id,account_id,remote_id,store_id,store_name,busi_date) VALUES (1001,901,801,'900','101','门店A','2026-09-30')");
                assertThatThrownBy(() -> jdbc.update("INSERT INTO inventory_documents(owner_id,account_id,remote_id,store_id,store_name,busi_date) VALUES (902,801,'901','101','错误','2026-09-30')"))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
                assertThatThrownBy(() -> jdbc.update("INSERT INTO inventory_ledgers(id,owner_id,account_id,document_id,source_json) VALUES ('wrong-scope',902,802,1001,'{}')"))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
                assertThatThrownBy(() -> jdbc.update("UPDATE manyibao_accounts SET username='another-store' WHERE id=801"))
                    .isInstanceOf(org.springframework.dao.DataAccessException.class);
                jdbc.update("DELETE FROM manyibao_accounts WHERE id=801");
                assertThat(jdbc.queryForObject("SELECT count(*) FROM inventory_documents",Long.class)).isZero();
                assertThat(jdbc.queryForObject("SELECT count(*) FROM manyibao_accounts WHERE id=802",Long.class)).isEqualTo(1);
            }
        }
    }

    @Test
    void upgradeFromV5PreservesLedgerSourcesInputsAndVersions() throws Exception {
        try(var database=new IsolatedDatabase()) {
            database.migrate("5");
            try(Connection connection=database.connection()) {
                var jdbc=new JdbcTemplate(new SingleConnectionDataSource(connection,true));
                jdbc.update("INSERT INTO app_users(id,username,display_name,password_hash) VALUES (901,'name-upgrade@example.com','A','unchanged-hash')");
                jdbc.update("INSERT INTO manyibao_accounts(id,owner_id,username,password_ciphertext) VALUES (801,901,'store-a','unchanged-encrypted')");
                jdbc.update("INSERT INTO inventory_documents(id,owner_id,account_id,remote_id,store_id,store_name,busi_date) VALUES (1001,901,801,'900','101','门店A','2026-09-30')");
                jdbc.update("INSERT INTO inventory_ledgers(id,owner_id,account_id,document_id,source_json,inputs_json,version) VALUES ('existing',901,801,1001,'{\"info\":{\"storeName\":\"门店A\"}}','{\"0\":{\"C\":12.5}}',7)");
                var before=jdbc.queryForMap("SELECT source_json::text,inputs_json::text,version,updated_at FROM inventory_ledgers WHERE id='existing'");
                database.migrate("6");
                assertThat(jdbc.queryForMap("SELECT source_json::text,inputs_json::text,version,updated_at FROM inventory_ledgers WHERE id='existing'")).isEqualTo(before);
                assertThat(jdbc.queryForObject("SELECT name IS NULL FROM inventory_ledgers WHERE id='existing'",Boolean.class)).isTrue();
                jdbc.update("UPDATE inventory_ledgers SET name='自定义台账' WHERE id='existing'");
                assertThatThrownBy(() -> jdbc.update("UPDATE inventory_ledgers SET name=' ' WHERE id='existing'"))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
                assertThat(jdbc.queryForObject("SELECT password_ciphertext FROM manyibao_accounts WHERE id=801",String.class)).isEqualTo("unchanged-encrypted");
            }
        }
    }

    @Test
    void v48UpgradePreservesBusinessGrantsAndRequiresExplicitRoleDelegation() throws Exception {
        try (var database = new IsolatedDatabase()) {
            database.migrate("48");
            try (Connection connection = database.connection()) {
                var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
                jdbc.update("""
                    INSERT INTO app_users(id, username, display_name, password_hash) VALUES
                    (901, 'legacy-manager@example.com', '旧管理员', 'hash'),
                    (902, 'legacy-user@example.com', '旧用户', 'hash'),
                    (903, 'legacy-peer@example.com', '旧用户二', 'hash')
                    """);
                jdbc.update("INSERT INTO app_user_roles SELECT 901, id FROM app_roles WHERE code = 'ADMIN'");
                jdbc.update("""
                    INSERT INTO app_user_permissions (user_id, permission_id)
                    SELECT u.id, p.id FROM app_users u CROSS JOIN app_permissions p
                    WHERE u.id IN (902, 903) AND p.code IN ('catalog:manage', 'users:write', 'roles:write')
                    """);
                var oldRolePermissions = jdbc.queryForList("""
                    SELECT p.code FROM app_role_permissions rp JOIN app_roles r ON r.id = rp.role_id
                    JOIN app_permissions p ON p.id = rp.permission_id
                    WHERE r.code = 'ADMIN' AND p.code NOT IN ('users:write', 'roles:read', 'roles:create', 'roles:write', 'roles:delete')
                    """, String.class);

                database.migrate("49");
                assertThat(jdbc.queryForList("""
                    SELECT p.code FROM app_role_permissions rp JOIN app_roles r ON r.id = rp.role_id
                    JOIN app_permissions p ON p.id = rp.permission_id WHERE r.code = 'ADMIN'
                    """, String.class)).containsAll(oldRolePermissions)
                        .contains("users:create", "users:status", "users:password", "users:delete", "roles:assign")
                        .doesNotContain("roles:read", "roles:write", "users:write");
                assertThat(jdbc.queryForList("""
                    SELECT p.code FROM app_user_roles ur JOIN app_role_permissions rp ON rp.role_id = ur.role_id
                    JOIN app_permissions p ON p.id = rp.permission_id WHERE ur.user_id = 902
                    """, String.class)).containsExactlyInAnyOrder(
                            "catalog:manage", "users:create", "users:status", "users:password", "users:delete", "roles:assign");
                assertThat(jdbc.queryForObject("SELECT count(DISTINCT role_id) FROM app_user_roles WHERE user_id IN (902, 903)",
                        Long.class)).isEqualTo(1L);
                assertThat(jdbc.queryForList("SELECT user_id FROM app_protected_accounts", Long.class))
                        .containsExactlyInAnyOrder(901L, 902L, 903L);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM app_role_delegations", Long.class)).isZero();
            }
        }
    }

    @Test
    void v49UpgradeConsolidatesManagementAndKeepsDelegationWithoutPromotingReaders() throws Exception {
        try (var database = new IsolatedDatabase()) {
            database.migrate("49");
            try (Connection connection = database.connection()) {
                var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
                jdbc.update("""
                    INSERT INTO app_roles(code, name) VALUES ('READ_ONLY', '仅查看'), ('RESET_ONLY', '旧密码维护')
                    """);
                jdbc.update("""
                    INSERT INTO app_role_permissions(role_id, permission_id)
                    SELECT r.id, p.id FROM app_roles r CROSS JOIN app_permissions p
                    WHERE (r.code = 'READ_ONLY' AND p.code = 'users:read')
                       OR (r.code = 'RESET_ONLY' AND p.code = 'users:password')
                    """);
                jdbc.update("""
                    INSERT INTO app_role_delegations(administrator_role_id, assignable_role_id)
                    SELECT a.id, u.id FROM app_roles a CROSS JOIN app_roles u WHERE a.code = 'ADMIN' AND u.code = 'USER'
                    """);

                database.migrate("50");

                assertThat(jdbc.queryForList("""
                    SELECT r.code FROM app_protected_roles pr JOIN app_roles r ON r.id = pr.id
                    """, String.class)).containsExactlyInAnyOrder("SUPER_ADMIN", "ADMIN", "RESET_ONLY");
                assertThat(jdbc.queryForList("""
                    SELECT p.code FROM app_role_permissions rp JOIN app_roles r ON r.id = rp.role_id
                    JOIN app_permissions p ON p.id = rp.permission_id WHERE r.code = 'RESET_ONLY'
                    """, String.class)).containsExactly("users:manage");
                assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM app_role_delegations d
                    JOIN app_roles a ON a.id = d.administrator_role_id
                    JOIN app_roles u ON u.id = d.assignable_role_id WHERE a.code = 'ADMIN' AND u.code = 'USER'
                    """, Long.class)).isEqualTo(1L);
            }
        }
    }

    @Test
    void v50UpgradeBackfillsOnlyAccountsWithMatchingCreationAudit() throws Exception {
        try (var database = new IsolatedDatabase()) {
            database.migrate("50");
            try (Connection connection = database.connection()) {
                var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
                jdbc.update("""
                    INSERT INTO app_users(id, username, display_name, password_hash, created_at) VALUES
                    (901, 'creator@example.com', '创建人', 'hash', '2026-01-01T00:00:00Z'),
                    (902, 'audited@example.com', '有审计', 'hash', '2026-01-02T00:00:00Z'),
                    (903, 'legacy@example.com', '历史账号', 'hash', '2026-01-03T00:00:00Z'),
                    (904, 'orphan@example.com', '创建人已删除', 'hash', '2026-01-04T00:00:00Z')
                    """);
                jdbc.update("""
                    INSERT INTO app_access_audit(actor_id, action, target_id, before_value, after_value, occurred_at) VALUES
                    (901, 'USER_CREATED', 902, 'null', '{}', '2026-01-02T00:00:00Z'),
                    (901, 'USER_CREATED', 903, 'null', '{}', '2026-01-02T00:00:00Z'),
                    (999, 'USER_CREATED', 904, 'null', '{}', '2026-01-04T00:00:00Z')
                    """);

                database.migrate("51");

                assertThat(jdbc.queryForObject("SELECT created_by_user_id FROM app_users WHERE id = 902", Long.class))
                        .isEqualTo(901L);
                assertThat(jdbc.queryForList("SELECT id FROM app_users WHERE created_by_user_id IS NULL", Long.class))
                        .containsExactlyInAnyOrder(901L, 903L, 904L);
                database.migrate("52");
                assertThat(jdbc.queryForObject("SELECT to_regclass('app_access_audit') IS NULL", Boolean.class)).isTrue();
                assertThat(jdbc.queryForObject("SELECT created_by_user_id FROM app_users WHERE id = 902", Long.class))
                        .isEqualTo(901L);
                jdbc.update("UPDATE app_users SET email = 'contact@example.com' WHERE id = 902");
                database.migrate("53");
                assertThat(jdbc.queryForObject("""
                        SELECT count(*) FROM information_schema.columns
                        WHERE table_schema = current_schema() AND table_name = 'app_users'
                            AND column_name IN ('email', 'display_name')
                        """, Long.class)).isZero();
                assertThat(jdbc.queryForMap("SELECT username, password_hash, created_by_user_id FROM app_users WHERE id = 902"))
                        .containsEntry("username", "audited@example.com").containsEntry("password_hash", "hash")
                        .containsEntry("created_by_user_id", 901L);
                jdbc.update("DELETE FROM app_users WHERE id = 901");
                assertThat(jdbc.queryForObject("SELECT created_by_user_id FROM app_users WHERE id = 902", Long.class))
                        .isNull();
            }
        }
    }

    @Test
    void upgradeLocalizesTriggerErrorsAndKeepsAccountProtections() throws Exception {
        try (var database = new IsolatedDatabase()) {
            database.migrate("61");
            try (Connection connection = database.connection()) {
                var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
                jdbc.update("INSERT INTO app_users (id, username, password_hash) VALUES (901, 'owner', 'hash')");
                jdbc.update("INSERT INTO app_user_roles SELECT 901, id FROM app_roles WHERE code = 'SUPER_ADMIN'");
                jdbc.update("INSERT INTO manyibao_accounts (id, owner_id, username, password_ciphertext) "
                        + "VALUES (801, 901, 'store', 'encrypted')");
                jdbc.update("INSERT INTO inventory_documents (id, owner_id, account_id, remote_id, store_id, store_name, busi_date) "
                        + "VALUES (1001, 901, 801, '900', '101', '门店', '2026-09-30')");

                database.migrate("62");

                assertThatThrownBy(() -> jdbc.update("DELETE FROM app_users WHERE id = 901"))
                        .rootCause().hasMessageContaining("不能删除超级管理员");
                assertThatThrownBy(() -> jdbc.update("UPDATE app_users SET enabled = FALSE WHERE id = 901"))
                        .rootCause().hasMessageContaining("不能停用超级管理员");
                assertThatThrownBy(() -> jdbc.update("UPDATE manyibao_accounts SET username = 'new-store' WHERE id = 801"))
                        .rootCause().hasMessageContaining("满意堡账号同步业务数据后不能修改用户名");
                assertThat(jdbc.update("UPDATE app_users SET username = 'new-owner' WHERE id = 901")).isOne();
            }
        }
    }

    private static class IsolatedDatabase implements AutoCloseable {
        private final String schema = "user_migration_it_" + UUID.randomUUID().toString().replace("-", "");
        private final String url;
        private final String username = System.getenv("TEST_DATABASE_USERNAME");
        private final String password = System.getenv("TEST_DATABASE_PASSWORD");

        IsolatedDatabase() {
            String base = System.getenv("TEST_DATABASE_URL");
            if (base.contains("currentSchema")) throw new IllegalArgumentException("测试数据库连接地址不能预先指定模式");
            url = base + (base.contains("?") ? "&" : "?") + "currentSchema=" + schema;
        }

        void migrate(String version) {
            Flyway.configure().dataSource(url, username, password).schemas(schema).defaultSchema(schema)
                    .cleanDisabled(true).target(version).load().migrate();
        }

        Connection connection() throws SQLException {
            Connection connection = DriverManager.getConnection(url, username, password);
            if (!schema.equals(connection.getSchema())) {
                connection.close();
                throw new IllegalStateException("拒绝访问测试范围之外的数据库模式");
            }
            return connection;
        }

        @Override
        public void close() throws SQLException {
            if (!schema.matches("user_migration_it_[a-f0-9]{32}")) throw new IllegalStateException("清理目标超出测试范围");
            try (Connection connection = connection(); var statement = connection.createStatement()) {
                statement.execute("DROP SCHEMA " + schema + " CASCADE");
            }
        }
    }
}
