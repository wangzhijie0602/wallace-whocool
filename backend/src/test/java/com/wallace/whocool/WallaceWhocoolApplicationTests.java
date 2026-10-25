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

/** Real HTTP + PostgreSQL tests. A unique schema is created and removed for this class only. */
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
        properties.add("app.bootstrap-admin.password", () -> "");
        properties.add("server.servlet.session.cookie.secure", () -> false);
    }

    @BeforeEach
    void resetOnlyTheIsolatedSchema() {
        jdbc.update("DELETE FROM spring_session");
        jdbc.update("DELETE FROM app_user_roles");
        jdbc.update("DELETE FROM app_users");
        jdbc.update("DELETE FROM app_role_permissions");
        jdbc.update("""
            INSERT INTO app_role_permissions (role_id, permission_id)
            SELECT r.id, p.id FROM app_roles r CROSS JOIN app_permissions p WHERE r.code = 'ADMIN'
            """);
        adminRoleId = access.findRoleByCode("ADMIN").id();
        userRoleId = access.findRoleByCode("USER").id();
        adminId = createAccount("admin_test", adminRoleId);
    }

    @AfterAll
    void removeOnlyTheGeneratedSchema() {
        if (!SCHEMA.matches("auth_it_[a-f0-9]{32}")) throw new IllegalStateException("Unexpected schema name");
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
            assertThat(browser.login("ADMIN_TEST").status()).isEqualTo(200);
            assertThat(browser.sessionCookie()).isNotEqualTo(anonymousSession);
            assertThat(browser.request("GET", "/auth/me", null, false).body().path("username").asString()).isEqualTo("admin_test");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM spring_session WHERE principal_name = 'admin_test'", Long.class)).isEqualTo(1L);
            assertThat(browser.request("POST", "/auth/logout", null, true).status()).isEqualTo(204);
            assertThat(browser.request("GET", "/auth/me", null, false).status()).isEqualTo(401);
        }
    }

    @Test
    void unsafeRequestsRequireCsrfIncludingLoginRegistrationAndLogout() throws Exception {
        try (Browser browser = new Browser()) {
            assertThat(browser.request("POST", "/auth/login", Map.of("account", "admin_test", "password", PASSWORD), false).status()).isEqualTo(403);
            assertThat(browser.request("POST", "/auth/register", Map.of("email", "csrf@example.com", "password", PASSWORD, "displayName", "测试用户"), false).status()).isEqualTo(403);
            assertThat(browser.login("admin_test").status()).isEqualTo(200);
            assertThat(browser.request("POST", "/auth/logout", null, false).status()).isEqualTo(403);
            assertThat(browser.request("GET", "/auth/me", null, false).status()).isEqualTo(200);
        }
    }

    @Test
    void unknownAccountAndWrongPasswordReturnTheSameError() throws Exception {
        try (Browser browser = new Browser()) {
            Response wrong = browser.request("POST", "/auth/login", Map.of("account", "admin_test", "password", "wrong-password"), true);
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
            admin.login("admin_test");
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
            admin.login("admin_test");
            assertThat(admin.request("PATCH", "/admin/users/" + userId + "/status", Map.of("enabled", false), true).status()).isEqualTo(200);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM spring_session WHERE principal_name = 'disable@example.com'", Long.class)).isZero();
            assertThat(member.login("disable@example.com").status()).isEqualTo(401);
            assertThat(admin.request("PATCH", "/admin/users/" + userId + "/status", Map.of("enabled", true), true).status()).isEqualTo(200);
            assertThat(member.request("GET", "/auth/me", null, false).status()).isEqualTo(401);
            assertThat(member.login("disable@example.com").status()).isEqualTo(200);
        }
    }

    @Test
    void lastAdministratorAndBuiltinAdminPermissionsAreProtected() throws Exception {
        try (Browser admin = new Browser()) {
            admin.login("admin_test");
            assertThat(admin.request("PATCH", "/admin/users/" + adminId + "/status", Map.of("enabled", false), true).body().path("code").asString()).isEqualTo("LAST_ADMIN");
            assertThat(admin.request("PUT", "/admin/users/" + adminId + "/roles", Map.of("roleIds", List.of(userRoleId)), true).status()).isEqualTo(409);
            assertThat(admin.request("PUT", "/admin/roles/" + adminRoleId + "/permissions", Map.of("permissionIds", List.of()), true).status()).isEqualTo(409);
            assertThat(users.findById(adminId).enabled()).isTrue();
        }
    }

    @Test
    void roleGrantsAreAppliedAndRevokedWithoutLoggingInAgain() throws Exception {
        createAccount("grants@example.com", userRoleId);
        long readId = access.findPermissions().stream().filter(p -> p.code().equals("users:read")).findFirst().orElseThrow().id();
        try (Browser member = new Browser(); Browser admin = new Browser()) {
            member.login("grants@example.com");
            admin.login("admin_test");
            assertThat(admin.request("PUT", "/admin/roles/" + userRoleId + "/permissions", Map.of("permissionIds", List.of(readId)), true).status()).isEqualTo(200);
            assertThat(member.request("GET", "/admin/users", null, false).status()).isEqualTo(200);
            assertThat(member.request("PATCH", "/admin/users/" + adminId + "/status", Map.of("enabled", false), true).status()).isEqualTo(403);
            admin.request("PUT", "/admin/roles/" + userRoleId + "/permissions", Map.of("permissionIds", List.of()), true);
            assertThat(member.request("GET", "/admin/users", null, false).status()).isEqualTo(403);
        }
    }

    @Test
    void validationAndUnknownGrantsDoNotPartiallyModifyData() throws Exception {
        try (Browser admin = new Browser()) {
            admin.login("admin_test");
            assertThat(admin.request("GET", "/admin/users?page=0&size=1000", null, false).status()).isEqualTo(400);
            assertThat(admin.request("PUT", "/admin/users/" + adminId + "/roles", Map.of("roleIds", List.of(999999)), true).status()).isEqualTo(400);
            assertThat(admin.request("PUT", "/admin/roles/" + userRoleId + "/permissions", Map.of("permissionIds", List.of(999999)), true).status()).isEqualTo(400);
            assertThat(access.findUserRoles(adminId)).extracting(role -> role.code()).containsExactly("ADMIN");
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
    void simultaneousAdminDisablesCannotRemoveEveryEnabledAdministrator() throws Exception {
        long otherId = createAccount("other_admin", adminRoleId);
        var start = new CountDownLatch(1);
        var first = CompletableFuture.supplyAsync(() -> disableAfter(start, adminId));
        var second = CompletableFuture.supplyAsync(() -> disableAfter(start, otherId));
        start.countDown();
        assertThat(List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS)))
                .containsExactlyInAnyOrder("OK", "LAST_ADMIN");
        assertThat(users.countOtherEnabledAdmins(-1)).isEqualTo(1L);
    }

    @Test
    void adminBootstrapIsIdempotentAndNeverPromotesAPublicAccount() {
        var bootstrap = new AdminBootstrap(users, access, passwords, transactions, "fresh_admin", PASSWORD, "admin");
        bootstrap.run(new DefaultApplicationArguments());
        var created = users.findByUsername("fresh_admin");
        assertThat(access.findUserRoles(created.id())).extracting(role -> role.code()).containsExactly("ADMIN");
        bootstrap.run(new DefaultApplicationArguments());
        assertThat(users.findByUsername("fresh_admin").passwordHash()).isEqualTo(created.passwordHash());

        long memberId = createAccount("existing_user", userRoleId);
        var conflicting = new AdminBootstrap(users, access, passwords, transactions, "existing_user", PASSWORD, "admin");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> conflicting.run(new DefaultApplicationArguments()))
                .isInstanceOf(IllegalStateException.class);
        assertThat(access.findUserRoles(memberId)).extracting(role -> role.code()).containsExactly("USER");
    }

    private String disableAfter(CountDownLatch start, long userId) {
        try {
            if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Concurrent test did not start");
            administration.updateStatus(userId, false);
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
