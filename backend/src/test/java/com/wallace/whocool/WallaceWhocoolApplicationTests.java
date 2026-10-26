package com.wallace.whocool;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.config.AdminBootstrap;
import com.wallace.whocool.service.UserAdministrationService;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.transaction.support.TransactionTemplate;
import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.mapper.UserMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/** 使用真实 HTTP 和 PostgreSQL 验证；本测试类仅创建和删除自己的独立 schema。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIfEnvironmentVariable(named = "TEST_DATABASE_URL", matches = "jdbc:postgresql:.*")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class WallaceWhocoolApplicationTests {
    private static final String SCHEMA = "auth_it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String PASSWORD = "Integration-password-42!";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserMapper users;
    @Autowired private AccessMapper access;
    @Autowired private PasswordEncoder passwords;
    @Autowired private UserAdministrationService administration;
    @Autowired private TransactionTemplate transactions;
    private long adminId;
    private long userRoleId;
    private long adminRoleId;

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry properties) {
        String url = System.getenv("TEST_DATABASE_URL");
        properties.add("spring.datasource.url", () -> url + (url.contains("?") ? "&" : "?") + "currentSchema=" + SCHEMA);
        properties.add("spring.datasource.username", () -> System.getenv("TEST_DATABASE_USERNAME"));
        properties.add("spring.datasource.password", () -> System.getenv("TEST_DATABASE_PASSWORD"));
        properties.add("spring.flyway.default-schema", () -> SCHEMA);
        properties.add("spring.flyway.schemas", () -> SCHEMA);
        properties.add("app.bootstrap-admin.password", () -> PASSWORD);
        properties.add("app.manyibao.encryption-key", () -> java.util.Base64.getEncoder().encodeToString(new byte[32]));
        properties.add("server.servlet.session.cookie.secure", () -> false);
    }

    @BeforeEach
    void resetOnlyTheIsolatedSchema() {
        // 在任何清理操作之前核对连接实际 schema；绝不允许回落到业务 public。
        assertThat(jdbc.queryForObject("SELECT current_schema()", String.class)).isEqualTo(SCHEMA);
        jdbc.update("DELETE FROM spring_session");
        jdbc.update("DELETE FROM app_user_roles");
        jdbc.execute("TRUNCATE app_users CASCADE");
        jdbc.update("DELETE FROM app_role_permissions");
        jdbc.update("""
            INSERT INTO app_role_permissions (role_id, permission_id)
            SELECT r.id, p.id FROM app_roles r CROSS JOIN app_permissions p WHERE r.code IN ('ADMIN', 'SUPER_ADMIN')
            """);
        adminRoleId = access.findRoleByCode("ADMIN").id();
        userRoleId = access.findRoleByCode("USER").id();
        adminId = createAccount("admin", access.findRoleByCode("SUPER_ADMIN").id());
    }

    @AfterAll
    void removeOnlyTheGeneratedSchema() {
        if (!SCHEMA.matches("auth_it_[a-f0-9]{32}")) throw new IllegalStateException("Unexpected schema name");
        assertThat(jdbc.queryForObject("SELECT current_schema()", String.class)).isEqualTo(SCHEMA);
        jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
    }

    @Test
    void registrationNormalizesEmailHashesPasswordAndNeverGrantsAdmin() throws Exception {
        try (Browser browser = new Browser()) {
            Response created = browser.request("POST", "/auth/register", Map.of(
                    "email", " New.User@Example.com ", "password", PASSWORD, "displayName", "新用户", "roles", List.of("ADMIN")), true);
            assertThat(created.status()).isEqualTo(201);
            assertThat(created.body().path("email").asString()).isEqualTo("new.user@example.com");
            assertThat(created.body().path("roles").toString()).isEqualTo("[\"USER\"]");
            assertThat(created.raw()).doesNotContain("password", "passwordHash");
            var saved = users.findByUsername("new.user@example.com");
            assertThat(saved.passwordHash()).isNotEqualTo(PASSWORD);
            assertThat(passwords.matches(PASSWORD, saved.passwordHash())).isTrue();
            assertThat(browser.request("GET", "/auth/me", null, false).status()).isEqualTo(401);
            assertThat(browser.request("POST", "/auth/register", Map.of(
                    "email", "NEW.USER@example.com", "password", PASSWORD, "displayName", "重复用户"), true).status()).isEqualTo(409);
        }
    }

    @Test
    void loginRotatesSessionAndLogoutInvalidatesIt() throws Exception {
        try (Browser browser = new Browser()) {
            browser.request("GET", "/auth/csrf", null, false);
            String anonymousSession = browser.sessionCookie();
            assertThat(browser.login("ADMIN").status()).isEqualTo(200);
            assertThat(browser.sessionCookie()).isNotEqualTo(anonymousSession);
            assertThat(browser.request("GET", "/auth/me", null, false).body().path("username").asString()).isEqualTo("admin");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM spring_session WHERE principal_name = 'admin'", Long.class)).isEqualTo(1L);
            assertThat(browser.request("POST", "/auth/logout", null, true).status()).isEqualTo(204);
            assertThat(browser.request("GET", "/auth/me", null, false).status()).isEqualTo(401);
        }
    }

    @Test
    void unsafeRequestsRequireCsrfIncludingLoginRegistrationAndLogout() throws Exception {
        try (Browser browser = new Browser()) {
            assertThat(browser.request("POST", "/auth/login", Map.of("account", "admin", "password", PASSWORD), false).status()).isEqualTo(403);
            assertThat(browser.request("POST", "/auth/register", Map.of("email", "csrf@example.com", "password", PASSWORD, "displayName", "测试用户"), false).status()).isEqualTo(403);
            assertThat(browser.login("admin").status()).isEqualTo(200);
            assertThat(browser.request("POST", "/auth/logout", null, false).status()).isEqualTo(403);
            assertThat(browser.request("GET", "/auth/me", null, false).status()).isEqualTo(200);
        }
    }

    @Test
    void unknownAccountAndWrongPasswordReturnTheSameError() throws Exception {
        try (Browser browser = new Browser()) {
            Response wrong = browser.request("POST", "/auth/login", Map.of("account", "admin", "password", "wrong-password"), true);
            Response missing = browser.request("POST", "/auth/login", Map.of("account", "missing", "password", "wrong-password"), true);
            assertThat(wrong.status()).isEqualTo(401);
            assertThat(missing.status()).isEqualTo(401);
            assertThat(wrong.body()).isEqualTo(missing.body());
        }
    }

    @Test
    void userCannotAccessAdminEndpointsAndRevocationAffectsAnExistingSession() throws Exception {
        long userId = createAccount("member@example.com", userRoleId);
        try (Browser member = new Browser(); Browser admin = new Browser()) {
            assertThat(member.request("GET", "/admin/users", null, false).status()).isEqualTo(401);
            member.login("member@example.com");
            assertThat(member.request("GET", "/admin/users", null, false).status()).isEqualTo(403);
            assertThat(member.request("PUT", "/admin/users/" + userId + "/roles", Map.of("roleIds", List.of(adminRoleId)), true).status()).isEqualTo(403);
            admin.login("admin");
            assertThat(admin.request("PUT", "/admin/users/" + userId + "/roles", Map.of("roleIds", List.of(adminRoleId)), true).status()).isEqualTo(200);
            assertThat(member.request("GET", "/admin/users", null, false).status()).isEqualTo(200);
            assertThat(admin.request("PUT", "/admin/users/" + userId + "/roles", Map.of("roleIds", List.of(userRoleId)), true).status()).isEqualTo(200);
            assertThat(member.request("GET", "/admin/users", null, false).status()).isEqualTo(403);
        }
    }

    @Test
    void disablingDeletesSessionsEvenWhenTheAccountIsReenabledBeforeItsNextRequest() throws Exception {
        long userId = createAccount("disable@example.com", userRoleId);
        try (Browser member = new Browser(); Browser admin = new Browser()) {
            member.login("disable@example.com");
            admin.login("admin");
            assertThat(admin.request("PATCH", "/admin/users/" + userId + "/status", Map.of("enabled", false), true).status()).isEqualTo(200);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM spring_session WHERE principal_name = 'disable@example.com'", Long.class)).isZero();
            assertThat(member.login("disable@example.com").status()).isEqualTo(401);
            assertThat(admin.request("PATCH", "/admin/users/" + userId + "/status", Map.of("enabled", true), true).status()).isEqualTo(200);
            assertThat(member.request("GET", "/auth/me", null, false).status()).isEqualTo(401);
            assertThat(member.login("disable@example.com").status()).isEqualTo(200);
        }
    }

    @Test
    void builtInSuperAdministratorCannotBeBannedDeletedDemotedOrReset() throws Exception {
        try (Browser admin = new Browser()) {
            admin.login("admin");
            String base = "/admin/users/" + adminId;
            assertThat(admin.request("PATCH", base + "/status", Map.of("enabled", false), true).body().path("code").asString()).isEqualTo("PROTECTED_SUPER_ADMIN");
            assertThat(admin.request("PUT", base + "/roles", Map.of("roleIds", List.of(userRoleId)), true).status()).isEqualTo(409);
            assertThat(admin.request("PUT", base + "/permissions", Map.of("permissionIds", List.of()), true).status()).isEqualTo(409);
            assertThat(admin.request("PUT", base + "/password", Map.of("newPassword", PASSWORD), true).status()).isEqualTo(409);
            assertThat(admin.request("DELETE", base, null, true).status()).isEqualTo(409);
            assertThat(admin.request("PUT", "/admin/roles/" + adminRoleId + "/permissions", Map.of("permissionIds", List.of()), true).status()).isEqualTo(409);
            assertThat(admin.request("PUT", "/admin/roles/" + access.findRoleByCode("SUPER_ADMIN").id() + "/permissions", Map.of("permissionIds", List.of()), true).status()).isEqualTo(409);
            assertThat(users.findById(adminId).enabled()).isTrue();
            assertThat(admin.request("GET", "/auth/me", null, false).body().path("superAdmin").asBoolean()).isTrue();
        }
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> users.delete(adminId)).isInstanceOf(org.springframework.dao.DataAccessException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.update("UPDATE app_users SET username = 'renamed' WHERE id = ?", adminId)).isInstanceOf(org.springframework.dao.DataAccessException.class);
        // 未来新增权限也自动属于超级管理员，角色清单与有效权限应保持一致。
        jdbc.update("INSERT INTO app_permissions (code, name) VALUES ('future:read', '未来功能')");
        try (Browser admin = new Browser()) {
            admin.login("admin");
            assertThat(admin.request("GET", "/auth/me", null, false).body().path("permissions").toString()).contains("future:read");
            assertThat(admin.request("GET", "/admin/roles", null, false).raw()).contains("future:read");
        } finally {
            jdbc.update("DELETE FROM app_permissions WHERE code = 'future:read'");
        }
    }

    @Test
    void roleGrantsAreAppliedAndRevokedWithoutLoggingInAgain() throws Exception {
        createAccount("grants@example.com", userRoleId);
        long readId = access.findPermissions().stream().filter(p -> p.code().equals("users:read")).findFirst().orElseThrow().id();
        try (Browser member = new Browser(); Browser admin = new Browser()) {
            member.login("grants@example.com");
            admin.login("admin");
            assertThat(admin.request("PUT", "/admin/roles/" + userRoleId + "/permissions", Map.of("permissionIds", List.of(readId)), true).status()).isEqualTo(200);
            assertThat(member.request("GET", "/admin/users", null, false).status()).isEqualTo(200);
            assertThat(member.request("PATCH", "/admin/users/" + adminId + "/status", Map.of("enabled", false), true).status()).isEqualTo(403);
            admin.request("PUT", "/admin/roles/" + userRoleId + "/permissions", Map.of("permissionIds", List.of()), true);
            assertThat(member.request("GET", "/admin/users", null, false).status()).isEqualTo(403);
        }
    }

    @Test
    void validationAndUnknownGrantsDoNotPartiallyModifyData() throws Exception {
        long memberId = createAccount("validation@example.com", userRoleId);
        try (Browser admin = new Browser()) {
            admin.login("admin");
            assertThat(admin.request("GET", "/admin/users?page=0&size=1000", null, false).status()).isEqualTo(400);
            assertThat(admin.request("PUT", "/admin/users/" + memberId + "/roles", Map.of("roleIds", List.of(999999)), true).status()).isEqualTo(400);
            assertThat(admin.request("PUT", "/admin/users/" + memberId + "/permissions", Map.of("permissionIds", List.of(999999)), true).status()).isEqualTo(400);
            assertThat(admin.request("PUT", "/admin/roles/" + userRoleId + "/permissions", Map.of("permissionIds", List.of(999999)), true).status()).isEqualTo(400);
            assertThat(access.findUserRoles(memberId)).extracting(role -> role.code()).containsExactly("USER");
            assertThat(admin.request("POST", "/auth/register", Map.of("email", "short@example.com", "password", "short", "displayName", "测试用户"), true).status()).isEqualTo(400);
            assertThat(users.findByUsername("short@example.com")).isNull();
        }
    }

    @Test
    void healthEndpointIsPublicAndDoesNotDiscloseComponents() throws Exception {
        try (Browser browser = new Browser()) {
            Response health = browser.request("GET", "/actuator/health", null, false);
            assertThat(health.status()).isEqualTo(200);
            assertThat(health.body().path("status").asString()).isEqualTo("UP");
            assertThat(health.body().has("components")).isFalse();
        }
    }

    @Test
    void otherAdministratorsCanAllBeDisabledConcurrentlyWhileSuperAdminRemains() throws Exception {
        long firstId = createAccount("first_admin", adminRoleId);
        long otherId = createAccount("other_admin", adminRoleId);
        var start = new CountDownLatch(1);
        var first = CompletableFuture.supplyAsync(() -> disableAfter(start, firstId));
        var second = CompletableFuture.supplyAsync(() -> disableAfter(start, otherId));
        start.countDown();
        assertThat(List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS))).containsExactly("OK", "OK");
        assertThat(users.findById(adminId).enabled()).isTrue();
        assertThat(users.findById(firstId).enabled()).isFalse();
        assertThat(users.findById(otherId).enabled()).isFalse();
    }

    @Test
    void adminBootstrapIsIdempotentAndRejectsAConfigurableSuperUsername() {
        var existing = users.findById(adminId);
        var bootstrap = new AdminBootstrap(users, access, passwords, transactions, "admin", "", "admin");
        bootstrap.run(new DefaultApplicationArguments());
        assertThat(users.findById(adminId).passwordHash()).isEqualTo(existing.passwordHash());
        long memberId = createAccount("existing_user", userRoleId);
        var conflicting = new AdminBootstrap(users, access, passwords, transactions, "existing_user", PASSWORD, "admin");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> conflicting.run(new DefaultApplicationArguments())).isInstanceOf(IllegalStateException.class);
        assertThat(access.findUserRoles(memberId)).extracting(role -> role.code()).containsExactly("USER");
    }

    @Test
    void profileChangesRequirePasswordRejectDuplicatesAndInvalidateEverySession() throws Exception {
        long id = createAccount("profile@example.com", userRoleId);
        createAccount("taken@example.com", userRoleId);
        try (Browser first = new Browser(); Browser second = new Browser()) {
            first.login("profile@example.com");
            second.login("profile@example.com");
            assertThat(first.request("PUT", "/account/profile", Map.of("email", "new@example.com", "displayName", "新姓名", "currentPassword", "incorrect"), true).status()).isEqualTo(400);
            assertThat(first.request("PUT", "/account/profile", Map.of("email", "taken@example.com", "displayName", "新姓名", "currentPassword", PASSWORD), true).status()).isEqualTo(409);
            assertThat(users.findById(id).username()).isEqualTo("profile@example.com");
            assertThat(first.request("PUT", "/account/profile", Map.of("email", " NEW@Example.com ", "displayName", " 新姓名 ", "currentPassword", PASSWORD, "username", "admin", "roles", List.of("SUPER_ADMIN")), true).status()).isEqualTo(204);
            assertThat(users.findById(id).username()).isEqualTo("new@example.com");
            assertThat(users.findById(id).displayName()).isEqualTo("新姓名");
            assertThat(access.findUserRoles(id)).extracting(role -> role.code()).containsExactly("USER");
            assertThat(first.request("GET", "/auth/me", null, false).status()).isEqualTo(401);
            assertThat(second.request("GET", "/auth/me", null, false).status()).isEqualTo(401);
            assertThat(first.login("profile@example.com").status()).isEqualTo(401);
            assertThat(first.login("new@example.com").status()).isEqualTo(200);
        }
    }

    @Test
    void passwordChangesInvalidateOtherSessionsAndOnlyAcceptTheNewPassword() throws Exception {
        long id = createAccount("password@example.com", userRoleId);
        String changed = "Updated-password-84!";
        try (Browser first = new Browser(); Browser second = new Browser()) {
            first.login("password@example.com");
            second.login("password@example.com");
            assertThat(first.request("PUT", "/account/password", Map.of("currentPassword", "wrong", "newPassword", changed), true).status()).isEqualTo(400);
            assertThat(first.request("PUT", "/account/password", Map.of("currentPassword", PASSWORD, "newPassword", "short"), true).status()).isEqualTo(400);
            assertThat(first.request("PUT", "/account/password", Map.of("currentPassword", PASSWORD, "newPassword", changed), false).status()).isEqualTo(403);
            assertThat(first.request("PUT", "/account/password", Map.of("currentPassword", PASSWORD, "newPassword", changed), true).status()).isEqualTo(204);
            assertThat(passwords.matches(changed, users.findById(id).passwordHash())).isTrue();
            assertThat(first.request("GET", "/auth/me", null, false).status()).isEqualTo(401);
            assertThat(second.request("GET", "/auth/me", null, false).status()).isEqualTo(401);
            assertThat(first.login("password@example.com").status()).isEqualTo(401);
            assertThat(first.request("POST", "/auth/login", Map.of("account", "password@example.com", "password", changed), true).status()).isEqualTo(200);
        }
    }

    @Test
    void superAdminCanUpdateOwnEmailAndPasswordWithoutChangingUsername() throws Exception {
        try (Browser admin = new Browser()) {
            admin.login("admin");
            assertThat(admin.request("PUT", "/account/profile", Map.of("email", "owner@example.com", "displayName", "超级管理员", "currentPassword", PASSWORD, "username", "changed"), true).status()).isEqualTo(204);
            assertThat(users.findById(adminId).username()).isEqualTo("admin");
            assertThat(admin.login("admin").status()).isEqualTo(200);
            assertThat(admin.request("PUT", "/account/password", Map.of("currentPassword", PASSWORD, "newPassword", "New-owner-password-42!"), true).status()).isEqualTo(204);
            assertThat(admin.request("POST", "/auth/login", Map.of("account", "admin", "password", "New-owner-password-42!"), true).status()).isEqualTo(200);
        }
    }

    @Test
    void administratorsCanCreateMembersButOnlySuperCanCreateOrManageAdministrators() throws Exception {
        long managerId = createAccount("manager@example.com", adminRoleId);
        try (Browser owner = new Browser(); Browser manager = new Browser(); Browser member = new Browser()) {
            owner.login("admin");
            manager.login("manager@example.com");
            var payload = Map.of("email", "created@example.com", "displayName", "新建用户", "password", PASSWORD, "roleIds", List.of(userRoleId));
            var created = manager.request("POST", "/admin/users", payload, true);
            assertThat(created.status()).isEqualTo(201);
            assertThat(created.raw()).doesNotContain("password", "passwordHash");
            long id = created.body().path("id").asLong();
            assertThat(manager.request("POST", "/admin/users", payload, true).status()).isEqualTo(409);
            assertThat(manager.request("POST", "/admin/users", Map.of("email", "forbidden@example.com", "displayName", "越权账号", "password", PASSWORD, "roleIds", List.of(adminRoleId)), true).status()).isEqualTo(403);
            assertThat(users.findByUsername("forbidden@example.com")).isNull();
            assertThat(manager.request("PUT", "/admin/users/" + id + "/roles", Map.of("roleIds", List.of(adminRoleId)), true).status()).isEqualTo(403);
            assertThat(owner.request("PUT", "/admin/users/" + id + "/roles", Map.of("roleIds", List.of(access.findRoleByCode("SUPER_ADMIN").id())), true).status()).isEqualTo(409);
            assertThat(owner.request("PUT", "/admin/users/" + id + "/roles", Map.of("roleIds", List.of(adminRoleId)), true).status()).isEqualTo(200);
            assertThat(manager.request("PATCH", "/admin/users/" + id + "/status", Map.of("enabled", false), true).status()).isEqualTo(403);
            assertThat(manager.request("PUT", "/admin/users/" + id + "/password", Map.of("newPassword", PASSWORD), true).status()).isEqualTo(403);
            assertThat(manager.request("PUT", "/admin/users/" + id + "/permissions", Map.of("permissionIds", List.of()), true).status()).isEqualTo(403);
            assertThat(manager.request("DELETE", "/admin/users/" + id, null, true).status()).isEqualTo(403);
            assertThat(owner.request("PATCH", "/admin/users/" + id + "/status", Map.of("enabled", false), true).status()).isEqualTo(200);
            assertThat(owner.request("DELETE", "/admin/users/" + id, null, true).status()).isEqualTo(204);
            assertThat(owner.request("DELETE", "/admin/users/" + managerId, null, true).status()).isEqualTo(204);
            assertThat(users.findById(managerId)).isNull();
            assertThat(users.findById(adminId).enabled()).isTrue();
            assertThat(member.request("POST", "/admin/users", payload, true).status()).isEqualTo(401);
        }
    }

    @Test
    void passwordResetBanAndDeletionRevokeSessionsAndRemoveAssociatedGrants() throws Exception {
        long id = createAccount("reset@example.com", userRoleId);
        try (Browser admin = new Browser(); Browser member = new Browser()) {
            admin.login("admin");
            member.login("reset@example.com");
            assertThat(admin.request("PUT", "/admin/users/" + id + "/password", Map.of("newPassword", "Reset-password-84!"), true).status()).isEqualTo(204);
            assertThat(member.request("GET", "/auth/me", null, false).status()).isEqualTo(401);
            assertThat(member.login("reset@example.com").status()).isEqualTo(401);
            assertThat(member.request("POST", "/auth/login", Map.of("account", "reset@example.com", "password", "Reset-password-84!"), true).status()).isEqualTo(200);
            admin.request("PATCH", "/admin/users/" + id + "/status", Map.of("enabled", false), true);
            assertThat(member.request("GET", "/auth/me", null, false).status()).isEqualTo(401);
            assertThat(admin.request("DELETE", "/admin/users/" + id, null, true).status()).isEqualTo(204);
            assertThat(users.findById(id)).isNull();
            assertThat(access.findUserRoles(id)).isEmpty();
            assertThat(access.findDirectPermissions(id)).isEmpty();
        }
    }

    @Test
    void directPermissionsAreAdditiveRevocableAndCannotBeSelfEscalated() throws Exception {
        long id = createAccount("direct@example.com", userRoleId);
        long reader = access.findPermissions().stream().filter(p -> p.code().equals("users:read")).findFirst().orElseThrow().id();
        long writer = access.findPermissions().stream().filter(p -> p.code().equals("users:write")).findFirst().orElseThrow().id();
        long roleWriter = access.findPermissions().stream().filter(p -> p.code().equals("roles:write")).findFirst().orElseThrow().id();
        try (Browser admin = new Browser(); Browser member = new Browser()) {
            admin.login("admin");
            member.login("direct@example.com");
            assertThat(member.request("PUT", "/admin/users/" + id + "/permissions", Map.of("permissionIds", List.of(writer)), true).status()).isEqualTo(403);
            assertThat(admin.request("PUT", "/admin/users/" + id + "/permissions", Map.of("permissionIds", List.of(reader, writer)), true).status()).isEqualTo(200);
            assertThat(member.request("GET", "/admin/users", null, false).status()).isEqualTo(200);
            assertThat(member.request("PUT", "/admin/users/" + id + "/permissions", Map.of("permissionIds", List.of(roleWriter)), true).status()).isEqualTo(403);
            assertThat(member.request("PUT", "/admin/users/" + id + "/roles", Map.of("roleIds", List.of(adminRoleId)), true).status()).isEqualTo(403);
            admin.request("PUT", "/admin/roles/" + userRoleId + "/permissions", Map.of("permissionIds", List.of(reader)), true);
            admin.request("PUT", "/admin/users/" + id + "/permissions", Map.of("permissionIds", List.of()), true);
            assertThat(member.request("GET", "/admin/users", null, false).status()).isEqualTo(200);
            admin.request("PUT", "/admin/roles/" + userRoleId + "/permissions", Map.of("permissionIds", List.of()), true);
            assertThat(member.request("GET", "/admin/users", null, false).status()).isEqualTo(403);
        }
    }

    @Test
    void credentialVersionRejectsAStaleSessionEvenIfItsRecordSurvives() throws Exception {
        long id = createAccount("stale@example.com", userRoleId);
        try (Browser member = new Browser()) {
            member.login("stale@example.com");
            jdbc.update("UPDATE app_users SET credential_version = credential_version + 1 WHERE id = ?", id);
            assertThat(member.request("GET", "/auth/me", null, false).status()).isEqualTo(401);
        }
    }

    @Test
    void manyibaoAccountsSupportMultipleEntriesAndPasswordChangesWithoutLeakingSecrets() throws Exception {
        long owner = createAccount("stores@example.com", userRoleId);
        try (Browser browser = new Browser()) {
            browser.login("stores@example.com");
            String path = "/manyibao-accounts";
            var first = browser.request("POST", path, Map.of("username", " shop_1 ", "password", " legacy-secret ", "remark", "第一家门店"), true);
            assertThat(first.status()).isEqualTo(201);
            assertThat(first.raw()).doesNotContain("password", "ciphertext", "legacy-secret", "ownerId");
            long id = first.body().path("id").asLong();
            assertThat(first.body().path("username").asString()).isEqualTo("shop_1");
            String encrypted = jdbc.queryForObject("SELECT password_ciphertext FROM manyibao_accounts WHERE id = ?", String.class, id);
            assertThat(encrypted).startsWith("v1:").doesNotContain("legacy-secret");
            assertThat(jdbc.queryForObject("SELECT owner_id FROM manyibao_accounts WHERE id = ?", Long.class, id)).isEqualTo(owner);
            assertThat(browser.request("POST", path, Map.of("username", "shop-2", "password", "secret2", "ownerId", adminId), true).status()).isEqualTo(201);
            var list = browser.request("GET", path, null, false);
            assertThat(list.body().path("total").asLong()).isEqualTo(2);
            assertThat(list.raw()).doesNotContain("password", "ciphertext", "legacy-secret");
            assertThat(browser.request("GET", path + "?query=shop_1", null, false).body().path("total").asLong()).isEqualTo(1);
            assertThat(browser.request("GET", path + "?query=%25", null, false).body().path("total").asLong()).isZero();
            assertThat(browser.request("GET", path + "?size=1&page=2", null, false).body().path("items").size()).isEqualTo(1);
            assertThat(browser.request("POST", path + "/" + id + "/password", null, true).body().path("password").asString()).isEqualTo(" legacy-secret ");
            assertThat(browser.request("PUT", path + "/" + id, Map.of("username", "renamed", "password", "", "remark", "更新备注"), true).status()).isEqualTo(200);
            assertThat(browser.request("POST", path + "/" + id + "/password", null, true).body().path("password").asString()).isEqualTo(" legacy-secret ");
            browser.request("PUT", path + "/" + id, Map.of("username", "renamed", "password", "new-secret", "remark", ""), true);
            assertThat(browser.request("POST", path + "/" + id + "/password", null, true).body().path("password").asString()).isEqualTo("new-secret");
            assertThat(browser.request("POST", path, Map.of("username", "renamed", "password", "x"), true).status()).isEqualTo(409);
            assertThat(browser.request("DELETE", path + "/" + id, null, true).status()).isEqualTo(204);
            assertThat(browser.request("POST", path + "/" + id + "/password", null, true).status()).isEqualTo(404);
            assertThat(browser.request("GET", path, null, false).body().path("total").asLong()).isEqualTo(1);
        }
    }

    @Test
    void manyibaoAccountsArePrivateEvenFromSuperAdminAndCascadeWithTheirOwner() throws Exception {
        long owner = createAccount("private@example.com", userRoleId);
        createAccount("other@example.com", userRoleId);
        try (Browser member = new Browser(); Browser other = new Browser(); Browser admin = new Browser()) {
            member.login("private@example.com");
            other.login("other@example.com");
            admin.login("admin");
            String path = "/manyibao-accounts";
            long id = member.request("POST", path, Map.of("username", "shared-name", "password", "own-secret"), true).body().path("id").asLong();
            for (Browser intruder : List.of(other, admin)) {
                assertThat(intruder.request("GET", path, null, false).body().path("total").asLong()).isZero();
                assertThat(intruder.request("POST", path + "/" + id + "/password", null, true).status()).isEqualTo(404);
                assertThat(intruder.request("PUT", path + "/" + id, Map.of("username", "stolen", "password", "bad"), true).status()).isEqualTo(404);
                assertThat(intruder.request("DELETE", path + "/" + id, null, true).status()).isEqualTo(404);
            }
            assertThat(other.request("POST", path, Map.of("username", "shared-name", "password", "other-secret"), true).status()).isEqualTo(201);
            assertThat(member.request("POST", path + "/" + id + "/password", null, true).body().path("password").asString()).isEqualTo("own-secret");
            assertThat(admin.request("DELETE", "/admin/users/" + owner, null, true).status()).isEqualTo(204);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM manyibao_accounts WHERE owner_id = ?", Long.class, owner)).isZero();
            assertThat(other.request("GET", path, null, false).body().path("total").asLong()).isEqualTo(1);
        }
    }

    @Test
    void manyibaoEndpointsRequireAuthenticationCsrfAndValidInput() throws Exception {
        createAccount("validation@example.com", userRoleId);
        try (Browser browser = new Browser()) {
            String path = "/manyibao-accounts";
            assertThat(browser.request("GET", path, null, false).status()).isEqualTo(401);
            browser.login("validation@example.com");
            assertThat(browser.request("POST", path, Map.of("username", "test", "password", "secret"), false).status()).isEqualTo(403);
            assertThat(browser.request("POST", path, Map.of("username", "test", "password", ""), true).status()).isEqualTo(400);
            assertThat(browser.request("POST", path, Map.of("username", "  ", "password", "secret"), true).status()).isEqualTo(400);
            assertThat(browser.request("POST", path, Map.of("username", "x".repeat(257), "password", "secret"), true).status()).isEqualTo(400);
            assertThat(browser.request("POST", path, Map.of("username", "test", "password", "x".repeat(4097)), true).status()).isEqualTo(400);
            assertThat(browser.request("POST", path, Map.of("username", "test", "password", "secret", "remark", "x".repeat(2001)), true).status()).isEqualTo(400);
            assertThat(browser.request("POST", path, Map.of("username", "test", "password", "secret", "remark", "bad\u0000value"), true).status()).isEqualTo(400);
            long id = browser.request("POST", path, Map.of("username", "test", "password", "secret"), true).body().path("id").asLong();
            assertThat(browser.request("POST", path + "/" + id + "/password", null, false).status()).isEqualTo(403);
            assertThat(browser.request("GET", path + "?size=101", null, false).status()).isEqualTo(400);
            assertThat(browser.request("GET", path + "?page=0", null, false).status()).isEqualTo(400);
        }
    }

    private String disableAfter(CountDownLatch start, long userId) {
        try {
            if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Concurrent test did not start");
            administration.updateStatus(adminId, userId, false);
            return "OK";
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(error);
        } catch (ApiException error) {
            return error.code();
        }
    }

    private long createAccount(String username, long roleId) {
        var user = users.create(username, username.contains("@") ? username : null, "测试用户", passwords.encode(PASSWORD));
        access.assignRole(user.id(), roleId);
        return user.id();
    }

    private record Response(int status, JsonNode body, String raw) { }

    private class Browser implements AutoCloseable {
        private final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        private final HttpClient client = HttpClient.newBuilder().cookieHandler(cookies)
                .connectTimeout(Duration.ofSeconds(10)).build();

        Response login(String account) throws Exception {
            return request("POST", "/auth/login", Map.of("account", account, "password", PASSWORD), true);
        }

        String sessionCookie() {
            return cookies.getCookieStore().getCookies().stream().filter(c -> c.getName().equals("WALLACE_SESSION"))
                    .findFirst().orElseThrow().getValue();
        }

        Response request(String method, String path, Object body, boolean csrf) throws Exception {
            var builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                    .timeout(Duration.ofSeconds(30)).header("Accept", "application/json");
            if (csrf) {
                var token = request("GET", "/auth/csrf", null, false).body();
                builder.header(token.path("headerName").asString(), token.path("token").asString());
            }
            var publisher = body == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body));
            if (body != null) builder.header("Content-Type", "application/json");
            var response = client.send(builder.method(method, publisher).build(), HttpResponse.BodyHandlers.ofString());
            return new Response(response.statusCode(), JSON.readTree(response.body().isBlank() ? "null" : response.body()), response.body());
        }

        @Override public void close() { client.close(); }
    }
}
