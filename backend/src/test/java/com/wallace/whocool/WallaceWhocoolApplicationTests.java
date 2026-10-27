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
import com.wallace.whocool.service.InventoryGateway;
import com.wallace.whocool.service.ManyibaoPasswordCipher;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.vo.InventoryModels;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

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
    @Autowired private ManyibaoAccountMapper businessAccounts;
    @Autowired private ManyibaoPasswordCipher businessCipher;
    @MockitoBean private InventoryGateway inventoryGateway;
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

    @Test
    void inventoryKeepsSameRemoteIdsAndGeneratedLedgersIndependentAcrossBusinessAccounts() throws Exception {
        long owner = createAccount("inventory-owner@example.com", userRoleId);
        createAccount("inventory-outsider@example.com", userRoleId);
        var first = businessAccounts.create(owner,"store-a",businessCipher.encrypt(owner,"store-a","secret-a"),"");
        var second = businessAccounts.create(owner,"store-b",businessCipher.encrypt(owner,"store-b","secret-b"),"");
        configureInventoryGateway();
        try (Browser member = new Browser(); Browser outsider = new Browser(); Browser admin = new Browser()) {
            member.login("inventory-owner@example.com"); outsider.login("inventory-outsider@example.com"); admin.login("admin");
            String a = "/manyibao-accounts/"+first.id()+"/inventory", b = "/manyibao-accounts/"+second.id()+"/inventory";
            var firstSync = member.request("POST",a+"/sync",null,true);
            var secondSync = member.request("POST",b+"/sync",null,true);
            assertThat(firstSync.status()).isEqualTo(200); assertThat(secondSync.status()).isEqualTo(200);
            long firstId=firstSync.body().get(0).path("id").asLong(), secondId=secondSync.body().get(0).path("id").asLong();
            assertThat(firstId).isNotEqualTo(secondId);
            assertThat(member.request("POST",a+"/"+firstId+"/fetch",null,true).status()).isEqualTo(200);
            assertThat(member.request("POST",b+"/"+secondId+"/fetch",null,true).status()).isEqualTo(200);
            var firstLedger=member.request("POST",a+"/"+firstId+"/ledgers",null,true);
            var secondLedger=member.request("POST",b+"/"+secondId+"/ledgers",null,true);
            assertThat(firstLedger.status()).isEqualTo(201); assertThat(secondLedger.status()).isEqualTo(201);
            String ledgerId=firstLedger.body().path("id").asString();
            assertThat(firstLedger.body().path("rows").get(0).path("source").path("factQty").asString()).isEqualTo("100");
            assertThat(secondLedger.body().path("rows").get(0).path("source").path("factQty").asString()).isEqualTo("200");
            assertThat(member.request("GET",b+"/"+firstId,null,false).status()).isEqualTo(404);
            assertThat(member.request("GET",b+"/ledgers/"+ledgerId,null,false).status()).isEqualTo(404);
            for(Browser intruder:List.of(outsider,admin)) {
                assertThat(intruder.request("GET",a,null,false).status()).isEqualTo(404);
                assertThat(intruder.request("POST",a+"/sync",null,true).status()).isEqualTo(404);
                assertThat(intruder.request("GET",a+"/ledgers/"+ledgerId,null,false).status()).isEqualTo(404);
                assertThat(intruder.request("PUT",a+"/ledgers/"+ledgerId,Map.of("version",0,"inputs",Map.of()),true).status()).isEqualTo(404);
            }
            assertThat(member.request("GET",a+"/ledgers",null,false).body().path("total").asLong()).isEqualTo(1);
            assertThat(member.request("GET",b+"/ledgers",null,false).body().path("total").asLong()).isEqualTo(1);
            assertThat(firstLedger.raw()).doesNotContain("secret-a","secret-b","passwordCiphertext","token");
            verify(inventoryGateway).recent(argThat(item -> item.id()==first.id()),eq("secret-a"));
            verify(inventoryGateway).recent(argThat(item -> item.id()==second.id()),eq("secret-b"));
        }
    }

    @Test
    void inventorySavesPreciseInputsRejectsStaleVersionsAndNeverOverwritesAnExistingLedger() throws Exception {
        long owner=createAccount("inventory-editor@example.com",userRoleId);
        var account=businessAccounts.create(owner,"store-a",businessCipher.encrypt(owner,"store-a","secret"),"");
        configureInventoryGateway();
        try(Browser browser=new Browser()) {
            browser.login("inventory-editor@example.com");
            String path="/manyibao-accounts/"+account.id()+"/inventory";
            long document=browser.request("POST",path+"/sync",null,true).body().get(0).path("id").asLong();
            browser.request("POST",path+"/"+document+"/fetch",null,true);
            var created=browser.request("POST",path+"/"+document+"/ledgers",null,true);
            String id=created.body().path("id").asString();
            assertThat(created.body().path("period").asString()).isEqualTo("2026-10");
            var inputs=Map.of("0",Map.of("C","10","E","20","G","100","I","5","K","0","L","-1","O","2.25"));
            var saved=browser.request("PUT",path+"/ledgers/"+id,Map.of("version",0,"inputs",inputs),true);
            assertThat(saved.status()).isEqualTo(200);
            assertThat(new BigDecimal(saved.body().path("rows").get(0).path("calculated").path("P").asString())).isEqualByComparingTo("-193.50");
            assertThat(browser.request("PUT",path+"/ledgers/"+id,Map.of("version",0,"inputs",Map.of()),true).status()).isEqualTo(409);
            assertThat(browser.request("PUT",path+"/ledgers/"+id,Map.of("version",1,"inputs",Map.of("0",Map.of("B","999"))),true).status()).isEqualTo(400);
            assertThat(browser.request("GET",path+"/ledgers/"+id,null,false).body().path("version").asLong()).isEqualTo(1);
            var another=browser.request("POST",path+"/"+document+"/ledgers",null,true);
            assertThat(another.body().path("id").asString()).isNotEqualTo(id);
            assertThat(another.body().path("rows").get(0).path("inputs").size()).isZero();
            assertThat(browser.request("GET",path+"/ledgers/"+id,null,false).body().path("rows").get(0).path("inputs").path("K").asString()).isEqualTo("0");
            assertThat(browser.request("PUT","/manyibao-accounts/"+account.id(),Map.of("username","another-login","password","","remark",""),true).status()).isEqualTo(409);
            assertThat(browser.request("DELETE","/manyibao-accounts/"+account.id(),null,true).status()).isEqualTo(204);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM inventory_documents WHERE account_id=?",Long.class,account.id())).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM inventory_ledgers WHERE account_id=?",Long.class,account.id())).isZero();
        }
    }

    @Test
    void inventoryRejectsRequestsWithoutCsrfMismatchedDetailsAndChangedAccountCredentials() throws Exception {
        long owner=createAccount("inventory-validation@example.com",userRoleId);
        var account=businessAccounts.create(owner,"store-a",businessCipher.encrypt(owner,"store-a","secret"),"");
        configureInventoryGateway();
        try(Browser browser=new Browser()) {
            String path="/manyibao-accounts/"+account.id()+"/inventory";
            assertThat(browser.request("GET",path,null,false).status()).isEqualTo(401);
            browser.login("inventory-validation@example.com");
            assertThat(browser.request("POST",path+"/sync",null,false).status()).isEqualTo(403);
            verifyNoInteractions(inventoryGateway);
            long document=browser.request("POST",path+"/sync",null,true).body().get(0).path("id").asLong();
            doReturn(new InventoryModels.Snapshot(
                new InventoryModels.Summary("900","999","错误门店","X",LocalDate.of(2026,9,30),"INV900",""),List.of()))
                .when(inventoryGateway).detail(any(),anyString(),anyString());
            assertThat(browser.request("POST",path+"/"+document+"/fetch",null,true).status()).isEqualTo(502);
            assertThat(jdbc.queryForObject("SELECT detail_json IS NULL FROM inventory_documents WHERE id=?",Boolean.class,document)).isTrue();
            var newAccount=businessAccounts.create(owner,"new-store",businessCipher.encrypt(owner,"new-store","before"),"");
            doAnswer(call -> {
                businessAccounts.update(owner,newAccount.id(),"new-store",businessCipher.encrypt(owner,"new-store","changed"),"");
                return List.of(inventorySummary("store-a"));
            }).when(inventoryGateway).recent(argThat(item -> item != null && item.id()==newAccount.id()),anyString());
            assertThat(browser.request("POST","/manyibao-accounts/"+newAccount.id()+"/inventory/sync",null,true).status()).isEqualTo(409);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM inventory_documents WHERE account_id=?",Long.class,newAccount.id())).isZero();
            assertThat(browser.request("GET","/auth/me",null,false).status()).isEqualTo(200);
        }
    }

    private InventoryModels.Summary inventorySummary(String username) {
        boolean first=username.equals("store-a");
        return new InventoryModels.Summary("900",first?"101":"202",first?"门店A":"门店B","ORG",LocalDate.of(2026,9,30),"INV900","");
    }
    @Test
    void inventoryOverviewProvidesNamedLedgersTenItemPagesAndScopedDocumentLinks() throws Exception {
        long owner=createAccount("inventory-lists@example.com",userRoleId);
        createAccount("inventory-list-outsider@example.com",userRoleId);
        var first=businessAccounts.create(owner,"store-a",businessCipher.encrypt(owner,"store-a","secret-a"),"");
        var second=businessAccounts.create(owner,"store-b",businessCipher.encrypt(owner,"store-b","secret-b"),"");
        when(inventoryGateway.page(any(),anyString(),anyInt())).thenAnswer(call -> new com.wallace.whocool.vo.PageView<>(
                List.of(inventorySummary(((com.wallace.whocool.entity.ManyibaoAccount)call.getArgument(0)).username())),1,call.getArgument(2),10));
        try(Browser browser=new Browser();Browser outsider=new Browser()) {
            browser.login("inventory-lists@example.com");outsider.login("inventory-list-outsider@example.com");
            String a="/manyibao-accounts/"+first.id()+"/inventory",b="/manyibao-accounts/"+second.id()+"/inventory";
            var firstPage=browser.request("POST",a+"/query?page=1",null,true);
            var secondPage=browser.request("POST",b+"/query?page=1",null,true);
            assertThat(firstPage.status()).isEqualTo(200);assertThat(firstPage.body().path("size").asInt()).isEqualTo(10);
            long aDocument=firstPage.body().path("items").get(0).path("id").asLong(),bDocument=secondPage.body().path("items").get(0).path("id").asLong();
            for(int index=0;index<13;index++) {
                boolean own=index<12;long account=own?first.id():second.id(),document=own?aDocument:bDocument;
                String source=JSON.writeValueAsString(Map.of("info",Map.of("remoteId","900","storeId",own?"101":"202","storeName",own?"门店A":"门店B","orgCode","ORG","busiDate","2026-09-30","billNo","INV900","status",""),
                        "rows",List.of(Map.of("index",0,"code","M1","name","鸡肉","unit","千克","factQty","100"))));
                jdbc.update("INSERT INTO inventory_ledgers(id,owner_id,account_id,document_id,source_json) VALUES(?,?,?,?,CAST(? AS jsonb))",UUID.randomUUID().toString(),owner,account,document,source);
            }
            var ledgers=browser.request("GET",a+"/ledgers",null,false);
            assertThat(ledgers.status()).isEqualTo(200);assertThat(ledgers.body().path("size").asInt()).isEqualTo(10);
            assertThat(ledgers.body().path("items").size()).isEqualTo(10);assertThat(ledgers.body().path("total").asLong()).isEqualTo(12);
            for(var item:ledgers.body().path("items")) {
                assertThat(item.path("name").asString()).startsWith("门店A 2026-10 盘点台账");
                assertThat(item.path("inventoryDate").asString()).isEqualTo("2026-09-30");
                assertThat(item.path("module").asString()).isEqualTo("盘点");
            }
            assertThat(browser.request("GET",a+"/ledgers?page=2&size=10",null,false).body().path("items").size()).isEqualTo(2);
            var refreshed=browser.request("POST",a+"/query?page=1",null,true);
            var linked=refreshed.body().path("items").get(0).path("ledgers");
            assertThat(linked.size()).isEqualTo(12);
            for(var item:linked)assertThat(item.path("name").asString()).startsWith("门店A").doesNotContain("门店B");
            assertThat(browser.request("GET",b+"/ledgers",null,false).body().path("total").asLong()).isEqualTo(1);
            assertThat(browser.request("GET","/manyibao-accounts/"+first.id(),null,false).body().path("storeName").asString()).isEqualTo("门店A");
            var selectable=browser.request("GET","/manyibao-accounts?query=store",null,false);
            assertThat(selectable.body().path("total").asLong()).isEqualTo(2);
            for(var item:selectable.body().path("items"))assertThat(item.path("storeName").asString()).startsWith("门店");
            assertThat(outsider.request("POST",a+"/query?page=1",null,true).status()).isEqualTo(404);
            verify(inventoryGateway,times(3)).page(any(),anyString(),eq(1));
        }
    }
    @Test
    void inventoryRenamePersistsAcrossAllViewsRejectsStaleWritesAndEnforcesScope() throws Exception {
        long owner=createAccount("inventory-rename@example.com",userRoleId);
        createAccount("inventory-rename-outsider@example.com",userRoleId);
        var account=businessAccounts.create(owner,"store-a",businessCipher.encrypt(owner,"store-a","secret"),"");
        var other=businessAccounts.create(owner,"store-b",businessCipher.encrypt(owner,"store-b","secret-b"),"");
        configureInventoryGateway();
        try(Browser browser=new Browser();Browser outsider=new Browser()) {
            browser.login("inventory-rename@example.com");outsider.login("inventory-rename-outsider@example.com");
            String root="/manyibao-accounts/"+account.id()+"/inventory";
            long document=browser.request("POST",root+"/sync",null,true).body().get(0).path("id").asLong();
            browser.request("POST",root+"/"+document+"/fetch",null,true);
            var created=browser.request("POST",root+"/"+document+"/ledgers",null,true);
            String id=created.body().path("id").asString(),path=root+"/ledgers/"+id;
            String source=jdbc.queryForObject("SELECT source_json::text FROM inventory_ledgers WHERE id=?",String.class,id);
            var inputs=Map.of("0",Map.of("C","12.5"));
            assertThat(browser.request("PUT",path,Map.of("version",0,"inputs",inputs),true).status()).isEqualTo(200);
            var rename=Map.of("version",1,"name","  十月门店台账  ");
            assertThat(browser.request("PATCH",path+"/name",rename,false).status()).isEqualTo(403);
            assertThat(outsider.request("PATCH",path+"/name",rename,true).status()).isEqualTo(404);
            assertThat(browser.request("PATCH","/manyibao-accounts/"+other.id()+"/inventory/ledgers/"+id+"/name",rename,true).status()).isEqualTo(404);
            for(String invalid:List.of(" ","x".repeat(121),"不允许\n换行"))
                assertThat(browser.request("PATCH",path+"/name",Map.of("version",1,"name",invalid),true).status()).isEqualTo(400);
            var renamed=browser.request("PATCH",path+"/name",rename,true);
            assertThat(renamed.status()).isEqualTo(200);
            assertThat(renamed.body().path("name").asString()).isEqualTo("十月门店台账");
            assertThat(renamed.body().path("version").asLong()).isEqualTo(2);
            assertThat(browser.request("PATCH",path+"/name",rename,true).status()).isEqualTo(409);
            assertThat(browser.request("PUT",path,Map.of("version",1,"inputs",Map.of()),true).status()).isEqualTo(409);
            var loaded=browser.request("GET",path,null,false).body();
            assertThat(loaded.path("name").asString()).isEqualTo("十月门店台账");
            assertThat(loaded.path("rows").get(0).path("inputs").path("C").asString()).isEqualTo("12.5");
            assertThat(jdbc.queryForObject("SELECT source_json::text FROM inventory_ledgers WHERE id=?",String.class,id)).isEqualTo(source);
            assertThat(browser.request("GET",root+"/ledgers",null,false).body().path("items").get(0).path("name").asString()).isEqualTo("十月门店台账");
            assertThat(browser.request("GET",root,null,false).body().path("items").get(0).path("ledgers").get(0).path("name").asString()).isEqualTo("十月门店台账");
            var saved=browser.request("PUT",path,Map.of("version",2,"inputs",inputs),true);
            assertThat(saved.status()).isEqualTo(200);
            assertThat(saved.body().path("name").asString()).isEqualTo("十月门店台账");
        }
    }

    @Test
    void catalogAllowsOnlyBuiltinAdminEvenWhenOtherUsersHaveManagementPermissions() throws Exception {
        createAccount("catalog-manager@example.com",adminRoleId);
        createAccount("catalog-member@example.com",userRoleId);
        try (Browser anonymous=new Browser(); Browser manager=new Browser(); Browser member=new Browser(); Browser admin=new Browser()) {
            assertThat(anonymous.request("GET","/admin/catalog/tables",null,false).status()).isEqualTo(401);
            assertThat(manager.login("catalog-manager@example.com").status()).isEqualTo(200);
            assertThat(member.login("catalog-member@example.com").status()).isEqualTo(200);
            var payload=Map.of("values",Map.of("code","TEST-CATALOG","name","越权","status",""));
            for (Browser denied:List.of(manager,member)) {
                assertThat(denied.request("GET","/admin/catalog/tables",null,false).status()).isEqualTo(403);
                assertThat(denied.request("GET","/admin/catalog/recipes/010100001",null,false).status()).isEqualTo(403);
                assertThat(denied.request("PUT","/admin/catalog/recipes/010100001",Map.of("version","x","lines",List.of()),true).status()).isEqualTo(403);
                for (String table:List.of("catalog_products","catalog_materials","catalog_recipe_lines","catalog_delivery_options","catalog_supplier_materials","catalog_imports","catalog_source_rows","catalog_import_issues")) {
                    assertThat(denied.request("GET","/admin/catalog/"+table,null,false).status()).isEqualTo(403);
                }
                for (String method:List.of("POST","PUT","DELETE"))
                    assertThat(denied.request(method,"/admin/catalog/catalog_products",payload,true).status()).isEqualTo(403);
            }
            assertThat(admin.login("admin").status()).isEqualTo(200);
            assertThat(admin.request("GET","/admin/catalog/tables",null,false).body().size()).isEqualTo(5);
            assertThat(admin.request("GET","/admin/catalog/app_users",null,false).status()).isEqualTo(404);
            assertThat(admin.request("GET","/admin/catalog/catalog_products?page=0",null,false).status()).isEqualTo(400);
            assertThat(admin.request("POST","/admin/catalog/catalog_products",payload,false).status()).isEqualTo(403);
            for (String table:List.of("catalog_imports","catalog_source_rows","catalog_import_issues","catalog_ledger_materials")) {
                assertThat(admin.request("GET","/admin/catalog/"+table,null,false).status()).isEqualTo(404);
                for (String method:List.of("POST","PUT","DELETE"))
                    assertThat(admin.request(method,"/admin/catalog/"+table,payload,true).status()).isEqualTo(404);
            }
        }
    }

    @Test
    void catalogCrudPreservesCodesDecimalsAndReferencesAndRejectsStaleEdits() throws Exception {
        String product="000-CATALOG-P",material="000-CATALOG-M";
        try (Browser admin=new Browser()) {
            admin.login("admin");
            var productValues=Map.of("code",product,"name","测试商品","status","");
            var materialValues=Map.of("code",material,"name","测试物料","standard_unit","克");
            assertThat(admin.request("POST","/admin/catalog/catalog_products",Map.of("values",productValues),true).status()).isEqualTo(201);
            assertThat(admin.request("POST","/admin/catalog/catalog_products",Map.of("values",productValues),true).status()).isEqualTo(409);
            assertThat(admin.request("POST","/admin/catalog/catalog_materials",Map.of("values",materialValues),true).status()).isEqualTo(201);
            var recipeValues=Map.of("product_code",product,"material_code",material,"quantity","16.50000001");
            assertThat(admin.request("POST","/admin/catalog/catalog_recipe_lines",Map.of("values",recipeValues),true).status()).isEqualTo(201);
            var badRecipe=new java.util.HashMap<>(recipeValues);badRecipe.put("quantity","-1");
            assertThat(admin.request("POST","/admin/catalog/catalog_recipe_lines",Map.of("values",badRecipe),true).status()).isEqualTo(400);
            badRecipe.put("quantity","1");badRecipe.put("product_code","missing-catalog-product");
            assertThat(admin.request("POST","/admin/catalog/catalog_recipe_lines",Map.of("values",badRecipe),true).status()).isEqualTo(409);
            var deliveryValues=Map.of("material_code",material,"delivery_code","D-TEST","delivery_name","测试配送","specification","25.125克/袋","delivery_unit","袋","conversion_factor","25.125","conversion_unit","克");
            assertThat(admin.request("POST","/admin/catalog/catalog_delivery_options",Map.of("values",deliveryValues),true).status()).isEqualTo(201);
            assertThat(admin.request("POST","/admin/catalog/catalog_delivery_options",Map.of("values",deliveryValues),true).status()).isEqualTo(409);
            var grouped=admin.request("GET","/admin/catalog/catalog_recipe_lines?query="+product,null,false);
            assertThat(grouped.body().path("items").get(0).path("recipe_summary").asString()).contains("测试物料 × 16.50000001 克");
            var recipe=admin.request("GET","/admin/catalog/recipes/"+product,null,false).body().path("lines").get(0);
            assertThat(recipe.path("quantity").asString()).isEqualTo("16.50000001");
            var original=admin.request("GET","/admin/catalog/catalog_products?query="+product,null,false).body().path("items").get(0);
            assertThat(original.path("code").asString()).isEqualTo(product);
            assertThat(admin.request("GET","/admin/catalog/catalog_products?query="+product,null,false).raw()).doesNotContain("\"import_id\"","\"source_row\"");
            assertThat(admin.request("GET","/admin/catalog/catalog_materials?query="+material,null,false).raw()).doesNotContain("\"import_id\"","\"source_row\"");
            var key=Map.of("code",product);
            var edit=Map.of("keys",key,"version",original.path("version").asString(),"values",Map.of("name","修改后商品","status","_已下架"));
            assertThat(admin.request("PUT","/admin/catalog/catalog_products",edit,true).status()).isEqualTo(204);
            assertThat(admin.request("PUT","/admin/catalog/catalog_products",edit,true).status()).isEqualTo(409);
            assertThat(admin.request("DELETE","/admin/catalog/catalog_products",edit,true).status()).isEqualTo(409);
            var current=admin.request("GET","/admin/catalog/catalog_products?query="+product,null,false).body().path("items").get(0);
            var delete=Map.of("keys",key,"version",current.path("version").asString());
            assertThat(admin.request("DELETE","/admin/catalog/catalog_products",delete,true).status()).isEqualTo(409);
            var recipeVersion=admin.request("GET","/admin/catalog/recipes/"+product,null,false).body().path("version").asString();
            assertThat(admin.request("PUT","/admin/catalog/recipes/"+product,Map.of("version",recipeVersion,"lines",List.of()),true).status()).isEqualTo(204);
            var delivery=admin.request("GET","/admin/catalog/catalog_delivery_options?query="+material,null,false).body().path("items").get(0);
            assertThat(admin.request("GET","/admin/catalog/catalog_delivery_options?query="+material,null,false).raw()).doesNotContain("\"import_id\"","\"source_row\"","\"inventory_name\"","\"inventory_unit\"");
            assertThat(delivery.path("conversion_factor").asString()).isEqualTo("25.125");
            assertThat(delivery.path("delivery_code").asString()).isEqualTo("D-TEST");
            assertThat(delivery.path("id").isMissingNode()).isTrue();
            var deliveryEditValues=new java.util.HashMap<>(deliveryValues);deliveryEditValues.remove("delivery_code");deliveryEditValues.put("conversion_factor","26.125");
            var deliveryEdit=Map.of("keys",Map.of("delivery_code","D-TEST"),"version",delivery.path("version").asString(),"values",deliveryEditValues);
            assertThat(admin.request("PUT","/admin/catalog/catalog_delivery_options",deliveryEdit,true).status()).isEqualTo(204);
            assertThat(admin.request("PUT","/admin/catalog/catalog_delivery_options",deliveryEdit,true).status()).isEqualTo(409);
            var latestDelivery=admin.request("GET","/admin/catalog/catalog_delivery_options?query=D-TEST",null,false).body().path("items").get(0);
            assertThat(latestDelivery.path("conversion_factor").asString()).isEqualTo("26.125");
            assertThat(admin.request("DELETE","/admin/catalog/catalog_delivery_options",Map.of("keys",Map.of("delivery_code","D-TEST"),"version",latestDelivery.path("version").asString()),true).status()).isEqualTo(204);
            assertThat(admin.request("DELETE","/admin/catalog/catalog_products",delete,true).status()).isEqualTo(204);
            var m=admin.request("GET","/admin/catalog/catalog_materials?query="+material,null,false).body().path("items").get(0);
            assertThat(admin.request("DELETE","/admin/catalog/catalog_materials",Map.of("keys",Map.of("code",material),"version",m.path("version").asString()),true).status()).isEqualTo(204);
            var ledgerValues=Map.of("manyibao_material_id","000-CATALOG-L","material_name","测试台账物料","supplier_name","测试供应商","contact_phone","010-12345678","storage_condition","冷冻");
            var invalidStorage=new java.util.HashMap<>(ledgerValues);invalidStorage.put("storage_condition","冷藏");
            assertThat(admin.request("POST","/admin/catalog/catalog_supplier_materials",Map.of("values",invalidStorage),true).status()).isEqualTo(400);
            invalidStorage.put("storage_condition","");
            assertThat(admin.request("POST","/admin/catalog/catalog_supplier_materials",Map.of("values",invalidStorage),true).status()).isEqualTo(400);
            assertThat(admin.request("POST","/admin/catalog/catalog_supplier_materials",Map.of("values",ledgerValues),true).status()).isEqualTo(201);
            var l=admin.request("GET","/admin/catalog/catalog_supplier_materials?query=000-CATALOG-L",null,false).body().path("items").get(0);
            assertThat(l.path("contact_phone").asString()).isEqualTo("010-12345678");
            var ledgerEdit=new java.util.HashMap<>(ledgerValues);ledgerEdit.remove("manyibao_material_id");ledgerEdit.put("storage_condition","冷藏");
            var ledgerKey=Map.of("manyibao_material_id","000-CATALOG-L");
            assertThat(admin.request("PUT","/admin/catalog/catalog_supplier_materials",Map.of("keys",ledgerKey,"version",l.path("version").asString(),"values",ledgerEdit),true).status()).isEqualTo(400);
            ledgerEdit.put("storage_condition","常温");
            assertThat(admin.request("PUT","/admin/catalog/catalog_supplier_materials",Map.of("keys",ledgerKey,"version",l.path("version").asString(),"values",ledgerEdit),true).status()).isEqualTo(204);
            var latestLedger=admin.request("GET","/admin/catalog/catalog_supplier_materials?query=000-CATALOG-L",null,false).body().path("items").get(0);
            assertThat(latestLedger.path("storage_condition").asString()).isEqualTo("常温");
            assertThat(admin.request("DELETE","/admin/catalog/catalog_supplier_materials",Map.of("keys",ledgerKey,"version",latestLedger.path("version").asString()),true).status()).isEqualTo(204);
        }
    }

    @Test
    void catalogRecipeEditorDerivesStatusAndRejectsStaleOrInvalidWholeRecipeWrites() throws Exception {
        String code="000-CATALOG-BULK";
        try(Browser admin=new Browser()) {
            admin.login("admin");
            assertThat(admin.request("POST","/admin/catalog/catalog_products",Map.of("values",Map.of("code",code,"name","整份配方测试","status","")),true).status()).isEqualTo(201);
            var product=admin.request("GET","/admin/catalog/catalog_products?query="+code,null,false).body().path("items").get(0);
            assertThat(product.path("status").asString()).isEqualTo("未记录");
            var before=admin.request("GET","/admin/catalog/recipes/"+code,null,false).body();
            var lines=List.of(Map.of("materialCode","11003","quantity","1"),Map.of("materialCode","21004","quantity","16.5"));
            assertThat(admin.request("PUT","/admin/catalog/recipes/"+code,Map.of("version",before.path("version").asString(),"lines",lines),false).status()).isEqualTo(403);
            assertThat(admin.request("PUT","/admin/catalog/recipes/"+code,Map.of("version",before.path("version").asString(),"lines",lines),true).status()).isEqualTo(204);
            product=admin.request("GET","/admin/catalog/catalog_products?query="+code,null,false).body().path("items").get(0);
            assertThat(product.path("status").asString()).isEqualTo("已记录");
            assertThat(product.path("recipe_line_count").asString()).isEqualTo("2");
            assertThat(product.path("recipe_summary").asString()).contains("腿肉 × 1 片","沙拉酱（香甜味） × 16.5 克");
            assertThat(admin.request("PUT","/admin/catalog/recipes/"+code,Map.of("version",before.path("version").asString(),"lines",List.of()),true).status()).isEqualTo(409);
            var current=admin.request("GET","/admin/catalog/recipes/"+code,null,false).body();
            var invalid=List.of(Map.of("materialCode","unknown-material","quantity","1"));
            assertThat(admin.request("PUT","/admin/catalog/recipes/"+code,Map.of("version",current.path("version").asString(),"lines",invalid),true).status()).isEqualTo(409);
            var still=admin.request("GET","/admin/catalog/recipes/"+code,null,false).body();
            assertThat(still.path("lines").toString()).isEqualTo(current.path("lines").toString());
            assertThat(still.path("version").asString()).isEqualTo(current.path("version").asString());
            var edited=List.of(Map.of("id",current.path("lines").get(0).path("id").asString(),"materialCode","11003","quantity","2.25"));
            assertThat(admin.request("PUT","/admin/catalog/recipes/"+code,Map.of("version",current.path("version").asString(),"lines",edited),true).status()).isEqualTo(204);
            var changed=admin.request("GET","/admin/catalog/recipes/"+code,null,false).body();
            assertThat(changed.path("lines").get(0).path("id").asString()).isEqualTo(current.path("lines").get(0).path("id").asString());
            assertThat(changed.path("lines").get(0).path("quantity").asString()).isEqualTo("2.25");
            assertThat(admin.request("PUT","/admin/catalog/catalog_products",Map.of("keys",Map.of("code",code),"version",product.path("version").asString(),"values",Map.of("name","整份配方测试","status","未记录")),true).status()).isEqualTo(400);
            assertThat(admin.request("PUT","/admin/catalog/recipes/"+code,Map.of("version",changed.path("version").asString(),"lines",List.of()),true).status()).isEqualTo(204);
            assertThat(admin.request("GET","/admin/catalog/catalog_products?query="+code,null,false).body().path("items").get(0).path("status").asString()).isEqualTo("未记录");
        }
    }

    private void configureInventoryGateway() {
        when(inventoryGateway.recent(any(),anyString())).thenAnswer(call -> List.of(inventorySummary(((com.wallace.whocool.entity.ManyibaoAccount)call.getArgument(0)).username())));
        when(inventoryGateway.detail(any(),anyString(),eq("900"))).thenAnswer(call -> {
            var account=(com.wallace.whocool.entity.ManyibaoAccount)call.getArgument(0);
            return new InventoryModels.Snapshot(inventorySummary(account.username()),List.of(new InventoryModels.Material(0,"M1","鸡肉","千克",
                new BigDecimal(account.username().equals("store-a")?"100":"200"),null,null,null)));
        });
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
