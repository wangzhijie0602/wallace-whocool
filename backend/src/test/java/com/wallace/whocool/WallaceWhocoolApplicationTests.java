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
import org.springframework.dao.DataAccessException;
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
import com.wallace.whocool.mapper.AiConversationMapper.Scope;
import com.wallace.whocool.service.AiUsageService;
import com.wallace.whocool.service.AiSettingsService;
import com.wallace.whocool.vo.AiSettings;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import com.wallace.whocool.service.BackgroundTaskService;
import com.wallace.whocool.service.BackgroundTaskService.Kind;
import com.wallace.whocool.service.InventoryGateway;
import com.wallace.whocool.service.ManyibaoPasswordCipher;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.vo.InventoryModels;
import com.wallace.whocool.vo.AiHistory;
import com.wallace.whocool.vo.AnalysisReport;
import com.wallace.whocool.service.AiConversationService;
import com.wallace.whocool.vo.ScheduleModels;
import com.wallace.whocool.vo.SalesModels;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import com.wallace.whocool.service.AnalysisService;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/** PostgreSQL 仍只运行在自己的随机 schema。 */
@EnabledIfEnvironmentVariable(named = "TEST_DATABASE_URL", matches = "jdbc:postgresql:.*")
class WallaceWhocoolApplicationTests extends ApplicationContracts {
    private static final String SCHEMA = "auth_it_" + UUID.randomUUID().toString().replace("-", "");

    @DynamicPropertySource
    static void postgresProperties(DynamicPropertyRegistry properties) {
        String url = System.getenv("TEST_DATABASE_URL");
        // 测试连接和 Flyway 使用同一个随机 schema，避免碰触现有表。
        String separator = url.contains("?") ? "&" : "?";
        properties.add("spring.datasource.url", () -> url + separator + "currentSchema=" + SCHEMA);
        properties.add("spring.datasource.username", () -> System.getenv("TEST_DATABASE_USERNAME"));
        properties.add("spring.datasource.password", () -> System.getenv("TEST_DATABASE_PASSWORD"));
        // 默认应用仅加载 MySQL，历史回归需要 PostgreSQL 驱动并由 Flyway 创建随机模式。
        properties.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        properties.add("spring.flyway.locations", () -> "classpath:db/migration");
        properties.add("spring.flyway.create-schemas", () -> true);
        properties.add("spring.flyway.default-schema", () -> SCHEMA);
        properties.add("spring.flyway.schemas", () -> SCHEMA);
    }

    @Override
    void resetTables() {
        // 在任何清理操作之前核对连接实际 schema；绝不允许回落到业务 public。
        assertThat(jdbc.queryForObject("SELECT current_schema()", String.class)).isEqualTo(SCHEMA);
        jdbc.update("DELETE FROM spring_session");
        jdbc.update("DELETE FROM app_user_roles");
        jdbc.execute("TRUNCATE ai_settings");
        jdbc.execute("TRUNCATE app_users CASCADE");
        jdbc.execute("TRUNCATE manyibao_business_cache");
    }

    @AfterAll
    void removeOnlyTheGeneratedSchema() {
        if (!SCHEMA.matches("auth_it_[a-f0-9]{32}")) {
            throw new IllegalStateException("数据库模式名称不符合预期");
        }
        assertThat(jdbc.queryForObject("SELECT current_schema()", String.class)).isEqualTo(SCHEMA);
        jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
    }

}

/** 两种数据库共用相同的 HTTP、并发和权限断言。建库与清理由具体测试入口独立负责。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
abstract class ApplicationContracts {
    abstract void resetTables();

    boolean hasLegacyCache() {
        return jdbc.queryForObject("SELECT to_regclass('manyibao_response_cache')", String.class) != null;
    }

    boolean mysql() {
        return false;
    }

    private static final String PASSWORD = "Integration-password-42!";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    // 两种数据库都取出完整原文再检查小数。MySQL JSON_EXTRACT 会先将长小数转成双精度。
    private static final JsonMapper PRECISE_JSON = JsonMapper.builder()
            .enable(tools.jackson.databind.cfg.JsonNodeFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .disable(tools.jackson.databind.cfg.JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
            .build();

    @LocalServerPort private int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired private AiUsageService aiUsage;
    @Autowired private AiSettingsService aiSettings;
    @Autowired private com.wallace.whocool.mapper.ManyibaoBusinessCacheMapper businessCacheMapper;
    @Autowired private BackgroundTaskService tasks;
    @Autowired private io.micrometer.core.instrument.MeterRegistry meters;
    @Autowired private org.springframework.context.ApplicationContext context;
    @Autowired private UserMapper users;
    @Autowired private AccessMapper access;
    @Autowired private PasswordEncoder passwords;
    @Autowired private UserAdministrationService administration;
    @Autowired private TransactionTemplate transactions;
    @Autowired private ManyibaoAccountMapper businessAccounts;
    @Autowired private ManyibaoPasswordCipher businessCipher;
    @Autowired private com.wallace.whocool.mapper.DemandMapper demandDocuments;
    @Autowired private com.wallace.whocool.service.DemandSupplierService demandSuppliers;
    @Autowired private com.wallace.whocool.service.InventoryService inventories;
    @Autowired private com.wallace.whocool.service.MaterialPriceService materialPrices;
    @Autowired private AiConversationService conversations;
    @MockitoSpyBean private AnalysisService analysisService;
    @MockitoBean private InventoryGateway inventoryGateway;
    @MockitoBean private com.wallace.whocool.service.DemandGateway demandGateway;
    @MockitoBean private com.wallace.whocool.service.ScrapGateway scrapGateway;
    @MockitoBean private com.wallace.whocool.service.ManyibaoClient salesClient;
    private long adminId;
    private long userRoleId;
    private long adminRoleId;

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry properties) {
        properties.add("MANYIBAO_ENCRYPTION_KEY", () -> java.util.Base64.getEncoder().encodeToString(new byte[32]));
        properties.add("app.manyibao.proxy.api-url", () ->
                "https://dps.kdlapi.com/api/getdps/?num=1&format=json&secret_id=test&signature=test");
        // 集成测试不读取部署密钥，模型协议另由回环接收器验证。
        properties.add("app.analysis.api-key", () -> "");
        properties.add("app.background-tasks.workers", () -> 4);
        properties.add("app.background-tasks.max-active", () -> 7);
        properties.add("server.servlet.session.cookie.secure", () -> false);
    }

    @BeforeEach
    void resetOnlyTheIsolatedSchema() {
        when(salesClient.cacheIdentity(any(),anyString(),anyString())).thenAnswer(call -> {
            com.wallace.whocool.entity.ManyibaoAccount binding=call.getArgument(0);
            return new com.wallace.whocool.service.ManyibaoClient.CacheIdentity(Long.toString(binding.id()),call.getArgument(2));
        });
        resetTables();
        assertThat(access.findRolePermissions(access.findRoleByCode("SUPER_ADMIN").id())).isEmpty();

        jdbc.update("DELETE FROM app_roles WHERE code NOT IN ('ADMIN', 'SUPER_ADMIN', 'USER')");
        jdbc.update("INSERT INTO app_roles (code, name) VALUES ('ADMIN', '管理员'), ('USER', '普通用户') "
                + (mysql() ? "ON DUPLICATE KEY UPDATE code=code" : "ON CONFLICT (code) DO NOTHING"));
        jdbc.update("DELETE FROM app_role_permissions");
        jdbc.update("""
            INSERT INTO app_role_permissions (role_id, permission_id)
            SELECT r.id, p.id FROM app_roles r CROSS JOIN app_permissions p
            WHERE (r.code = 'ADMIN' AND p.code = 'users:manage')
               OR (r.code IN ('ADMIN', 'USER') AND p.code LIKE '%:access')
            """);
        adminRoleId = access.findRoleByCode("ADMIN").id();
        userRoleId = access.findRoleByCode("USER").id();
        jdbc.update("DELETE FROM app_role_delegations");
        adminId = createAccount("admin", access.findRoleByCode("SUPER_ADMIN").id());
    }

    @Test
    void backgroundWorkersRunAcrossAccountsAndRenewOnlyTheirOwnLeases() throws Exception {
        long owner = createAccount("queue-owner", userRoleId);
        long first = queueAccount(owner, "first");
        long second = queueAccount(owner, "second");
        long third = queueAccount(owner, "third");
        var entered = new CountDownLatch(2);
        var release = new CountDownLatch(1);
        when(inventoryGateway.recent(any(), anyString())).thenAnswer(call -> {
            entered.countDown();
            if (!release.await(mysql() ? 120 : 20, TimeUnit.SECONDS)) throw new IllegalStateException("等待放行超时");
            return List.of();
        });
        var order = new java.util.concurrent.CopyOnWriteArrayList<Integer>();
        when(inventoryGateway.page(any(), anyString(), anyInt())).thenAnswer(call -> {
            int page = call.getArgument(2);
            order.add(page);
            if (page == 2) throw new ApiException(org.springframework.http.HttpStatus.BAD_GATEWAY, "TEST", "模拟失败");
            return new com.wallace.whocool.vo.PageView<>(List.of(), 0, page, 10);
        });
        try {
            UUID running = tasks.submit(owner, first, Kind.INVENTORY_SYNC, null).taskId();
            tasks.submit(owner, second, Kind.INVENTORY_SYNC, null);
            assertThat(entered.await(mysql() ? 40 : 5, TimeUnit.SECONDS)).isTrue();
            assertThat(tasks.submit(owner, first, Kind.INVENTORY_SYNC, null).taskId()).isEqualTo(running);
            tasks.submit(owner, first, Kind.INVENTORY_PAGE, 2);
            tasks.submit(owner, first, Kind.INVENTORY_PAGE, 3);
            UUID fast = tasks.submit(owner, third, Kind.INVENTORY_PAGE, 1).taskId();
            await().atMost(Duration.ofSeconds(mysql() ? 40 : 5)).until(() -> "SUCCEEDED".equals(taskStatus(fast)));
            assertThat(order).containsExactly(1);
            assertThat(jdbc.update("UPDATE background_tasks SET lease_until=now()+interval '1 minute' WHERE status='RUNNING'"))
                .isEqualTo(2);
            // 模拟其他进程已中断的任务，不能随本实例的两个任务一起续租。
            UUID abandoned = UUID.randomUUID();
            jdbc.update("""
                INSERT INTO background_tasks(id,owner_id,account_id,kind,request,status,lease_until)
                VALUES (?,?,?,'INVENTORY_SYNC','null','RUNNING',now()-interval '1 minute')
                """, abandoned, owner, third);
            org.springframework.test.util.ReflectionTestUtils.invokeMethod(tasks, "maintainLeases");
            assertThat(taskStatus(abandoned)).isEqualTo("FAILED");
            assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM background_tasks WHERE status='RUNNING' AND lease_until>now()+interval '2 minutes'
                """, Integer.class)).isEqualTo(2);
        } finally {
            release.countDown();
            awaitQueueIdle();
        }
        assertThat(order).containsExactly(1, 2, 3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM background_tasks WHERE status='SUCCEEDED'", Integer.class))
            .isEqualTo(4);
    }

    @Test
    void backgroundWorkersDrainQueuedTasksAfterSaturation() throws Exception {
        long owner = createAccount("saturation-owner", userRoleId);
        var entered = new CountDownLatch(4);
        var release = new CountDownLatch(1);
        when(inventoryGateway.recent(any(), anyString())).thenAnswer(call -> {
            entered.countDown();
            if (!release.await(mysql() ? 120 : 20, TimeUnit.SECONDS)) throw new IllegalStateException("等待放行超时");
            return List.of();
        });
        try {
            long first = queueAccount(owner, "store0");
            var accepted = tasks.submit(owner, first, Kind.INVENTORY_SYNC, null);
            for (int i = 1; i < 7; i++) tasks.submit(owner, queueAccount(owner, "store" + i), Kind.INVENTORY_SYNC, null);
            assertThat(entered.await(mysql() ? 40 : 5, TimeUnit.SECONDS)).isTrue();
            assertThat(tasks.submit(owner, first, Kind.INVENTORY_SYNC, null)).isEqualTo(accepted);
            long extra = queueAccount(owner, "store7");
            double rejected = meters.get("background.tasks.rejected").counter().count();
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> tasks.submit(owner, extra, Kind.INVENTORY_SYNC, null))
                .isInstanceOfSatisfying(ApiException.class, failure -> {
                    assertThat(failure.status().value()).isEqualTo(429);
                    assertThat(failure.code()).isEqualTo("BACKGROUND_CAPACITY_FULL");
                });
            org.springframework.test.util.ReflectionTestUtils.invokeMethod(context.getBean("backgroundTaskMetrics"), "sample");
            assertThat(meters.get("background.tasks.rejected").counter().count()).isEqualTo(rejected + 1);
            assertThat(meters.get("background.workers.active").gauge().value()).isEqualTo(4);
            assertThat(meters.get("background.tasks.running").gauge().value()).isEqualTo(4);
            assertThat(meters.get("background.tasks.queued").gauge().value()).isEqualTo(3);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM background_tasks WHERE status='QUEUED'", Integer.class))
                .isEqualTo(3);
        } finally {
            release.countDown();
            awaitQueueIdle();
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM background_tasks WHERE status='SUCCEEDED'", Integer.class))
            .isEqualTo(7);
        verify(inventoryGateway, times(7)).recent(any(), anyString());
    }

    @Test
    void backgroundConcurrentSubmissionsCompeteForLastSlot() throws Exception {
        long owner = createAccount("capacity-owner", userRoleId);
        long first = queueAccount(owner, "left");
        long second = queueAccount(owner, "right");
        var release = new CountDownLatch(1);
        when(inventoryGateway.recent(any(), anyString())).thenAnswer(call -> {
            if (!release.await(mysql() ? 120 : 20, TimeUnit.SECONDS)) throw new IllegalStateException("等待放行超时");
            return List.of();
        });
        try {
            for (int i = 0; i < 6; i++) tasks.submit(owner, queueAccount(owner, "busy" + i), Kind.INVENTORY_SYNC, null);
            var start = new CountDownLatch(1);
            var left = CompletableFuture.supplyAsync(() -> submitAfter(start, owner, first));
            var right = CompletableFuture.supplyAsync(() -> submitAfter(start, owner, second));
            start.countDown();
            assertThat(List.of(left.get(mysql() ? 40 : 5, TimeUnit.SECONDS), right.get(mysql() ? 40 : 5, TimeUnit.SECONDS)))
                .containsExactlyInAnyOrder("accepted", "BACKGROUND_CAPACITY_FULL");
        } finally {
            release.countDown();
            awaitQueueIdle();
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM background_tasks", Integer.class)).isEqualTo(7);
        tasks.submit(owner, first, Kind.INVENTORY_SYNC, null);
        awaitQueueIdle();
        verify(inventoryGateway, times(8)).recent(any(), anyString());
    }

    private String submitAfter(CountDownLatch start, long owner, long account) {
        try {
            start.await();
            tasks.submit(owner, account, Kind.INVENTORY_SYNC, null);
            return "accepted";
        } catch (ApiException failure) {
            return failure.code();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    @Test
    void backgroundRecoveryRejectsLateInventoryWrites() throws Exception {
        long owner = createAccount("lease-owner", userRoleId);
        long account = queueAccount(owner, "lease-store");
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        when(inventoryGateway.recent(any(), anyString())).thenAnswer(call -> {
            if (calls.incrementAndGet() == 1) {
                entered.countDown();
                if (!release.await(mysql() ? 120 : 20, TimeUnit.SECONDS)) throw new IllegalStateException("等待旧执行者超时");
                return List.of(new InventoryModels.Summary("900", "101", "过期数据", "ORG",
                    LocalDate.of(2026, 9, 30), "INV900", ""));
            }
            return List.of();
        });
        UUID id = tasks.submit(owner, account, Kind.INVENTORY_SYNC, null).taskId();
        try {
            assertThat(entered.await(mysql() ? 40 : 5, TimeUnit.SECONDS)).isTrue();
            jdbc.update("UPDATE background_tasks SET lease_until=now()-interval '1 minute' WHERE id=?", id);
            org.springframework.test.util.ReflectionTestUtils.invokeMethod(tasks, "maintainLeases");
            await().atMost(Duration.ofSeconds(mysql() ? 40 : 5)).until(() -> "SUCCEEDED".equals(taskStatus(id)));
        } finally {
            release.countDown();
            await().atMost(Duration.ofSeconds(mysql() ? 40 : 5)).until(() -> meters.get("background.workers.active").gauge().value() == 0);
        }
        assertThat(calls.get()).isEqualTo(2);
        assertThat(taskStatus(id)).isEqualTo("SUCCEEDED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM inventory_documents WHERE account_id=?", Integer.class, account))
            .isZero();
    }

    @Test
    void backgroundRecoveryStopsAfterOneRetryAndDoesNotReplayHistory() {
        long owner = createAccount("expired-owner", userRoleId);
        for (Kind kind : List.of(Kind.INVENTORY_PAGE, Kind.SALES, Kind.DEMAND_SUMMARY, Kind.MARINADE, Kind.SCRAP_SUMMARY)) {
            long account = queueAccount(owner, "expired" + kind.ordinal());
            jdbc.update("""
                INSERT INTO background_tasks(id,owner_id,account_id,kind,request,status,lease_until,execution_token,recovered)
                VALUES (?,?,?,?,'null','RUNNING',now()-interval '1 minute',?,?)
                """, UUID.randomUUID(), owner, account, kind.name(), UUID.randomUUID(), kind == Kind.INVENTORY_PAGE);
        }
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(tasks, "maintainLeases");
        assertThat(jdbc.queryForObject("""
            SELECT count(*) FROM background_tasks WHERE status='FAILED' AND error_code='BACKGROUND_TASK_INTERRUPTED'
            """, Integer.class)).isEqualTo(5);
        verifyNoInteractions(inventoryGateway, salesClient, demandGateway, scrapGateway);
    }

    private long queueAccount(long owner, String name) {
        return businessAccounts.create(owner, name, businessCipher.encrypt(owner, name, "mock-secret"), name).id();
    }

    private String taskStatus(UUID id) {
        return jdbc.queryForObject("SELECT status FROM background_tasks WHERE id=?", String.class, id);
    }

    private void awaitQueueIdle() {
        await().atMost(Duration.ofSeconds(mysql() ? 40 : 5)).until(() -> jdbc.queryForObject(
            "SELECT count(*) FROM background_tasks WHERE status IN ('QUEUED','RUNNING')", Integer.class) == 0);
    }

    @Test
    void backgroundInventoryContinuesAfterConnectionClosesAndNotifiesOnlyItsOwner() throws Exception {
        long ownerId = createAccount("background-owner", userRoleId);
        createAccount("background-stranger", userRoleId);
        var account = businessAccounts.create(ownerId, "background-store",
            businessCipher.encrypt(ownerId, "background-store", "mock-secret"), "后台任务门店");
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(inventoryGateway.recent(any(), anyString())).thenAnswer(call -> {
            entered.countDown();
            if (!release.await(mysql() ? 120 : 15, TimeUnit.SECONDS)) throw new IllegalStateException("等待测试放行任务超时");
            return List.of();
        });
        String taskId;
        try (Browser listener = new Browser()) {
            try (Browser owner = new Browser()) {
                assertThat(owner.login("background-owner").status()).isEqualTo(200);
                String path = "/manyibao-accounts/" + account.id() + "/inventory/sync";
                var accepted = owner.request("POST", path, null, true, true);
                assertThat(accepted.status()).isEqualTo(202);
                taskId = accepted.body().path("taskId").asString();
                assertThat(entered.await(mysql() ? 40 : 5, TimeUnit.SECONDS)).isTrue();
                assertThat(owner.request("POST", path, null, true, true).body().path("taskId").asString()).isEqualTo(taskId);
                assertThat(owner.request("GET", "/background-tasks/" + taskId + "/result", null, false).status()).isEqualTo(202);
            }
            assertThat(listener.login("background-owner").status()).isEqualTo(200);
            var stream = listener.backgroundEvents();
            try (var reader = new java.io.BufferedReader(new java.io.InputStreamReader(
                    stream.body(), java.nio.charset.StandardCharsets.UTF_8))) {
                assertThat(stream.statusCode()).isEqualTo(200);
                assertThat(stream.headers().firstValue("Content-Type").orElse("")).startsWith("text/event-stream");
                assertThat(nextBackgroundEvent(reader)).isTrue();
                release.countDown();
                assertThat(nextBackgroundEvent(reader)).isTrue();
            }
        } finally {
            release.countDown();
        }
        try (Browser owner = new Browser(); Browser stranger = new Browser()) {
            assertThat(owner.login("background-owner").status()).isEqualTo(200);
            assertThat(stranger.login("background-stranger").status()).isEqualTo(200);
            String resultPath = "/background-tasks/" + taskId + "/result";
            Response result = owner.request("GET", resultPath, null, false);
            for (int attempt = 0; result.status() == 202 && attempt < 30; attempt++) {
                Thread.sleep(100);
                result = owner.request("GET", resultPath, null, false);
            }
            assertThat(result.status()).isEqualTo(200);
            assertThat(result.raw()).isEqualTo("[]");
            verify(inventoryGateway, times(1)).recent(any(), anyString());
            assertThat(stranger.request("GET", resultPath, null, false).status()).isEqualTo(404);
            assertThat(stranger.request("GET", "/background-tasks", null, false).body().size()).isZero();
            stranger.request("POST", "/background-tasks/" + taskId + "/read", null, true);
            var notice = owner.request("GET", "/background-tasks", null, false).body().get(0);
            assertThat(notice.path("status").asString()).isEqualTo("SUCCEEDED");
            assertThat(notice.path("unread").asBoolean()).isTrue();

            when(inventoryGateway.page(any(), anyString(), eq(1)))
                    .thenReturn(new com.wallace.whocool.vo.PageView<>(List.of(), 0, 1, 10));
            var pageAccepted = owner.request("POST", "/manyibao-accounts/" + account.id() + "/inventory/query",
                    null, true, true);
            assertThat(pageAccepted.status()).isEqualTo(202);
            String pageResultPath = "/background-tasks/" + pageAccepted.body().path("taskId").asString() + "/result";
            Response pageResult = owner.request("GET", pageResultPath, null, false);
            for (int attempt = 0; pageResult.status() == 202 && attempt < 40; attempt++) {
                Thread.sleep(100);
                pageResult = owner.request("GET", pageResultPath, null, false);
            }
            assertThat(pageResult.status()).isEqualTo(200);
            assertThat(pageResult.body().path("items").size()).isZero();
            var notices = owner.request("GET", "/background-tasks", null, false).body();
            assertThat(notices.size()).isEqualTo(1);
            assertThat(notices.get(0).path("kind").asString()).isEqualTo("INVENTORY_SYNC");

            long permissionId = jdbc.queryForObject(
                    "SELECT id FROM app_permissions WHERE code='inventory:access'", Long.class);
            jdbc.update("DELETE FROM app_role_permissions WHERE role_id=? AND permission_id=?",
                    userRoleId, permissionId);
            assertThat(owner.request("GET", "/background-tasks", null, false).body().size()).isZero();
            assertThat(owner.request("GET", resultPath, null, false).status()).isEqualTo(403);
            String readPath = "/background-tasks/" + taskId + "/read";
            assertThat(owner.request("POST", readPath, null, true).status()).isEqualTo(204);
            jdbc.update("INSERT INTO app_role_permissions (role_id, permission_id) VALUES (?, ?)",
                    userRoleId, permissionId);
            assertThat(owner.request("GET", "/background-tasks", null, false).body().get(0).path("unread").asBoolean())
                    .isTrue();

            assertThat(owner.request("POST", readPath, null, true).status()).isEqualTo(204);
            assertThat(owner.request("GET", "/background-tasks", null, false).body().get(0).path("unread").asBoolean()).isFalse();
        }
    }

    private boolean nextBackgroundEvent(java.io.BufferedReader reader) throws Exception {
        return CompletableFuture.supplyAsync(() ->
            reader.lines().anyMatch(line -> line.equals("event:changed"))).get(mysql() ? 40 : 5, TimeUnit.SECONDS);
    }

    @Test
    void demandHistoryIdentifiesOnlyTheTaskThatCreatedTheOpenedRecord() throws Exception {
        var account = businessAccounts.create(adminId, "receipt-store",
            businessCipher.encrypt(adminId, "receipt-store", "mock-secret"), "消息测试门店");
        var delivery = demandDelivery("15002", "", "101");
        demandDocuments.upsert(adminId, account.id(), delivery);
        demandDocuments.cache(adminId, account.id(), delivery.id(),
            NativeReplies.demand(delivery, demandDetail(delivery, "1").lines()).rawResponseJson());
        String base = "/manyibao-accounts/" + account.id() + "/demand";
        var selection = Map.of("deliveryIds", List.of(delivery.id()));
        try (Browser owner = new Browser()) {
            assertThat(owner.login("admin").status()).isEqualTo(200);
            var ids = new java.util.ArrayList<String>();
            for (int number = 0; number < 2; number++) {
                var accepted = owner.request("POST", base + "/summary", selection, true, true);
                assertThat(accepted.status()).isEqualTo(202);
                String id = accepted.body().path("taskId").asString();
                ids.add(id);
                String resultPath = "/background-tasks/" + id + "/result";
                Response result = owner.request("GET", resultPath, null, false);
                for (int attempt = 0; result.status() == 202 && attempt < 50; attempt++) {
                    Thread.sleep(100);
                    result = owner.request("GET", resultPath, null, false);
                }
                assertThat(result.status()).isEqualTo(200);
            }
            var records = owner.request("GET", base + "/records", null, false).body().path("items");
            assertThat(records.size()).isEqualTo(2);
            String openedPath = base + "/records/" + records.get(1).path("id").asString();
            var opened = owner.request("GET", openedPath, null, false);
            assertThat(opened.headers().firstValue("X-Background-Task")).contains(ids.getFirst());
            assertThat(owner.request("GET", "/background-tasks", null, false).body().get(1).path("unread").asBoolean()).isTrue();
            assertThat(owner.request("POST", "/background-tasks/" + ids.getFirst() + "/read", null, true).status()).isEqualTo(204);
            var notices = owner.request("GET", "/background-tasks", null, false).body();
            assertThat(notices.get(0).path("id").asString()).isEqualTo(ids.getLast());
            assertThat(notices.get(0).path("unread").asBoolean()).isTrue();
            assertThat(notices.get(1).path("unread").asBoolean()).isFalse();
        }
    }

    @Test
    void registrationIsDeniedForEveryIdentityEvenWithValidCsrfAndNeverWritesAccounts() throws Exception {
        createAccount("registration-member@example.com", userRoleId);
        createAccount("registration-manager@example.com", adminRoleId);
        long accountCount = jdbc.queryForObject("SELECT count(*) FROM app_users", Long.class);
        long roleCount = jdbc.queryForObject("SELECT count(*) FROM app_user_roles", Long.class);
        var payload = Map.of("username", "new.user", "password", PASSWORD,
                "roles", List.of("ADMIN"), "roleIds", List.of(userRoleId));
        var paths = List.of("/auth/register", "/auth/register/", "/auth/register/anything");
        try (Browser anonymous = new Browser()) {
            for (String path : paths) {
                assertThat(anonymous.request("POST", path, payload, true).status()).isEqualTo(401);
            }
            assertThat(anonymous.request("POST", "/admin/users", payload, true).status()).isEqualTo(401);
        }
        for (String account : List.of("registration-member@example.com", "registration-manager@example.com", "admin")) {
            try (Browser browser = new Browser()) {
                assertThat(browser.login(account).status()).isEqualTo(200);
                for (String path : paths) {
                    assertThat(browser.request("POST", path, payload, true).status()).isEqualTo(403);
                }
                if (account.equals("registration-member@example.com")) {
                    assertThat(browser.request("POST", "/admin/users", payload, true).status()).isEqualTo(403);
                }
            }
        }
        assertThat(users.findByUsername("new.user")).isNull();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM app_users", Long.class)).isEqualTo(accountCount);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM app_user_roles", Long.class)).isEqualTo(roleCount);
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
            assertThat(browser.request("POST", "/auth/register", Map.of("username", "csrf-user", "password", PASSWORD), false).status()).isEqualTo(403);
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
            assertThat(admin.request("PUT", base + "/password", Map.of("newPassword", PASSWORD), true).status()).isEqualTo(409);
            assertThat(admin.request("DELETE", base, null, true).status()).isEqualTo(409);
            assertThat(admin.request("PUT", "/admin/roles/" + adminRoleId + "/permissions", Map.of("permissionIds", List.of()), true).status()).isEqualTo(200);
            assertThat(admin.request("PUT", "/admin/roles/" + access.findRoleByCode("SUPER_ADMIN").id() + "/permissions", Map.of("permissionIds", List.of()), true).status()).isEqualTo(409);
            assertThat(users.findById(adminId).enabled()).isTrue();
            assertThat(admin.request("GET", "/auth/me", null, false).body().path("superAdmin").asBoolean()).isTrue();
        }
        // 两种数据库的 Mapper 都在写入条件中排除超级管理员，不会触发数据库异常。
        users.delete(adminId);
        users.setEnabled(adminId, false);
        assertThat(users.findById(adminId).enabled()).isTrue();
        if (!mysql()) {
            // 绕过 Mapper 才能独立验证 PostgreSQL 触发器，避免外键异常导致误判。
            assertThatThrownBy(() -> jdbc.update("DELETE FROM app_users WHERE id = ?", adminId))
                    .isInstanceOf(DataAccessException.class).hasStackTraceContaining("不能删除超级管理员");
            assertThatThrownBy(() -> jdbc.update("UPDATE app_users SET enabled = FALSE WHERE id = ?", adminId))
                    .isInstanceOf(DataAccessException.class).hasStackTraceContaining("不能停用超级管理员");
        }
        // 未来新增权限也自动属于超级管理员，角色清单与有效权限应保持一致。
        jdbc.update("INSERT INTO app_permissions (code, name) VALUES ('future:read', '未来功能')");
        try (Browser admin = new Browser()) {
            admin.login("admin");
            var identity = admin.request("GET", "/auth/me", null, false).body();
            assertThat(identity.path("permissions").toString()).contains("future:read");
            assertThat(identity.path("permissionNames").path("future:read").asString()).isEqualTo("未来功能");
            assertThat(identity.path("permissionNames").path("roles:create").asString()).isEqualTo("创建角色");
            assertThat(admin.request("GET", "/admin/roles", null, false).raw()).contains("future:read");
        } finally {
            jdbc.update("DELETE FROM app_permissions WHERE code = 'future:read'");
        }
    }

    @Test
    void roleGrantsAreAppliedAndRevokedWithoutLoggingInAgain() throws Exception {
        createAccount("grants@example.com", userRoleId);
        long manageId = access.findPermissions().stream().filter(p -> p.code().equals("users:manage")).findFirst().orElseThrow().id();
        try (Browser member = new Browser(); Browser admin = new Browser()) {
            member.login("grants@example.com");
            admin.login("admin");
            assertThat(admin.request("PUT", "/admin/roles/" + userRoleId + "/permissions", Map.of("permissionIds", List.of(manageId)), true).status()).isEqualTo(200);
            assertThat(member.request("GET", "/admin/users", null, false).status()).isEqualTo(200);
            assertThat(member.request("PATCH", "/admin/users/" + adminId + "/status", Map.of("enabled", false), true).status()).isEqualTo(404);
            admin.request("PUT", "/admin/roles/" + userRoleId + "/permissions", Map.of("permissionIds", List.of()), true);
            assertThat(member.request("GET", "/admin/users", null, false).status()).isEqualTo(403);
        }
    }

    @Test
    void modulePermissionsGuardReadsAndWritesIndependently() throws Exception {
        createAccount("operations@example.com", userRoleId);
        var permissions = access.findPermissions().stream().collect(
                java.util.stream.Collectors.toMap(permission -> permission.code(), permission -> permission.id()));
        try (Browser member = new Browser(); Browser admin = new Browser()) {
            assertThat(member.login("operations@example.com").status()).isEqualTo(200);
            assertThat(admin.login("admin").status()).isEqualTo(200);
            String rolePath = "/admin/roles/" + userRoleId + "/permissions";
            assertThat(admin.request("PUT", rolePath,
                    Map.of("permissionIds", List.of(permissions.get("work-hours:access"), permissions.get("catalog:manage"))),
                    true).status()).isEqualTo(200);
            assertThat(member.request("GET", "/work-hours", null, false).status()).isEqualTo(200);
            var names = member.request("GET", "/auth/me", null, false).body().path("permissionNames");
            assertThat(names.path("work-hours:access").asString()).isEqualTo("日常运营 · 工时");
            assertThat(names.path("roles:create").isMissingNode()).isTrue();
            assertThat(member.request("GET", "/admin/catalog/tables", null, false).status()).isEqualTo(200);
            for (String path : List.of("/schedules", "/manyibao-accounts/1/inventory",
                    "/manyibao-accounts/1/inventory/ledgers", "/manyibao-accounts/1/sales",
                    "/manyibao-accounts/1/sales/marinade", "/manyibao-accounts/1/demand/query",
                    "/manyibao-accounts/1/scrap/query")) {
                assertThat(member.request("GET", path, null, false).status()).as(path).isEqualTo(403);
            }
            assertThat(member.request("POST", "/manyibao-accounts/1/inventory/sync", Map.of(), true).status()).isEqualTo(403);
            assertThat(admin.request("PUT", rolePath, Map.of("permissionIds", List.of(permissions.get("sales:access"))),
                    true).status()).isEqualTo(200);
            assertThat(member.request("GET", "/manyibao-accounts/1/sales/marinade", null, false).status()).isEqualTo(403);
            assertThat(member.request("GET", "/work-hours", null, false).status()).isEqualTo(403);
            assertThat(member.request("GET", "/admin/catalog/tables", null, false).status()).isEqualTo(403);
        }
    }

    @Test
    void customRolesCanBeCreatedAssignedEditedAndDeletedWithinDelegatedAuthority() throws Exception {
        long managerId = createAccount("role-manager@example.com", adminRoleId);
        long memberId = createAccount("role-member@example.com", userRoleId, managerId);
        var ids = access.findPermissions().stream().collect(
                java.util.stream.Collectors.toMap(permission -> permission.code(), permission -> permission.id()));
        try (Browser owner = new Browser(); Browser manager = new Browser(); Browser member = new Browser()) {
            assertThat(owner.login("admin").status()).isEqualTo(200);
            assertThat(manager.login("role-manager@example.com").status()).isEqualTo(200);
            assertThat(member.login("role-member@example.com").status()).isEqualTo(200);
            var payload = Map.of("name", "货物维护", "permissionIds", List.of(ids.get("catalog:manage")));
            assertThat(manager.request("POST", "/admin/roles", payload, true).status()).isEqualTo(403);
            var created = owner.request("POST", "/admin/roles", payload, true);
            assertThat(created.status()).isEqualTo(201);
            assertThat(owner.request("POST", "/admin/roles", payload, true).status()).isEqualTo(409);
            long id = created.body().path("id").asLong();
            String code = created.body().path("code").asString();
            String rolePath = "/admin/roles/" + id;
            String assignment = "/admin/users/" + memberId + "/roles";
            assertThat(manager.request("PUT", assignment, Map.of("roleIds", List.of(id)), true).status()).isEqualTo(403);
            assertThat(manager.request("PUT", rolePath, Map.of("name", "无权撤销", "permissionIds", List.of()), true).status()).isEqualTo(403);
            assertThat(manager.request("DELETE", rolePath, null, true).status()).isEqualTo(403);
            assertThat(owner.request("PUT", assignment, Map.of("roleIds", List.of(id)), true).status()).isEqualTo(200);
            assertThat(manager.request("PUT", "/admin/users/" + memberId + "/password",
                    Map.of("newPassword", PASSWORD), true).status()).isEqualTo(204);
            assertThat(member.login("role-member@example.com").status()).isEqualTo(200);
            assertThat(member.request("GET", "/admin/catalog/tables", null, false).status()).isEqualTo(200);
            assertThat(owner.request("DELETE", rolePath, null, true).body().path("code").asString()).isEqualTo("ROLE_IN_USE");
            assertThat(owner.request("PUT", rolePath,
                    Map.of("name", "管理员", "permissionIds", List.of(ids.get("inventory:access"))), true).status()).isEqualTo(409);
            assertThat(member.request("GET", "/admin/catalog/tables", null, false).status()).isEqualTo(200);
            assertThat(owner.request("PUT", rolePath, Map.of("name", "台账专员", "permissionIds", List.of(ids.get("inventory:access"))), true).status()).isEqualTo(200);
            assertThat(member.request("GET", "/auth/me", null, false).body().path("roleNames").path(code).asString()).isEqualTo("台账专员");
            assertThat(member.request("GET", "/admin/catalog/tables", null, false).status()).isEqualTo(403);
            assertThat(owner.request("PUT", assignment, Map.of("roleIds", List.of(userRoleId)), true).status()).isEqualTo(200);
            assertThat(owner.request("DELETE", rolePath, null, true).status()).isEqualTo(204);
            assertThat(access.findRole(id)).isNull();
            assertThat(owner.request("DELETE", "/admin/roles/" + userRoleId, null, true).body().path("code").asString()).isEqualTo("ROLE_IN_USE");
            assertThat(manager.request("POST", "/admin/roles", payload, true).status()).isEqualTo(403);
        }
    }

    @Test
    void unusedSeedRolesCanBeDeletedAndStartupDoesNotRecreateThem() throws Exception {
        try (Browser owner = new Browser()) {
            assertThat(owner.login("admin").status()).isEqualTo(200);
            assertThat(owner.request("DELETE", "/admin/roles/" + adminRoleId, null, true).status()).isEqualTo(204);
            assertThat(owner.request("DELETE", "/admin/roles/" + userRoleId, null, true).status()).isEqualTo(204);
            long superRoleId = access.findRoleByCode("SUPER_ADMIN").id();
            assertThat(owner.request("DELETE", "/admin/roles/" + superRoleId, null, true).body().path("code").asString()).isEqualTo("BUILTIN_ROLE");
            new AdminBootstrap(users, access, passwords, transactions).run(new DefaultApplicationArguments());
            assertThat(access.findRoleByCode("ADMIN")).isNull();
            assertThat(access.findRoleByCode("USER")).isNull();
            assertThat(owner.request("POST", "/admin/roles", Map.of("name", "台账员", "permissionIds", List.of()), true).status()).isEqualTo(201);
        }
    }

    @Test
    void validationAndUnknownGrantsDoNotPartiallyModifyData() throws Exception {
        long memberId = createAccount("validation@example.com", userRoleId);
        try (Browser admin = new Browser()) {
            admin.login("admin");
            assertThat(admin.request("GET", "/admin/users?page=0&size=1000", null, false).status()).isEqualTo(400);
            assertThat(admin.request("PUT", "/admin/users/" + memberId + "/roles", Map.of("roleIds", List.of(999999)), true).status()).isEqualTo(400);
            assertThat(admin.request("PUT", "/admin/roles/" + userRoleId + "/permissions", Map.of("permissionIds", List.of(999999)), true).status()).isEqualTo(400);
            assertThat(access.findUserRoles(memberId)).extracting(role -> role.code()).containsExactly("USER");
            assertThat(admin.request("POST", "/auth/register", Map.of("username", "short", "password", "short"), true).status()).isEqualTo(403);
            assertThat(users.findByUsername("short")).isNull();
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
    void adminBootstrapIsIdempotentAfterRename() {
        jdbc.update("UPDATE app_users SET username = 'renamed-owner' WHERE id = ?", adminId);
        long memberId = createAccount("admin", userRoleId);
        var existing = users.findById(adminId);
        var bootstrap = new AdminBootstrap(users, access, passwords, transactions);
        bootstrap.run(new DefaultApplicationArguments());
        assertThat(users.findById(adminId).passwordHash()).isEqualTo(existing.passwordHash());
        assertThat(access.findUserRoles(memberId)).extracting(role -> role.code()).containsExactly("USER");
        assertThat(access.findUserPermissions(memberId)).doesNotContain("roles:write", "catalog:manage");
    }

    @Test
    void concurrentStartupReplacesMissingSuperAdminWithoutTakingOccupiedNames() throws Exception {
        jdbc.update("DELETE FROM app_user_roles WHERE user_id = ?", adminId);
        access.assignRole(adminId, userRoleId);
        long otherMemberId = createAccount("admin-1", userRoleId);
        var original = users.findById(adminId);
        var bootstrap = new AdminBootstrap(users, access, passwords, transactions);
        var start = new CountDownLatch(1);
        var first = CompletableFuture.runAsync(() -> runBootstrapAfter(start, bootstrap));
        var second = CompletableFuture.runAsync(() -> runBootstrapAfter(start, bootstrap));

        start.countDown();
        CompletableFuture.allOf(first, second).get(30, TimeUnit.SECONDS);

        var recovered = users.findById(access.findSuperAdminId());
        assertThat(recovered.username()).isEqualTo("admin-2");
        assertThat(recovered.enabled()).isTrue();
        assertThat(users.findById(adminId)).isEqualTo(original);
        assertThat(access.findUserRoles(adminId)).extracting(role -> role.code()).containsExactly("USER");
        assertThat(access.findUserRoles(otherMemberId)).extracting(role -> role.code()).containsExactly("USER");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM app_users", Long.class)).isEqualTo(3L);
    }

    @Test
    void explicitSuperAdminRecoveryKeepsAccountAndInvalidatesOldLogin() throws Exception {
        jdbc.update("UPDATE app_users SET username = 'renamed-owner' WHERE id = ?", adminId);
        var original = users.findById(adminId);
        try (Browser browser = new Browser()) {
            assertThat(browser.login("renamed-owner").status()).isEqualTo(200);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM spring_session WHERE principal_name = ?",
                    Long.class, original.username())).isPositive();

            new AdminBootstrap(users, access, passwords, transactions)
                    .run(new DefaultApplicationArguments("--reset-super-admin-password"));

            var recovered = users.findById(adminId);
            assertThat(access.findSuperAdminId()).isEqualTo(adminId);
            assertThat(recovered.username()).isEqualTo(original.username());
            assertThat(recovered.credentialVersion()).isEqualTo(original.credentialVersion() + 1);
            assertThat(passwords.matches(PASSWORD, recovered.passwordHash())).isFalse();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM spring_session WHERE principal_name = ?",
                    Long.class, original.username())).isZero();
            assertThat(browser.request("GET", "/auth/me", null, false).status()).isEqualTo(401);
        }
    }

    private void runBootstrapAfter(CountDownLatch start, AdminBootstrap bootstrap) {
        try {
            if (!start.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("等待初始化测试超时");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("等待初始化测试时被中断", e);
        }
        bootstrap.run(new DefaultApplicationArguments());
    }

    @Test
    void profileChangesRequirePasswordRejectDuplicatesAndInvalidateEverySession() throws Exception {
        long id = createAccount("profile@example.com", userRoleId);
        createAccount("taken", userRoleId);
        try (Browser first = new Browser(); Browser second = new Browser()) {
            first.login("profile@example.com");
            second.login("profile@example.com");
            assertThat(first.request("PUT", "/account/profile", Map.of("username", "new-member", "currentPassword", "incorrect"), true).status()).isEqualTo(400);
            assertThat(first.request("PUT", "/account/profile", Map.of("username", " TAKEN ", "currentPassword", PASSWORD), true).body().path("code").asString()).isEqualTo("USERNAME_EXISTS");
            assertThat(users.findById(id).username()).isEqualTo("profile@example.com");
            assertThat(first.request("PUT", "/account/profile", Map.of("username", "admin", "currentPassword", PASSWORD), true).status()).isEqualTo(409);
            assertThat(first.request("PUT", "/account/profile", Map.of("username", " NEW-Member ", "currentPassword", PASSWORD, "roles", List.of("SUPER_ADMIN")), true).status()).isEqualTo(204);
            assertThat(users.findById(id).username()).isEqualTo("new-member");
            assertThat(access.findUserRoles(id)).extracting(role -> role.code()).containsExactly("USER");
            assertThat(first.request("GET", "/auth/me", null, false).status()).isEqualTo(401);
            assertThat(second.request("GET", "/auth/me", null, false).status()).isEqualTo(401);
            assertThat(first.login("profile@example.com").status()).isEqualTo(401);
            assertThat(first.login("new-member").status()).isEqualTo(200);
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
    void renamedSuperAdminKeepsPrivilegesAndOldSessionsAreRevoked() throws Exception {
        createAccount("occupied", userRoleId);
        try (Browser admin = new Browser(); Browser otherSession = new Browser()) {
            admin.login("admin");
            otherSession.login("admin");
            assertThat(admin.request("PUT", "/account/profile", Map.of("currentPassword", PASSWORD, "username", "occupied"), true).body().path("code").asString()).isEqualTo("USERNAME_EXISTS");
            assertThat(admin.request("PUT", "/account/profile", Map.of("currentPassword", PASSWORD, "username", "Changed"), true).status()).isEqualTo(204);
            assertThat(users.findById(adminId).username()).isEqualTo("changed");
            assertThat(otherSession.request("GET", "/auth/me", null, false).status()).isEqualTo(401);
            assertThat(admin.login("admin").status()).isEqualTo(401);
            assertThat(admin.login("changed").status()).isEqualTo(200);
            assertThat(admin.request("GET", "/auth/me", null, false).body().path("superAdmin").asBoolean()).isTrue();
            assertThat(admin.request("GET", "/admin/catalog/tables", null, false).status()).isEqualTo(200);
            assertThat(admin.request("DELETE", "/admin/users/" + adminId, null, true).status()).isEqualTo(409);
            assertThat(admin.request("PUT", "/account/password", Map.of("currentPassword", PASSWORD, "newPassword", "New-owner-password-42!"), true).status()).isEqualTo(204);
            assertThat(admin.request("POST", "/auth/login", Map.of("account", "changed", "password", "New-owner-password-42!"), true).status()).isEqualTo(200);
        }
    }

    @Test
    void accountManagersCanOnlyListAndManageOrdinaryAccountsTheyCreated() throws Exception {
        long managerId = createAccount("manager@example.com", adminRoleId);
        long peerId = createAccount("peer-manager@example.com", adminRoleId);
        long ordinaryId = createAccount("existing@example.com", userRoleId, managerId);
        long foreignId = createAccount("foreign@example.com", userRoleId, peerId);
        long unknownCreatorId = createAccount("legacy@example.com", userRoleId);
        var ids = access.findPermissions().stream().collect(
                java.util.stream.Collectors.toMap(permission -> permission.code(), permission -> permission.id()));
        try (Browser owner = new Browser(); Browser manager = new Browser(); Browser member = new Browser()) {
            owner.login("admin");
            manager.login("manager@example.com");
            var ordinaryPage = manager.request("GET", "/admin/users", null, false);
            assertThat(ordinaryPage.body().path("total").asLong()).isEqualTo(1);
            assertThat(ordinaryPage.raw()).contains("existing@example.com")
                    .doesNotContain("peer-manager@example.com", "foreign@example.com", "legacy@example.com");
            var hiddenSearch = manager.request("GET", "/admin/users?query=foreign", null, false);
            assertThat(hiddenSearch.body().path("total").asLong()).isZero();
            assertThat(hiddenSearch.body().path("items").size()).isZero();
            assertThat(owner.request("GET", "/admin/users?query=foreign", null, false)
                    .body().path("total").asLong()).isEqualTo(1);
            var delegated = owner.request("POST", "/admin/roles",
                    Map.of("name", "货物资料", "permissionIds", List.of(ids.get("catalog:manage"))), true);
            assertThat(delegated.status()).isEqualTo(201);
            long delegatedId = delegated.body().path("id").asLong();
            String managerRole = "/admin/roles/" + adminRoleId;
            var managerPermissions = access.findRolePermissions(adminRoleId).stream().map(p -> p.id()).toList();
            var before = manager.request("PUT", "/admin/users/" + ordinaryId + "/roles", Map.of("roleIds", List.of(delegatedId)), true);
            assertThat(before.status()).isEqualTo(403);
            assertThat(owner.request("PUT", managerRole, Map.of("name", "管理员", "permissionIds", managerPermissions,
                    "assignableRoleIds", List.of(userRoleId, delegatedId)), true).status()).isEqualTo(200);
            assertThat(manager.request("GET", "/admin/roles", null, false).raw()).contains("货物资料").doesNotContain("超级管理员");
            assertThat(manager.request("PUT", "/admin/users/" + ordinaryId + "/roles",
                    Map.of("roleIds", List.of(delegatedId)), true).status()).isEqualTo(200);
            assertThat(access.findUserPermissions(ordinaryId)).contains("catalog:manage");
            assertThat(access.findUserPermissions(managerId)).doesNotContain("catalog:manage");

            var payload = Map.of("username", " Created-User ", "password", PASSWORD, "roleIds", List.of(userRoleId));
            var created = manager.request("POST", "/admin/users", payload, true);
            assertThat(created.status()).isEqualTo(201);
            assertThat(created.raw()).doesNotContain("password", "passwordHash", "email", "displayName");
            assertThat(created.body().path("username").asString()).isEqualTo("created-user");
            long id = created.body().path("id").asLong();
            assertThat(users.findById(id).createdByUserId()).isEqualTo(managerId);
            assertThat(manager.request("POST", "/admin/users", payload, true).status()).isEqualTo(409);
            assertThat(manager.request("PUT", "/admin/users/" + id + "/roles", Map.of("roleIds", List.of(adminRoleId)), true).status()).isEqualTo(403);
            assertThat(manager.request("PATCH", "/admin/users/" + id + "/status", Map.of("enabled", true), true).status()).isEqualTo(200);
            assertThat(owner.request("PUT", "/admin/users/" + id + "/roles", Map.of("roleIds", List.of(access.findRoleByCode("SUPER_ADMIN").id())), true).status()).isEqualTo(409);
            for (long protectedId : List.of(adminId, peerId, managerId, foreignId, unknownCreatorId)) {
                String target = "/admin/users/" + protectedId;
                assertThat(manager.request("PATCH", target + "/status", Map.of("enabled", false), true).status()).isEqualTo(404);
                assertThat(manager.request("PUT", target + "/password", Map.of("newPassword", PASSWORD), true).status()).isEqualTo(404);
                assertThat(manager.request("PUT", target + "/roles", Map.of("roleIds", List.of()), true).status()).isEqualTo(404);
                assertThat(manager.request("DELETE", target, null, true).status()).isEqualTo(404);
            }

            assertThat(owner.request("PUT", managerRole, Map.of("name", "管理员", "permissionIds", managerPermissions,
                    "assignableRoleIds", List.of(userRoleId)), true).status()).isEqualTo(200);
            assertThat(manager.request("PUT", "/admin/users/" + ordinaryId + "/roles",
                    Map.of("roleIds", List.of(userRoleId)), true).status()).isEqualTo(200);
            assertThat(access.findUserRoles(ordinaryId).stream().map(role -> role.id())).containsExactlyInAnyOrder(userRoleId, delegatedId);
            assertThat(manager.request("PUT", "/admin/users/" + id + "/roles",
                    Map.of("roleIds", List.of(delegatedId)), true).status()).isEqualTo(403);

            assertThat(owner.request("PATCH", "/admin/users/" + id + "/status", Map.of("enabled", false), true).status()).isEqualTo(200);
            assertThat(owner.request("DELETE", "/admin/users/" + id, null, true).status()).isEqualTo(204);
            assertThat(owner.request("DELETE", "/admin/users/" + managerId, null, true).status()).isEqualTo(204);
            assertThat(users.findById(managerId)).isNull();
            assertThat(users.findById(ordinaryId).createdByUserId()).isNull();
            assertThat(users.findById(adminId).enabled()).isTrue();
            assertThat(member.request("POST", "/admin/users", payload, true).status()).isEqualTo(401);
        }
    }

    @Test
    void onlySuperAdminCanTransferOrdinaryAccountOwnership() throws Exception {
        long firstId = createAccount("first-manager@example.com", adminRoleId);
        long secondId = createAccount("second-manager@example.com", adminRoleId);
        long disabledId = createAccount("disabled-manager@example.com", adminRoleId);
        users.setEnabled(disabledId, false);
        long userId = createAccount("transfer@example.com", userRoleId, firstId);
        String path = "/admin/users/" + userId;
        String list = "/admin/users?query=transfer";
        String owners = "/admin/users/eligible-owners";
        var transfer = Map.of("ownerId", secondId);

        try (Browser superAdmin = new Browser(); Browser first = new Browser(); Browser second = new Browser()) {
            superAdmin.login("admin");
            first.login("first-manager@example.com");
            second.login("second-manager@example.com");
            assertThat(superAdmin.request("GET", list, null, false)
                    .body().at("/items/0/owner/id").asLong()).isEqualTo(firstId);
            assertThat(first.request("GET", list, null, false).body().at("/items/0/owner").isMissingNode()).isTrue();
            assertThat(superAdmin.request("GET", owners, null, false).raw())
                    .contains("first-manager@example.com", "second-manager@example.com")
                    .doesNotContain("disabled-manager@example.com", "transfer@example.com", "password");
            assertThat(first.request("GET", owners, null, false).status()).isEqualTo(403);
            assertThat(first.request("PUT", path + "/owner", transfer, true).status()).isEqualTo(403);
            assertThat(superAdmin.request("PUT", path + "/owner", transfer, false).status()).isEqualTo(403);
            assertThat(superAdmin.request("PUT", path + "/owner", Map.of(), true).status()).isEqualTo(400);
            assertThat(superAdmin.request("PUT", path + "/owner",
                    java.util.Collections.singletonMap("ownerId", null), true).status()).isEqualTo(400);
            assertThat(superAdmin.request("PUT", path + "/owner", Map.of("ownerId", userId), true).status()).isEqualTo(400);
            assertThat(superAdmin.request("PUT", path + "/owner", Map.of("ownerId", disabledId), true).status()).isEqualTo(400);
            assertThat(superAdmin.request("PUT", "/admin/users/" + firstId + "/owner", transfer, true).status()).isEqualTo(409);
            assertThat(superAdmin.request("PUT", "/admin/users/" + adminId + "/owner", transfer, true).status()).isEqualTo(409);

            assertThat(superAdmin.request("PUT", path + "/owner", transfer, true).status()).isEqualTo(204);
            assertThat(first.request("GET", list, null, false).body().path("total").asLong()).isZero();
            assertThat(first.request("PATCH", path + "/status", Map.of("enabled", false), true).status()).isEqualTo(404);
            assertThat(second.request("GET", list, null, false).body().path("total").asLong()).isEqualTo(1);
            assertThat(second.request("PATCH", path + "/status", Map.of("enabled", true), true).status()).isEqualTo(200);
            assertThat(superAdmin.request("GET", list, null, false)
                    .body().at("/items/0/owner/id").asLong()).isEqualTo(secondId);

            assertThat(superAdmin.request("PUT", path + "/owner", Map.of("ownerId", adminId), true).status()).isEqualTo(204);
            assertThat(second.request("GET", list, null, false).body().path("total").asLong()).isZero();
            assertThat(superAdmin.request("GET", list, null, false)
                    .body().at("/items/0/owner/id").asLong()).isEqualTo(adminId);
            assertThat(users.findById(userId).createdByUserId()).isEqualTo(adminId);
            assertThat(access.findUserRoles(userId).stream().map(role -> role.id())).containsExactly(userRoleId);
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
        }
    }

    @Test
    void promotingARoleRemovesItFromDelegationsAndProtectsExistingMembers() throws Exception {
        long managerId = createAccount("manager@example.com", adminRoleId);
        long memberId = createAccount("member@example.com", userRoleId, managerId);
        access.allowRoleAssignment(adminRoleId, userRoleId);
        long manage = access.findPermissions().stream().filter(p -> p.code().equals("users:manage")).findFirst().orElseThrow().id();
        String role = "/admin/roles/" + userRoleId + "/permissions";
        String target = "/admin/users/" + memberId;
        try (Browser owner = new Browser(); Browser manager = new Browser()) {
            assertThat(owner.login("admin").status()).isEqualTo(200);
            assertThat(manager.login("manager@example.com").status()).isEqualTo(200);
            assertThat(manager.request("GET", "/admin/roles", null, false).raw()).contains("普通用户");
            assertThat(owner.request("PUT", role, Map.of("permissionIds", List.of(manage)), true).status()).isEqualTo(200);
            assertThat(access.findRoleDelegations(adminRoleId)).isEmpty();
            assertThat(manager.request("PUT", target + "/roles", Map.of("roleIds", List.of()), true).status()).isEqualTo(403);
            assertThat(owner.request("PUT", role, Map.of("permissionIds", List.of()), true).status()).isEqualTo(200);
            assertThat(access.findRoleDelegations(adminRoleId)).isEmpty();
            assertThat(owner.request("PUT", target + "/roles", Map.of("roleIds", List.of()), true).status()).isEqualTo(200);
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
            var first = browser.request("POST", path, Map.of("username", " shop_1 ", "password", " legacy-secret ", "remark", "第一家门店", "provinceCode", "13", "cityCode", "130900"), true);
            assertThat(first.status()).isEqualTo(201);
            assertThat(first.raw()).doesNotContain("password", "ciphertext", "legacy-secret", "ownerId");
            long id = first.body().path("id").asLong();
            assertThat(first.body().path("username").asString()).isEqualTo("shop_1");
            assertThat(first.body().path("provinceCode").asString()).isEqualTo("13");
            assertThat(first.body().path("cityCode").asString()).isEqualTo("130900");
            assertThat(browser.request("GET", path + "/" + id, null, false).body().path("cityCode").asString()).isEqualTo("130900");
            for (var region : List.of(Map.of("provinceCode", "11", "cityCode", "130900"), Map.of("provinceCode", "99", "cityCode", ""), Map.of("provinceCode", "", "cityCode", "130900"))) {
                var invalid = new java.util.HashMap<String, Object>(region);
                invalid.put("username", "shop_1"); invalid.put("password", "");
                assertThat(browser.request("PUT", path + "/" + id, invalid, true).status()).isEqualTo(400);
            }
            String encrypted = jdbc.queryForObject("SELECT password_ciphertext FROM manyibao_accounts WHERE id = ?", String.class, id);
            assertThat(encrypted).startsWith("v1:").doesNotContain("legacy-secret");
            var metadata = Map.of("username", "shop_1", "remark", "更新备注", "provinceCode", "11", "cityCode", "");
            assertThat(browser.request("PUT", path + "/" + id, metadata, true).status()).isEqualTo(200);
            String preserved = jdbc.queryForObject(
                    "SELECT password_ciphertext FROM manyibao_accounts WHERE id = ?", String.class, id);
            assertThat(preserved).isEqualTo(encrypted);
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
            assertThat(browser.request("GET", path + "/" + id, null, false).body().path("cityCode").asString()).isEqualTo("130900");
            var provinceOnly = browser.request("PUT", path + "/" + id, Map.of("username", "renamed", "password", "", "provinceCode", "11", "cityCode", ""), true);
            assertThat(provinceOnly.status()).isEqualTo(200);
            assertThat(provinceOnly.body().path("provinceCode").asString()).isEqualTo("11");
            assertThat(provinceOnly.body().path("cityCode").isNull()).isTrue();
            assertThat(browser.request("PUT", path + "/" + id, Map.of("username", "renamed", "password", "", "provinceCode", "", "cityCode", ""), true).status()).isEqualTo(400);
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

    private void grantUserPermission(String code) {
        long id = access.findPermissions().stream().filter(p -> p.code().equals(code)).findFirst().orElseThrow().id();
        access.grantPermission(userRoleId, id);
    }

    @Test
    void analysisRequiresBothPermissionsBeforeReadingRecordsEvenForExistingSessions() throws Exception {
        createAccount("ai-member@example.com", userRoleId);
        try (Browser member = new Browser()) {
            member.login("ai-member@example.com");
            String inventory = "/manyibao-accounts/1/inventory/ledgers/" + UUID.randomUUID() + "/analysis?version=0";
            String marinade = "/manyibao-accounts/1/sales/marinade/" + UUID.randomUUID() + "/analysis?version=0";
            // 已有业务权限但未授权 AI 时，不应泄露账号或记录是否存在。
            for (String path : List.of(inventory, marinade)) {
                assertThat(member.request("POST", path, null, true).status()).isEqualTo(403);
            }
            access.clearRolePermissions(userRoleId);
            grantUserPermission("ai:use");
            for (String path : List.of(inventory, marinade)) {
                assertThat(member.request("POST", path, null, true).status()).isEqualTo(403);
            }
            verifyNoInteractions(analysisService);
        }
    }

    @Test
    void analysisStreamCancelsOnlyMatchingTurnAndDetectsDisconnect() throws Exception {
        grantUserPermission("ai:use");
        long owner = createAccount("stream-member@example.com", userRoleId);
        createAccount("stream-other@example.com", userRoleId);
        var account = businessAccounts.create(owner, "store-a", businessCipher.encrypt(owner, "store-a", "secret"), "");
        configureInventoryGateway();
        try (Browser member = new Browser(); Browser other = new Browser()) {
            member.login("stream-member@example.com");
            other.login("stream-other@example.com");
            String root = "/manyibao-accounts/" + account.id();
            String url = createHistoryLedger(member, root) + "/analysis/stream?version=0";
            String history = root + "/ai/inventory/conversations/";
            assertThat(member.request("POST", url, null, false).status()).isEqualTo(403);
            assertThat(other.request("POST", url, null, true).status()).isEqualTo(404);
            var local = member.analysisStream(url);
            try (var body = local.body()) {
                assertThat(local.statusCode()).isEqualTo(200);
                assertThat(local.headers().firstValue("X-Accel-Buffering")).contains("no");
                assertThat(new String(body.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8))
                        .containsSubsequence("event:start", "event:done", "notice");
            }
            var calls = new java.util.concurrent.atomic.AtomicInteger();
            var stopped = new CountDownLatch(2);
            doAnswer(call -> {
                AiConversationService.Pending pending = call.getArgument(0);
                java.util.function.Consumer<String> sink = call.getArgument(1);
                reactor.core.publisher.Mono<Void> cancel = call.getArgument(2);
                sink.accept("部分解读");
                int number = calls.incrementAndGet();
                if (number <= 2) {
                    cancel.block(Duration.ofSeconds(15));
                    stopped.countDown();
                }
                if (number == 3) return new AnalysisReport(pending.facts(), "", "模型中断", true);
                return new AnalysisReport(pending.facts(), "完整解读", "", false);
            }).when(analysisService).stream(any(), any(), any());
            String conversation;
            String cancel;
            try (var lines = member.analysisLines(url)) {
                var start = firstAnalysisDelta(lines);
                conversation = start.path("conversationId").asString();
                cancel = history + conversation + "/streams/" + start.path("requestId").asString() + "/cancel";
                assertThat(other.request("POST", cancel, null, true).status()).isEqualTo(204);
                assertThat(member.request("POST", cancel, null, false).status()).isEqualTo(403);
                assertThat(member.request("GET", history + conversation, null, false).raw()).contains("RUNNING");
                assertThat(member.request("POST", cancel, null, true).status()).isEqualTo(204);
                assertThat(member.request("POST", cancel, null, true).status()).isEqualTo(204);
                assertThat(lines.lines().toList()).doesNotContain("event:done");
            }
            var cancelled = member.request("GET", history + conversation, null, false);
            assertThat(cancelled.raw()).contains("CANCELLED").doesNotContain("部分解读", "完整解读");
            String follow = url + "&conversationId=" + conversation;
            try (var lines = member.analysisLines(follow)) {
                firstAnalysisDelta(lines);
                assertThat(member.request("POST", cancel, null, true).status()).isEqualTo(204);
                assertThat(member.request("GET", history + conversation, null, false).raw()).contains("RUNNING");
                // 不调用本轮取消接口，直接断开 HTTP 响应。
            }
            assertThat(stopped.await(10, TimeUnit.SECONDS)).isTrue();
            await().atMost(Duration.ofSeconds(mysql() ? 40 : 5)).untilAsserted(() ->
                    assertThat(member.request("GET", history + conversation, null, false).raw()).doesNotContain("RUNNING"));
            try (var body = member.analysisStream(follow).body()) {
                assertThat(new String(body.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8))
                        .containsSubsequence("event:delta", "event:error", "模型中断").doesNotContain("event:done");
            }
            try (var body = member.analysisStream(follow).body()) {
                assertThat(new String(body.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8))
                        .containsSubsequence("event:delta", "event:done", "完整解读");
            }
            var finalHistory = member.request("GET", history + conversation, null, false);
            assertThat(finalHistory.raw()).contains("FAILED", "CANCELLED", "SUCCEEDED").doesNotContain("部分解读");
        }
    }

    private JsonNode firstAnalysisDelta(java.io.BufferedReader lines) throws Exception {
        assertThat(lines.readLine()).isEqualTo("event:start");
        var start = JSON.readTree(lines.readLine().substring("data:".length()));
        assertThat(lines.readLine()).isEmpty();
        assertThat(lines.readLine()).isEqualTo("event:delta");
        assertThat(lines.readLine()).contains("部分解读");
        return start;
    }

    @Test
    void aiHistoryIsScopedPagedAndRemovedWithItsSource() throws Exception {
        grantUserPermission("ai:use");
        long owner = createAccount("history-owner@example.com", userRoleId);
        createAccount("history-other@example.com", userRoleId);
        var first = businessAccounts.create(owner, "store-a", businessCipher.encrypt(owner, "store-a", "secret-a"), "");
        var second = businessAccounts.create(owner, "store-b", businessCipher.encrypt(owner, "store-b", "secret-b"), "");
        configureInventoryGateway();
        try (Browser member = new Browser(); Browser outsider = new Browser()) {
            member.login("history-owner@example.com");
            outsider.login("history-other@example.com");
            String a = "/manyibao-accounts/" + first.id();
            String b = "/manyibao-accounts/" + second.id();
            String ledger = createHistoryLedger(member, a);
            String otherLedger = createHistoryLedger(member, b);
            String url = ledger + "/analysis?version=0";
            String path = "/ai/inventory/conversations";
            var contexts = new java.util.concurrent.CopyOnWriteArrayList<List<AiHistory.Turn>>();
            doAnswer(call -> {
                contexts.add(call.getArgument(3));
                return new AnalysisReport(call.getArgument(1), "复核第" + contexts.size() + "轮", "", false);
            }).when(analysisService).generate(argThat(scope -> scope.owner() == owner),
                    any(), anyString(), any());
            var initial = member.request("POST", url, null, true);
            assertThat(initial.status()).isEqualTo(200);
            String id = initial.body().path("conversationId").asString();
            String detail = a + path + "/" + id;
            String follow = "&conversationId=" + id;
            assertThat(outsider.request("GET", detail, null, false).status()).isEqualTo(404);
            assertThat(outsider.request("DELETE", detail, null, true).status()).isEqualTo(404);
            assertThat(member.request("GET", b + path + "/" + id, null, false).status()).isEqualTo(404);
            assertThat(member.request("GET", detail.replace("/inventory/", "/marinade/"), null, false).status())
                    .isEqualTo(404);
            assertThat(member.request("POST", otherLedger + "/analysis?version=0" + follow, null, true).status())
                    .isEqualTo(404);
            assertThat(member.request("GET", b + path, null, false).body().path("total").asInt()).isZero();
            assertThat(member.request("POST", otherLedger + "/analysis?version=0", null, true).status()).isEqualTo(200);
            for (int i = 0; i < 4; i++) {
                var next = member.request("POST", url + follow, null, true);
                assertThat(next.status()).isEqualTo(200);
                assertThat(next.body().path("conversationId").asString()).isEqualTo(id);
            }
            assertThat(contexts).hasSize(6);
            assertThat(contexts.get(1)).isEmpty();
            assertThat(contexts.get(2)).extracting(AiHistory.Turn::answer).containsExactly("复核第1轮");
            assertThat(contexts.getLast()).extracting(AiHistory.Turn::answer)
                    .containsExactly("复核第3轮", "复核第4轮", "复核第5轮");
            var response = member.request("GET", detail + "?page=2&size=2", null, false);
            assertThat(response.status()).isEqualTo(200);
            assertThat(response.raw()).doesNotContain("secret-a", "store-a", "sourceJson", "rawResponse");
            var messages = response.body().path("messages");
            assertThat(messages.path("total").asInt()).isEqualTo(5);
            assertThat(messages.path("items").get(0).path("answer").asString()).isEqualTo("复核第4轮");
            assertThat(member.request("POST", url, null, true).status()).isEqualTo(200);
            var page = member.request("GET", a + path + "?page=2&size=1", null, false);
            assertThat(page.status()).isEqualTo(200);
            assertThat(page.body().path("total").asInt()).isEqualTo(2);
            var summary = page.body().path("items").get(0);
            assertThat(summary.path("id").asString()).isEqualTo(id);
            assertThat(summary.path("status").asString()).isEqualTo("SUCCEEDED");
            assertThat(summary.path("topic").asString()).contains("盘点");
            assertThat(member.request("GET", a + path + "?size=101", null, false).status()).isEqualTo(400);
            assertThat(member.request("DELETE", detail, null, false).status()).isEqualTo(403);
            assertThat(member.request("DELETE", detail, null, true).status()).isEqualTo(204);
            assertThat(member.request("GET", detail, null, false).status()).isEqualTo(404);
            assertThat(member.request("POST", url + follow, null, true).status()).isEqualTo(404);
            assertThat(member.request("DELETE", ledger + "?version=0", null, true).status()).isEqualTo(204);
            assertThat(member.request("GET", a + path, null, false).body().path("total").asInt()).isZero();
            assertThat(member.request("GET", b + path, null, false).body().path("total").asInt()).isOne();
            access.clearRolePermissions(userRoleId);
            grantUserPermission("ai:use");
            assertThat(member.request("GET", b + path, null, false).status()).isEqualTo(403);
        }
    }

    private String createHistoryLedger(Browser member, String root) throws Exception {
        String path = root + "/inventory";
        long document = member.request("POST", path + "/sync", null, true).body().get(0).path("id").asLong();
        assertThat(member.request("POST", path + "/" + document + "/fetch", null, true).status()).isEqualTo(200);
        var ledger = member.request("POST", path + "/" + document + "/ledgers", null, true);
        assertThat(ledger.status()).isEqualTo(201);
        return path + "/ledgers/" + ledger.body().path("id").asString();
    }

    @Test
    void onlySuperAdminCanReadAndChangeLiveAiLimits() throws Exception {
        String path = "/admin/ai-settings";
        createAccount("settings-manager@example.com", adminRoleId);
        var limits = Map.of("dailyLimit", 7, "userConcurrency", 2, "instanceConcurrency", 5,
                "maxTokens", 600, "resetMinute", 390, "version", 0);
        try (Browser manager = new Browser(); Browser admin = new Browser()) {
            manager.login("settings-manager@example.com");
            admin.login("admin");
            assertThat(manager.request("GET", path, null, false).status()).isEqualTo(403);
            assertThat(manager.request("PUT", path, limits, true).status()).isEqualTo(403);
            assertThat(admin.request("GET", path, null, false).body().path("version").asInt()).isZero();
            assertThat(admin.request("PUT", path, limits, false).status()).isEqualTo(403);
            var invalid = new java.util.HashMap<>(limits);
            invalid.put("userConcurrency", 6);
            assertThat(admin.request("PUT", path, invalid, true).status()).isEqualTo(400);
            invalid.put("resetMinute", 1440);
            invalid.put("userConcurrency", 1);
            assertThat(admin.request("PUT", path, invalid, true).status()).isEqualTo(400);
            var saved = admin.request("PUT", path, limits, true);
            assertThat(saved.status()).isEqualTo(200);
            assertThat(saved.body().path("version").asInt()).isOne();
            assertThat(aiSettings.get(adminId).dailyLimit()).isEqualTo(7);
            // 同一事务可读取自己的修改，但回滚后其他请求仍须看到原配置。
            transactions.executeWithoutResult(status -> {
                aiSettings.save(adminId, new AiSettings(99, 2, 5, 600, 390, 1L));
                assertThat(aiSettings.get(adminId).dailyLimit()).isEqualTo(99);
                status.setRollbackOnly();
            });
            assertThat(aiSettings.get(adminId).dailyLimit()).isEqualTo(7);
            assertThat(admin.request("PUT", path, limits, true).status()).isEqualTo(409);
            var next = new java.util.HashMap<>(limits);
            next.put("version", 1);
            next.put("dailyLimit", 12);
            assertThat(admin.request("PUT", path, next, true).status()).isEqualTo(200);
            var current = admin.request("GET", path, null, false).body();
            assertThat(current.path("dailyLimit").asInt()).isEqualTo(12);
            assertThat(current.path("resetMinute").asInt()).isEqualTo(390);
            assertThat(current.path("version").asInt()).isEqualTo(2);
            assertThat(admin.request("PUT", path, next, true).status()).isEqualTo(409);
        }
    }

    @Test
    void aiQuotaUsesConfiguredShanghaiResetMinute() {
        // 以数据库当前时分选择尚未到达或已到达的重置点，避免依赖 JVM 默认时区。
        var scope = new Scope(adminId, 200, "inventory");
        for (int minute : List.of(1, 1439)) {
            var id = UUID.randomUUID();
            assertThat(aiUsage.reserve(id, scope, "fixture", 100, minute)).isOne();
            assertThat(jdbc.queryForObject(mysql() ? """
                    SELECT usage_day=DATE(started_at + INTERVAL 8 HOUR - INTERVAL ? HOUR - INTERVAL ? MINUTE)
                    FROM ai_call_usage WHERE id=?
                    """ : """
                    SELECT usage_day = CASE WHEN local_start::time < make_time(?, ?, 0)
                        THEN local_start::date - 1 ELSE local_start::date END
                    FROM (SELECT usage_day, started_at AT TIME ZONE 'Asia/Shanghai' AS local_start
                          FROM ai_call_usage WHERE id=?) calls
                    """, Boolean.class, minute / 60, minute % 60, id)).isTrue();
        }
    }

    @Test
    void aiQuotaIsAtomicAcrossIndependentSessionsAndResetsOnShanghaiDay() throws Exception {
        long owner = createAccount("ai-quota@example.com", userRoleId);
        // 昨日已满，今天的首次插入和最后一个名额都需要能在多实例下正确竞争。
        jdbc.update("""
                INSERT INTO ai_daily_calls VALUES (?, (now() AT TIME ZONE 'Asia/Shanghai')::date - 1, 3)
                """, owner);
        var start = new CountDownLatch(1);
        var ready = new CountDownLatch(8);
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var jobs = new java.util.ArrayList<java.util.concurrent.Future<Integer>>();
            for (int i = 0; i < 8; i++) {
                var scope = new Scope(owner, 100 + i, "inventory");
                jobs.add(executor.submit(() -> {
                    // 每个工作线程通过独立短事务竞争同一用户的当日额度。
                    ready.countDown();
                    if (!start.await(mysql() ? 40 : 5, TimeUnit.SECONDS)) throw new AssertionError("等待并发开始超时");
                    return aiUsage.reserve(UUID.randomUUID(), scope, "model-a", 3, 0);
                }));
            }
            assertThat(ready.await(mysql() ? 40 : 5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            int admitted = 0;
            for (var job : jobs) admitted += job.get(10, TimeUnit.SECONDS);
            assertThat(admitted).isEqualTo(3);
        }
        assertThat(aiUsage.reserve(UUID.randomUUID(), new Scope(owner, 200, "marinade"), "model-b", 3, 0)).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM ai_call_usage WHERE owner_id=? AND model='model-a'
                    AND account_id BETWEEN 100 AND 107 AND usage_day=(now() AT TIME ZONE 'Asia/Shanghai')::date
                """, Integer.class, owner)).isEqualTo(3);
        var id = UUID.randomUUID();
        assertThat(aiUsage.reserve(id, new Scope(adminId, 200, "inventory"), "model-b", 3, 0)).isOne();
        assertThat(aiUsage.finish(id, 0, null, 42, "FAILED")).isOne();
        assertThat(aiUsage.finish(id, 1, 1, 43, "SUCCEEDED")).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT input_tokens=0 AND output_tokens IS NULL AND duration_ms=42 AND outcome='FAILED'
                FROM ai_call_usage WHERE id=?
                """, Boolean.class, id)).isTrue();
        jdbc.update("UPDATE ai_call_usage SET started_at=now()-interval '6 minutes' WHERE owner_id=?", owner);
        conversations.recover();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM ai_call_usage WHERE owner_id=? AND outcome='INTERRUPTED' AND duration_ms IS NULL
                """, Integer.class, owner)).isEqualTo(3);
    }

    @Test
    void aiHistoryRecoversAbandonedTurnsAndPurgesExpiredConversations() throws Exception {
        grantUserPermission("ai:use");
        long owner = createAccount("history-expiry@example.com", userRoleId);
        var account = businessAccounts.create(owner, "store-a", businessCipher.encrypt(owner, "store-a", "secret"), "");
        configureInventoryGateway();
        try (Browser member = new Browser()) {
            member.login("history-expiry@example.com");
            String root = "/manyibao-accounts/" + account.id();
            String url = createHistoryLedger(member, root) + "/analysis?version=0";
            var initial = member.request("POST", url, null, true);
            UUID id = UUID.fromString(initial.body().path("conversationId").asString());
            String detail = root + "/ai/inventory/conversations/" + id;
            String next = url + "&conversationId=" + id;
            assertThat(member.request("GET", detail, null, false).raw()).contains("LOCAL");
            // 在隔离测试库模拟进程中断和时间流逝，避免等待定时任务。
            jdbc.update("UPDATE ai_messages SET status='RUNNING', answer='' WHERE conversation_id=?", id);
            assertThat(member.request("POST", next, null, true).status()).isEqualTo(409);
            jdbc.update("UPDATE ai_messages SET created_at=now()-interval '6 minutes' WHERE conversation_id=?", id);
            conversations.recover();
            assertThat(member.request("GET", detail, null, false).raw()).contains("FAILED", "生成中断");
            assertThat(member.request("POST", next, null, true).status()).isEqualTo(200);
            verify(analysisService, times(2)).generate(eq(new Scope(owner, account.id(), "inventory")), any(), anyString(), eq(List.of()));
            jdbc.update("UPDATE ai_conversations SET record_version=1 WHERE id=?", id);
            assertThat(member.request("POST", next, null, true).status()).isEqualTo(409);
            jdbc.update("UPDATE ai_conversations SET updated_at=now()-interval '31 days' WHERE id=?", id);
            assertThat(member.request("GET", detail, null, false).status()).isEqualTo(404);
            assertThat(member.request("POST", next, null, true).status()).isEqualTo(404);
            conversations.purge();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM ai_messages WHERE conversation_id=?", Long.class, id))
                    .isZero();
        }
    }

    @Test
    void inventoryKeepsSameRemoteIdsAndGeneratedLedgersIndependentAcrossBusinessAccounts() throws Exception {
        grantUserPermission("ai:use");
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
            assertThat(member.request("POST", b + "/ledgers/" + ledgerId + "/analysis?version=0", null, true)
                    .status()).isEqualTo(404);
            for(Browser intruder:List.of(outsider,admin)) {
                assertThat(intruder.request("GET",a,null,false).status()).isEqualTo(404);
                assertThat(intruder.request("POST",a+"/sync",null,true).status()).isEqualTo(404);
                assertThat(intruder.request("GET",a+"/ledgers/"+ledgerId,null,false).status()).isEqualTo(404);
                assertThat(intruder.request("POST",a+"/ledgers/"+ledgerId+"/analysis?version=0",null,true).status()).isEqualTo(404);
                assertThat(intruder.request("PUT",a+"/ledgers/"+ledgerId,Map.of("version",0,"inputs",Map.of()),true).status()).isEqualTo(404);
            }
            assertThat(member.request("GET",a+"/ledgers",null,false).body().path("total").asLong()).isEqualTo(1);
            assertThat(member.request("GET",b+"/ledgers",null,false).body().path("total").asLong()).isEqualTo(1);
            assertThat(firstLedger.raw()).doesNotContain("secret-a","secret-b","passwordCiphertext","token");
            verify(inventoryGateway).recent(argThat(item -> item.id()==first.id()),eq("secret-a"));
            verifyNoInteractions(analysisService);
            verify(inventoryGateway).recent(argThat(item -> item.id()==second.id()),eq("secret-b"));
        }
    }

    @Test
    void inventoryAnalysisSelectsSameStoreMonthlySnapshotsAndKeepsAmountsOutOfHistory() throws Exception {
        grantUserPermission("ai:use");
        grantUserPermission("goods:price:view");
        long owner = createAccount("comparison@example.com", userRoleId);
        var account = businessAccounts.create(owner, "store-a", businessCipher.encrypt(owner, "store-a", "secret"), "");
        configureInventoryGateway();
        try (Browser browser = new Browser()) {
            browser.login("comparison@example.com");
            String root = "/manyibao-accounts/" + account.id();
            String path = createHistoryLedger(browser, root);
            String id = path.substring(path.lastIndexOf('/') + 1);
            var inputs = Map.of("0", Map.of("C", "0", "E", "0", "G", "93", "I", "2", "O", "2.25"));
            assertThat(browser.request("PUT", path, Map.of("version", 0, "inputs", inputs), true).status()).isEqualTo(200);
            seedPriorLedger(id, "101", "2026-07-31", 99, 1);
            seedPriorLedger(id, "101", "2026-08-31", 80, 2);
            String latest = seedPriorLedger(id, "101", "2026-08-31", 98, 3);
            seedPriorLedger(id, "202", "2026-08-31", 50, 4);
            seedPriorLedger(id, "101", "2026-09-29", 60, 5);
            String url = path + "/analysis?version=1";
            var first = browser.request("POST", url, null, true);
            assertThat(first.status()).isEqualTo(200);
            assertThat(first.body().path("facts").toString()).contains("连续 3 期负差异", "-1 → -2 → -5", "报废单")
                    .doesNotContain("2.25", "11.25");
            assertThat(first.body().path("amountReview").toString()).contains("-11.25 元");
            String conversation = first.body().path("conversationId").asString();
            var history = browser.request("GET", root + "/ai/inventory/conversations/" + conversation, null, false);
            assertThat(history.raw()).contains("连续 3 期负差异").doesNotContain("amountReview", "2.25", "11.25");
            jdbc.update("DELETE FROM app_role_permissions WHERE role_id=? AND permission_id IN "
                    + "(SELECT id FROM app_permissions WHERE code='goods:price:view')", userRoleId);
            String follow = url + "&conversationId=" + conversation;
            var restricted = browser.request("POST", follow, null, true);
            assertThat(restricted.status()).isEqualTo(200);
            assertThat(restricted.raw()).doesNotContain("amountReview", "2.25", "11.25");
            jdbc.update("DELETE FROM inventory_ledgers WHERE id=?", latest);
            assertThat(browser.request("POST", follow, null, true).status()).isEqualTo(409);
        }
    }

    private String seedPriorLedger(String current, String store, String date, int quantity, int order) {
        String id = UUID.randomUUID().toString();
        var info = new InventoryModels.Summary("900", store, "门店A", "ORG", LocalDate.parse(date), "INV900", "");
        var snapshot = NativeReplies.inventory(info, List.of(new InventoryModels.Material(0, "M1", "鸡肉", "千克",
                new BigDecimal("100"), null, null, null)));
        jdbc.update("""
                INSERT INTO inventory_ledgers(id,owner_id,account_id,document_id,raw_source_json,inputs_json,
                    source_store_id,source_remote_id,source_store_name,inventory_date,updated_at)
                SELECT ?,owner_id,account_id,document_id,?::jsonb,?::jsonb,?,source_remote_id,source_store_name,
                    ?::date, timestamp '2026-10-01' + ? * interval '1 minute'
                FROM inventory_ledgers WHERE id=?
                """, id, snapshot.rawResponseJson(), JSON.writeValueAsString(Map.of("0", Map.of("C", 0, "E", 0, "G", quantity))),
                store, date, order, current);
        return id;
    }

    @Test
    void inventorySavesPreciseInputsRejectsStaleVersionsAndNeverOverwritesAnExistingLedger() throws Exception {
        grantUserPermission("ai:use");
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
            var inputs=Map.of("0",Map.of("C","10","E","20","G","100","transferIn","1.25","transferOut","0.25","I","5","K","0","L","-1","O","2.25"));
            assertThat(browser.request("PUT", path + "/ledgers/" + id, Map.of("inputs", inputs), true).status())
                    .isEqualTo(400);
            var saved=browser.request("PUT",path+"/ledgers/"+id,Map.of("version",0,"inputs",inputs),true);
            assertThat(saved.status()).isEqualTo(200);
            String analysisPath = path + "/ledgers/" + id + "/analysis?version=";
            assertThat(browser.request("POST", analysisPath + 0, null, true).status()).isEqualTo(409);
            assertThat(browser.request("POST", analysisPath + 1, null, false).status()).isEqualTo(403);
            verifyNoInteractions(analysisService);
            var analysis = browser.request("POST", analysisPath + 1, null, true);
            assertThat(analysis.status()).isEqualTo(200);
            assertThat(analysis.raw()).contains("调整后差异 -87", "尚未配置").doesNotContain("195.75", "2.25");
            assertThat(access.findUserPermissions(owner)).doesNotContain("goods:price:view");
            access.clearRolePermissions(userRoleId);
            grantUserPermission("inventory:access");
            assertThat(browser.request("GET", path + "/ledgers/" + id, null, false).status()).isEqualTo(200);
            assertThat(browser.request("POST", analysisPath + 1, null, true).status()).isEqualTo(403);
            verify(analysisService, times(1)).generate(eq(new Scope(owner, account.id(), "inventory")), any(), anyString(), any());
            assertThat(new BigDecimal(saved.body().path("rows").get(0).path("calculated").path("P").asString())).isEqualByComparingTo("-195.75");
            assertThat(new BigDecimal(saved.body().path("rows").get(0).path("calculated").path("H").asString())).isEqualByComparingTo("9");
            assertThat(browser.request("PUT",path+"/ledgers/"+id,Map.of("version",0,"inputs",Map.of()),true).status()).isEqualTo(409);
            assertThat(browser.request("PUT",path+"/ledgers/"+id,Map.of("version",1,"inputs",Map.of("0",Map.of("B","999"))),true).status()).isEqualTo(400);
            assertThat(browser.request("GET",path+"/ledgers/"+id,null,false).body().path("version").asLong()).isEqualTo(1);
            var another=browser.request("POST",path+"/"+document+"/ledgers",null,true);
            assertThat(another.body().path("id").asString()).isNotEqualTo(id);
            assertThat(another.body().path("rows").get(0).path("inputs").size()).isZero();
            var reopened=browser.request("GET",path+"/ledgers/"+id,null,false).body().path("rows").get(0);
            assertThat(reopened.path("inputs").path("K").asString()).isEqualTo("0");
            assertThat(reopened.path("inputs").path("transferIn").asString()).isEqualTo("1.25");
            assertThat(reopened.path("inputs").path("transferOut").asString()).isEqualTo("0.25");
            assertThat(new BigDecimal(reopened.path("calculated").path("F").asString())).isEqualByComparingTo("91");
            assertThat(new BigDecimal(reopened.path("calculated").path("H").asString())).isEqualByComparingTo("9");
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
            doReturn(NativeReplies.inventory(
                new InventoryModels.Summary("900","999","错误门店","X",LocalDate.of(2026,9,30),"INV900",""),List.of()))
                .when(inventoryGateway).detail(any(),anyString(),anyString());
            assertThat(browser.request("POST",path+"/"+document+"/fetch",null,true).status()).isEqualTo(502);
            assertThat(jdbc.queryForObject("SELECT raw_detail_json IS NULL FROM inventory_documents WHERE id=?",Boolean.class,document)).isTrue();
            var newAccount=businessAccounts.create(owner,"new-store",businessCipher.encrypt(owner,"new-store","before"),"");
            doAnswer(call -> {
                businessAccounts.update(owner, newAccount.id(), newAccount.username(),
                    businessCipher.encrypt(owner, newAccount.username(), "changed"), newAccount.remark(),
                    newAccount.provinceCode(), newAccount.cityCode());
                return List.of(inventorySummary("store-a"));
            }).when(inventoryGateway).recent(argThat(item -> item != null && item.id()==newAccount.id()),anyString());
            var conflict = browser.request("POST", "/manyibao-accounts/" + newAccount.id() + "/inventory/sync", null, true);
            assertThat(conflict.status()).isEqualTo(409);
            assertThat(conflict.body().path("code").asString()).isEqualTo("MANYIBAO_ACCOUNT_CHANGED");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM inventory_documents WHERE account_id=?",Long.class,newAccount.id())).isZero();
            assertThat(browser.request("GET","/auth/me",null,false).status()).isEqualTo(200);
        }
    }

    @Test
    void inventoryImportsMaterialsFromFetchAndCacheWithoutAdminConfirmation() throws Exception {
        long owner=createAccount("inventory-draft-owner@example.com",userRoleId);
        createAccount("inventory-draft-outsider@example.com",userRoleId);
        var account=businessAccounts.create(owner,"store-a",businessCipher.encrypt(owner,"store-a","secret"),"");
        String prefix="INV-AUTO-"+UUID.randomUUID(), fresh=prefix+"-NEW", existing=prefix+"-OLD", blank=prefix+"-BLANK", ambiguous=prefix+"-AMB";
        jdbc.update("INSERT INTO catalog_materials(code,name,standard_unit) VALUES(?,?,?),(?,?,?)",existing,"已有名称","克",blank,"保留名称",null);
        var info=inventorySummary("store-a");
        java.util.function.Function<String,InventoryModels.Material> material=code -> new InventoryModels.Material(0,code,"盘点名称","片",BigDecimal.ONE,BigDecimal.ONE,null,null);
        var snapshot=NativeReplies.inventory(info,List.of(material.apply(fresh),material.apply(existing),material.apply(blank),material.apply(ambiguous),
            new InventoryModels.Material(4,ambiguous,"盘点名称","个",null,null,null,null)));
        doReturn(List.of(info)).when(inventoryGateway).recent(any(),anyString());
        doReturn(snapshot).when(inventoryGateway).detail(any(),anyString(),anyString());
        try(Browser member=new Browser();Browser outsider=new Browser()) {
            member.login("inventory-draft-owner@example.com");outsider.login("inventory-draft-outsider@example.com");
            String path="/manyibao-accounts/"+account.id()+"/inventory";
            long document=member.request("POST",path+"/sync",null,true).body().get(0).path("id").asLong();
            assertThat(outsider.request("POST",path+"/"+document+"/fetch",null,true).status()).isEqualTo(404);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_materials WHERE code=?",Integer.class,fresh)).isZero();
            assertThat(member.request("POST",path+"/"+document+"/fetch",null,true).status()).isEqualTo(200);
            assertThat(jdbc.queryForObject("SELECT name FROM catalog_materials WHERE code=?",String.class,fresh)).isEqualTo("盘点名称");
            assertThat(jdbc.queryForObject("SELECT standard_unit FROM catalog_materials WHERE code=?",String.class,fresh)).isEqualTo("片");
            assertThat(jdbc.queryForObject("SELECT name FROM catalog_materials WHERE code=?",String.class,existing)).isEqualTo("已有名称");
            assertThat(jdbc.queryForObject("SELECT standard_unit FROM catalog_materials WHERE code=?",String.class,existing)).isEqualTo("克");
            assertThat(jdbc.queryForObject("SELECT name FROM catalog_materials WHERE code=?",String.class,blank)).isEqualTo("保留名称");
            assertThat(jdbc.queryForObject("SELECT standard_unit FROM catalog_materials WHERE code=?",String.class,blank)).isEqualTo("片");
            assertThat(jdbc.queryForObject("SELECT standard_unit FROM catalog_materials WHERE code=?",String.class,ambiguous)).isNull();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_pending_items WHERE data->>'code' LIKE ?",Integer.class,prefix+"%")).isZero();
            assertThat(member.request("GET",path+"/"+document,null,false).status()).isEqualTo(200);
            String ledger=member.request("POST",path+"/"+document+"/ledgers",null,true).body().path("id").asString();
            assertThat(member.request("GET",path+"/ledgers/"+ledger,null,false).status()).isEqualTo(200);
            verify(inventoryGateway,times(1)).detail(any(),anyString(),anyString());
            assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_materials WHERE code LIKE ?",Integer.class,prefix+"%")).isEqualTo(4);
        } finally {
            jdbc.update("DELETE FROM catalog_materials WHERE code LIKE ?",prefix+"%");
        }
    }

    @Test
    void catalogProductStatusFilterUsesEffectiveStatusBeforePagination() throws Exception {
        String prefix="FILTER-"+UUID.randomUUID();
        for(String suffix:List.of("A","B","C")) jdbc.update("INSERT INTO catalog_products(code,name) VALUES(?,?)",prefix+suffix,"筛选商品"+suffix);
        jdbc.update("INSERT INTO catalog_recipe_lines(product_code,material_code,quantity) VALUES(?,'11003',1)",prefix+"C");
        for(String special:com.wallace.whocool.service.CatalogTables.SPECIAL_STATUSES) jdbc.update("INSERT INTO catalog_products(code,name,status) VALUES(?,?,?)",prefix+special,"特殊商品",special);
        jdbc.update("INSERT INTO catalog_recipe_lines(product_code,material_code,quantity) VALUES(?,'11003',1)",prefix+"_已下架");
        try(Browser admin=new Browser()) {
            admin.login("admin");
            String path="/admin/catalog/catalog_products?query="+prefix+"&size=1";
            var first=admin.request("GET",path+"&status=未记录",null,false);
            assertThat(first.status()).isEqualTo(200);
            assertThat(first.body().path("total").asInt()).isEqualTo(2);
            assertThat(first.body().path("items").get(0).path("code").asString()).isEqualTo(prefix+"A");
            var second=admin.request("GET",path+"&status=未记录&page=2",null,false);
            assertThat(second.body().path("items").get(0).path("code").asString()).isEqualTo(prefix+"B");
            assertThat(second.body().path("total").asInt()).isEqualTo(2);
            var recorded=admin.request("GET",path+"&status=已记录",null,false);
            assertThat(recorded.body().path("total").asInt()).isEqualTo(1);
            assertThat(recorded.body().path("items").get(0).path("code").asString()).isEqualTo(prefix+"C");
            for(String special:com.wallace.whocool.service.CatalogTables.SPECIAL_STATUSES) {
                var result=admin.request("GET",path+"&status="+special,null,false);
                assertThat(result.status()).isEqualTo(200);
                assertThat(result.body().path("total").asInt()).isEqualTo(1);
                assertThat(result.body().path("items").get(0).path("status").asString()).isEqualTo(special);
            }
            assertThat(admin.request("GET",path,null,false).body().path("total").asInt()).isEqualTo(8);
            assertThat(admin.request("GET",path+"&status=INVALID",null,false).status()).isEqualTo(400);
            assertThat(admin.request("GET","/admin/catalog/catalog_materials?status=已记录",null,false).status()).isEqualTo(400);
        } finally {
            jdbc.update("DELETE FROM catalog_recipe_lines WHERE product_code LIKE ?",prefix+"%");
            jdbc.update("DELETE FROM catalog_products WHERE code LIKE ?",prefix+"%");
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
                var info=inventorySummary(own?"store-a":"store-b");
                String source=NativeReplies.inventory(info,List.of(new InventoryModels.Material(0,"M1","鸡肉","千克",new BigDecimal("100"),null,null,null))).rawResponseJson();
                jdbc.update("INSERT INTO inventory_ledgers(id,owner_id,account_id,document_id,raw_source_json,source_store_id,source_remote_id,source_store_name,inventory_date) VALUES(?,?,?,?,CAST(? AS jsonb),?,?,?,?)",UUID.randomUUID().toString(),owner,account,document,source,info.storeId(),info.remoteId(),info.storeName(),info.busiDate());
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
    void inventoryRemarksPersistValidateUnicodeLengthAndSupportLegacyWrites() throws Exception {
        String username = "inventory-remarks@example.com";
        long owner = createAccount(username, userRoleId);
        var account = businessAccounts.create(owner, "store-a", businessCipher.encrypt(owner, "store-a", "secret"), "");
        configureInventoryGateway();
        try (Browser browser = new Browser()) {
            browser.login(username);
            String root = "/manyibao-accounts/" + account.id() + "/inventory";
            long document = browser.request("POST", root + "/sync", null, true).body().get(0).path("id").asLong();
            browser.request("POST", root + "/" + document + "/fetch", null, true);
            var created = browser.request("POST", root + "/" + document + "/ledgers", null, true).body();
            assertThat(created.path("rows").get(0).path("remark").isNull()).isTrue();
            String path = root + "/ledgers/" + created.path("id").asString();
            String remark = "中" + "😀".repeat(199);
            var inputs = Map.of("0", Map.of("C", "12.5"));
            var saved = browser.request("PUT", path, Map.of("version", 0, "inputs", inputs,
                    "remarks", Map.of("0", remark)), true);
            assertThat(saved.status()).isEqualTo(200);
            assertThat(saved.body().path("rows").get(0).path("remark").asString()).isEqualTo(remark);
            for (var invalid : List.of(Map.of("0", remark + "字"), Map.of("2000", "越界行"))) {
                assertThat(browser.request("PUT", path, Map.of("version", 1, "inputs", inputs,
                        "remarks", invalid), true).status()).isEqualTo(400);
            }
            assertThat(browser.request("PUT", path, Map.of("version", 0, "inputs", inputs,
                    "remarks", Map.of()), true).status()).isEqualTo(409);
            assertThat(browser.request("PUT", path, Map.of("version", 1, "inputs", inputs), true).status()).isEqualTo(200);
            var row = browser.request("GET", path, null, false).body().path("rows").get(0);
            assertThat(row.path("remark").asString()).isEqualTo(remark);
            assertThat(row.path("inputs").path("C").asString()).isEqualTo("12.5");
            var cleared = browser.request("PUT", path, Map.of("version", 2, "inputs", inputs, "remarks", Map.of()), true);
            assertThat(cleared.status()).isEqualTo(200);
            assertThat(cleared.body().path("rows").get(0).path("remark").isNull()).isTrue();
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
            String source=jdbc.queryForObject("SELECT raw_source_json::text FROM inventory_ledgers WHERE id=?",String.class,id);
            assertThat(browser.request("PATCH", path + "/name", Map.of("name", "缺少版本"), true).status())
                    .isEqualTo(400);
            assertThat(browser.request("PATCH", path + "/name",
                    JSON.readTree("{\"name\":\"空版本\",\"version\":null}"), true).status()).isEqualTo(400);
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
            assertThat(jdbc.queryForObject("SELECT raw_source_json::text FROM inventory_ledgers WHERE id=?",String.class,id)).isEqualTo(source);
            assertThat(browser.request("GET",root+"/ledgers",null,false).body().path("items").get(0).path("name").asString()).isEqualTo("十月门店台账");
            assertThat(browser.request("GET",root,null,false).body().path("items").get(0).path("ledgers").get(0).path("name").asString()).isEqualTo("十月门店台账");
            var saved=browser.request("PUT",path,Map.of("version",2,"inputs",inputs),true);
            assertThat(saved.status()).isEqualTo(200);
            assertThat(saved.body().path("name").asString()).isEqualTo("十月门店台账");
        }
    }

    @Test
    void inventoryDeletesOnlyOwnedCurrentLedgerAndPreservesSourceAndOtherLedgers() throws Exception {
        long owner=createAccount("ledger-delete@example.com",userRoleId);
        createAccount("ledger-delete-other@example.com",userRoleId);
        var account=businessAccounts.create(owner,"store-a",businessCipher.encrypt(owner,"store-a","secret"),"");
        var other=businessAccounts.create(owner,"store-b",businessCipher.encrypt(owner,"store-b","secret-b"),"");
        configureInventoryGateway();
        try(Browser browser=new Browser();Browser outsider=new Browser();Browser guest=new Browser()) {
            browser.login("ledger-delete@example.com");outsider.login("ledger-delete-other@example.com");
            String root="/manyibao-accounts/"+account.id()+"/inventory";
            long document=browser.request("POST",root+"/sync",null,true).body().get(0).path("id").asLong();
            assertThat(browser.request("POST",root+"/"+document+"/fetch",null,true).status()).isEqualTo(200);
            var first=browser.request("POST",root+"/"+document+"/ledgers",null,true);
            var keep=browser.request("POST",root+"/"+document+"/ledgers",null,true);
            assertThat(first.status()).isEqualTo(201);assertThat(keep.status()).isEqualTo(201);
            String id=first.body().path("id").asString(),keepId=keep.body().path("id").asString(),path=root+"/ledgers/"+id;
            String raw=jdbc.queryForObject("SELECT raw_detail_json::text FROM inventory_documents WHERE id=?",String.class,document);
            var saved=browser.request("PUT",path,Map.of("version",0,"inputs",Map.of("0",Map.of("O","7"))),true);
            assertThat(saved.status()).isEqualTo(200);
            assertThat(guest.request("DELETE",path+"?version=1",null,true).status()).isEqualTo(401);
            assertThat(browser.request("DELETE",path+"?version=1",null,false).status()).isEqualTo(403);
            assertThat(outsider.request("DELETE",path+"?version=1",null,true).status()).isEqualTo(404);
            assertThat(browser.request("DELETE","/manyibao-accounts/"+other.id()+"/inventory/ledgers/"+id+"?version=1",null,true).status()).isEqualTo(404);
            assertThat(browser.request("DELETE",path+"?version=-1",null,true).status()).isEqualTo(400);
            assertThat(browser.request("DELETE",path,null,true).status()).isEqualTo(400);
            assertThat(browser.request("DELETE",path+"?version=0",null,true).status()).isEqualTo(409);
            assertThat(browser.request("GET",path,null,false).body().path("rows").get(0).path("inputs").path("O").asString()).isEqualTo("7");
            assertThat(browser.request("DELETE",path+"?version=1",null,true).status()).isEqualTo(204);
            assertThat(browser.request("GET",path,null,false).status()).isEqualTo(404);
            assertThat(browser.request("DELETE",path+"?version=1",null,true).status()).isEqualTo(404);
            assertThat(browser.request("PUT",path,Map.of("version",1,"inputs",Map.of()),true).status()).isEqualTo(404);
            assertThat(browser.request("PATCH",path+"/name",Map.of("version",1,"name","已删除台账"),true).status()).isEqualTo(404);
            assertThat(browser.request("GET",root+"/ledgers/"+keepId,null,false).body()).isEqualTo(keep.body());
            var remaining=browser.request("GET",root+"/ledgers",null,false).body();
            assertThat(remaining.path("total").asLong()).isEqualTo(1);
            assertThat(remaining.path("items").get(0).path("id").asString()).isEqualTo(keepId);
            assertThat(browser.request("GET",root,null,false).body().path("items").get(0).path("ledgers").size()).isEqualTo(1);
            assertThat(browser.request("DELETE",root+"/ledgers/"+keepId+"?version=0",null,true).status()).isEqualTo(204);
            assertThat(browser.request("GET",root+"/ledgers",null,false).body().path("total").asLong()).isZero();
            var original=browser.request("GET",root,null,false).body().path("items").get(0);
            assertThat(original.path("hasDetails").asBoolean()).isTrue();assertThat(original.path("ledgers").size()).isZero();
            assertThat(jdbc.queryForObject("SELECT raw_detail_json::text FROM inventory_documents WHERE id=?",String.class,document)).isEqualTo(raw);
            assertThat(browser.request("POST",root+"/"+document+"/ledgers",null,true).status()).isEqualTo(201);
            verify(inventoryGateway,times(1)).detail(any(),anyString(),eq("900"));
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
                assertThat(denied.request("GET","/admin/catalog/pending",null,false).status()).isEqualTo(403);
                for (String table:List.of("catalog_products","catalog_materials","catalog_recipe_lines","catalog_delivery_options",
                        "catalog_delivery_suppliers","catalog_supplier_materials","catalog_imports","catalog_source_rows","catalog_import_issues")) {
                    assertThat(denied.request("GET","/admin/catalog/"+table,null,false).status()).isEqualTo(403);
                }
                for (String method:List.of("POST","PUT","DELETE"))
                    assertThat(denied.request(method,"/admin/catalog/catalog_products",payload,true).status()).isEqualTo(403);
            }
            assertThat(admin.login("admin").status()).isEqualTo(200);
            var tables=admin.request("GET","/admin/catalog/tables",null,false);
            assertThat(tables.status()).isEqualTo(200);
            var tableNames=new java.util.ArrayList<String>();
            tables.body().forEach(table -> tableNames.add(table.path("name").asString()));
            assertThat(tableNames).containsExactlyInAnyOrder("catalog_pending_items","catalog_products","catalog_materials",
                    "catalog_recipe_lines","catalog_delivery_options","catalog_delivery_suppliers","catalog_supplier_materials");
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
            var deliveryEditValues=new java.util.HashMap<>(deliveryValues);deliveryEditValues.remove("delivery_code");deliveryEditValues.remove("delivery_unit");deliveryEditValues.put("conversion_factor","26.125");
            var deliveryEdit=Map.of("keys",Map.of("delivery_code","D-TEST","delivery_unit","袋"),"version",delivery.path("version").asString(),"values",deliveryEditValues);
            assertThat(admin.request("PUT","/admin/catalog/catalog_delivery_options",deliveryEdit,true).status()).isEqualTo(204);
            assertThat(admin.request("PUT","/admin/catalog/catalog_delivery_options",deliveryEdit,true).status()).isEqualTo(409);
            var latestDelivery=admin.request("GET","/admin/catalog/catalog_delivery_options?query=D-TEST",null,false).body().path("items").get(0);
            assertThat(latestDelivery.path("conversion_factor").asString()).isEqualTo("26.125");
            assertThat(admin.request("DELETE","/admin/catalog/catalog_delivery_options",Map.of("keys",Map.of("delivery_code","D-TEST","delivery_unit","袋"),"version",latestDelivery.path("version").asString()),true).status()).isEqualTo(204);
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
    void materialMatchingConfirmsOnceWithCompatibleUnitsAndRetainsSnapshot() throws Exception {
        createAccount("material-match@example.com", userRoleId);
        grantUserPermission("catalog:manage");
        String root = "/admin/catalog/material-matches/";
        try (Browser admin = new Browser(); Browser member = new Browser()) {
            admin.login("admin");
            member.login("material-match@example.com");
            jdbc.update("INSERT INTO catalog_materials(code,name,standard_unit) VALUES('match18-m','火星果粉','克')");
            jdbc.update("""
                    INSERT INTO catalog_delivery_options(delivery_code,delivery_name,delivery_unit,material_code,
                    conversion_factor,conversion_unit,specification)
                    VALUES('match18-d','星球果粉','袋','match18-m',500,'克','500克/袋')
                    """);
            long id = jdbc.queryForObject("""
                    INSERT INTO catalog_pending_items(target_table,record_key,data,missing_fields)
                    VALUES('catalog_delivery_options','{"delivery_code":"match18-d","delivery_unit":"箱"}',
                        '{"delivery_code":"match18-d","delivery_name":"星球果粉","delivery_unit":"箱","specification":"10袋/箱"}',
                        '["conversion_factor"]') RETURNING id
                    """, Long.class);
            String path = root + id;
            assertThat(member.request("GET", path, null, false).status()).isEqualTo(403);
            var initial = admin.request("GET", path, null, false);
            assertThat(initial.status()).as(initial.raw()).isEqualTo(200);
            assertThat(initial.raw()).contains("正式配送别名一致", "已有同配送编码", "配送单位不同");
            verifyNoInteractions(analysisService);
            String key = initial.body().path("fingerprint").asString();
            assertThat(admin.request("POST", path + "/explain?fingerprint=" + key, null, true).status()).isEqualTo(200);
            var payload = new java.util.HashMap<String, Object>();
            payload.put("fingerprint", key);
            payload.put("materialCode", "match18-m");
            payload.put("factor", "5");
            payload.put("unit", "千克");
            String save = path + "/confirm";
            assertThat(admin.request("POST", save, payload, true).status()).isEqualTo(400);
            payload.put("confirmed", true);
            assertThat(admin.request("POST", save, payload, false).status()).isEqualTo(403);
            assertThat(member.request("POST", save, payload, true).status()).isEqualTo(403);
            payload.put("unit", "升");
            assertThat(admin.request("POST", save, payload, true).status()).isEqualTo(400);
            payload.put("unit", "千克");
            payload.put("factor", "0");
            assertThat(admin.request("POST", save, payload, true).status()).isEqualTo(400);
            payload.put("factor", "5");
            jdbc.update("UPDATE catalog_materials SET name='火星果粉新版' WHERE code='match18-m'");
            assertThat(admin.request("POST", save, payload, true).status()).isEqualTo(409);
            assertThat(admin.request("GET", root + "recent", null, false).raw()).doesNotContain("match18-m");
            payload.put("fingerprint", admin.request("GET", path, null, false).body().path("fingerprint").asString());
            var result = admin.request("POST", save, payload, true);
            assertThat(result.status()).as(result.raw()).isEqualTo(204);
            assertThat(admin.request("POST", save, payload, true).status()).isEqualTo(409);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_delivery_options WHERE delivery_code='match18-d'",
                    Integer.class)).isEqualTo(2);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_pending_items WHERE id=?", Integer.class, id)).isZero();
            jdbc.update("UPDATE catalog_materials SET name='改名后' WHERE code='match18-m'");
            assertThat(admin.request("GET", root + "recent", null, false).raw()).contains("火星果粉新版", "千克", "match18-d")
                    .doesNotContain("改名后");
            assertThat(member.request("GET", root + "recent", null, false).status()).isEqualTo(403);
        } finally {
            jdbc.update("DELETE FROM catalog_material_match_confirmations WHERE delivery_code='match18-d'");
            jdbc.update("DELETE FROM catalog_pending_items WHERE data->>'delivery_code'='match18-d'");
            jdbc.update("DELETE FROM catalog_delivery_options WHERE delivery_code='match18-d'");
            jdbc.update("DELETE FROM catalog_materials WHERE code='match18-m'");
        }
    }

    @Test
    void recipeSuggestionsRequireConfirmationAndRejectStaleSourceMaterialAndTarget() throws Exception {
        String root = "/admin/catalog/recipes/recipe-ai-target/suggestions";
        createAccount("recipe-ai@example.com", userRoleId);
        try (Browser admin = new Browser(); Browser member = new Browser()) {
            admin.login("admin");
            member.login("recipe-ai@example.com");
            grantUserPermission("catalog:manage");
            assertThat(member.request("GET", root, null, false).status()).isEqualTo(403);
            jdbc.update("""
                    INSERT INTO catalog_products(code,name,status) VALUES
                    ('recipe-ai-target','火星芝士堡（小）',NULL),('recipe-ai-good','火星芝士堡',NULL),
                    ('recipe-ai-off','火星芝士堡（小）','_已下架'),('recipe-ai-bad','火星芝士堡（小）',NULL)
                    """);
            jdbc.update("INSERT INTO catalog_materials(code,name,standard_unit) VALUES('recipe-ai-m','芝士','片'),('recipe-ai-u','未知',NULL)");
            jdbc.update("""
                    INSERT INTO catalog_recipe_lines(product_code,material_code,quantity) VALUES
                    ('recipe-ai-good','recipe-ai-m',1),('recipe-ai-off','recipe-ai-m',1),('recipe-ai-bad','recipe-ai-u',1)
                    """);
            var response = admin.request("GET", root, null, false);
            assertThat(response.status()).as(response.raw()).isEqualTo(200);
            var preview = response.body();
            assertThat(response.raw()).contains("recipe-ai-good", "芝士", "片").doesNotContain("recipe-ai-off", "recipe-ai-bad");
            verifyNoInteractions(analysisService);
            var source = preview.path("candidates").get(0);
            String fingerprint = preview.path("fingerprint").asString();
            String explain = root + "/explain?fingerprint=" + fingerprint;
            assertThat(admin.request("POST", explain, null, true).status()).isEqualTo(200);
            var payload = new java.util.HashMap<String, Object>();
            payload.put("version", preview.path("version").asString());
            payload.put("source", "recipe-ai-good");
            payload.put("sourceVersion", source.path("version").asString());
            var selection = Map.of("id", source.path("lines").get(0).path("id").asString(), "quantity", "1.25");
            payload.put("lines", List.of(selection));
            String save = root + "/apply";
            assertThat(admin.request("POST", save, payload, true).status()).isEqualTo(400);
            payload.put("confirmed", true);
            assertThat(admin.request("POST", save, payload, false).status()).isEqualTo(403);
            assertThat(member.request("POST", save, payload, true).status()).isEqualTo(403);
            payload.put("lines", List.of(selection, selection));
            assertThat(admin.request("POST", save, payload, true).status()).isEqualTo(400);
            payload.put("lines", List.of(selection));
            jdbc.update("UPDATE catalog_materials SET standard_unit='克' WHERE code='recipe-ai-m'");
            assertThat(admin.request("POST", save, payload, true).status()).isEqualTo(409);
            assertThat(admin.request("POST", explain, null, true).status()).isEqualTo(409);
            payload.put("sourceVersion", admin.request("GET", root, null, false).body().path("candidates").get(0).path("version").asString());
            jdbc.update("UPDATE catalog_recipe_lines SET quantity=2 WHERE product_code='recipe-ai-good'");
            assertThat(admin.request("POST", save, payload, true).status()).isEqualTo(409);
            payload.put("sourceVersion", admin.request("GET", root, null, false).body().path("candidates").get(0).path("version").asString());
            jdbc.update("UPDATE catalog_products SET name='火星芝士堡（中）' WHERE code='recipe-ai-target'");
            assertThat(admin.request("POST", save, payload, true).status()).isEqualTo(409);
            payload.put("version", admin.request("GET", root, null, false).body().path("version").asString());
            assertThat(admin.request("POST", save, payload, true).status()).isEqualTo(204);
            assertThat(admin.request("POST", save, payload, true).status()).isEqualTo(409);
            assertThat(jdbc.queryForObject("SELECT quantity::text FROM catalog_recipe_lines WHERE product_code='recipe-ai-target'",
                    String.class)).isEqualTo("1.25");
        } finally {
            jdbc.update("DELETE FROM catalog_recipe_lines WHERE product_code LIKE 'recipe-ai-%'");
            jdbc.update("DELETE FROM catalog_products WHERE code LIKE 'recipe-ai-%'");
            jdbc.update("DELETE FROM catalog_materials WHERE code LIKE 'recipe-ai-%'");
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
            var overPrecision = List.of(Map.of("materialCode", "11003", "quantity", "0.000000001"));
            var invalidQuantity = Map.of("version", current.path("version").asString(), "lines", overPrecision);
            assertThat(admin.request("PUT", "/admin/catalog/recipes/" + code, invalidQuantity, true).status())
                    .isEqualTo(400);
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

    @Test
    void demandQueriesRequireLoginCsrfAndAccountOwnership() throws Exception {
        createAccount("demand@example.com", userRoleId);
        createAccount("demand-other@example.com", userRoleId);
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        when(demandGateway.demandPage(any(), anyString(), anyInt())).thenAnswer(call -> {
            calls.incrementAndGet();
            var business = (com.wallace.whocool.entity.ManyibaoAccount)call.getArgument(0);
            assertThat(business.username()).isEqualTo("demand-store");
            assertThat((String)call.getArgument(1)).isEqualTo("private-business-password");
            return new com.wallace.whocool.vo.PageView<>(List.of(
                new com.wallace.whocool.vo.DemandModels.Delivery("90071992547409930", "101", "测试门店", "PS001", "YH001",
                    LocalDate.of(2026,10,28), "9", "供应商", "YQS")), 1, call.getArgument(2), 30);
        });
        try (Browser owner = new Browser(); Browser other = new Browser(); Browser guest = new Browser()) {
            owner.login("demand@example.com"); other.login("demand-other@example.com");
            var created = owner.request("POST", "/manyibao-accounts", Map.of("username", "demand-store",
                "password", "private-business-password", "remark", "要货测试"), true);
            assertThat(created.status()).isEqualTo(201);
            long id = created.body().path("id").asLong();
            String endpoint = "/manyibao-accounts/" + id + "/demand/query";
            assertThat(guest.request("POST", endpoint, null, true).status()).isEqualTo(401);
            assertThat(owner.request("POST", endpoint, null, false).status()).isEqualTo(403);
            assertThat(other.request("POST", endpoint, null, true).status()).isEqualTo(404);
            assertThat(owner.request("POST", endpoint + "?page=0", null, true).status()).isEqualTo(400);
            assertThat(owner.request("POST", endpoint + "?page=501", null, true).status()).isEqualTo(400);
            assertThat(calls.get()).isZero();
            var result = owner.request("POST", endpoint, null, true);
            assertThat(result.status()).isEqualTo(200);
            assertThat(result.body().path("items").get(0).path("id").asString()).isEqualTo("90071992547409930");
            assertThat(result.raw()).doesNotContain("private-business-password", "ciphertext", "x-token");
            assertThat(calls.get()).isEqualTo(1);
        }
    }
    @Test
    void demandSharesOnlyWithinTheVerifiedUpstreamIdentityAndStore() throws Exception {
        createAccount("shared-demand-first@example.com",userRoleId);
        createAccount("shared-demand-second@example.com",userRoleId);
        var delivery=demandDelivery("9003","","101");
        when(demandGateway.demandPage(any(),anyString(),anyInt()))
            .thenReturn(new com.wallace.whocool.vo.PageView<>(List.of(delivery),1,1,30));
        when(demandGateway.demandDetails(any(),anyString(),any())).thenReturn(List.of(demandDetail(delivery,"4")));
        when(salesClient.cacheIdentity(any(),eq("shared-password"),eq("101")))
            .thenReturn(new com.wallace.whocool.service.ManyibaoClient.CacheIdentity("701","101"));
        try (Browser first=new Browser(); Browser second=new Browser()) {
            first.login("shared-demand-first@example.com");
            second.login("shared-demand-second@example.com");
            var binding=Map.of("username","shared-demand-store","password","shared-password","remark","");
            long firstId=first.request("POST","/manyibao-accounts",binding,true).body().path("id").asLong();
            long secondId=second.request("POST","/manyibao-accounts",binding,true).body().path("id").asLong();
            String firstPath="/manyibao-accounts/"+firstId+"/demand";
            String secondPath="/manyibao-accounts/"+secondId+"/demand";
            var selection=Map.of("deliveryIds",List.of("9003"));
            assertThat(first.request("POST",firstPath+"/query",null,true).status()).isEqualTo(200);
            assertThat(first.request("POST",firstPath+"/summary",selection,true).status()).isEqualTo(200);
            assertThat(second.request("POST",firstPath+"/summary",selection,true).status()).isEqualTo(404);
            assertThat(second.request("POST",secondPath+"/summary",selection,true).status()).isEqualTo(404);
            assertThat(second.request("POST",secondPath+"/query",null,true).status()).isEqualTo(200);
            var shared=second.request("POST",secondPath+"/summary",selection,true);
            assertThat(shared.status()).isEqualTo(200);
            assertThat(shared.body().path("cachedCount").asInt()).isEqualTo(1);
            assertThat(shared.body().path("goods").get(0).path("quantity").asString()).isEqualTo("4");
            verify(demandGateway).demandDetails(any(),anyString(),any());
        }
    }

    @Test
    void demandSummaryPersistsYsMergedDetailsReusesDatabaseCacheAndHonorsSelection() throws Exception {
        long ownerId=createAccount("cache-owner@example.com",userRoleId);
        long foreignOwner=createAccount("cache-other@example.com",userRoleId);
        var a=demandDelivery("9001","YS202611050000000000_101","101"); var b=demandDelivery("9002","YS202611050000000000_101","101");
        var unselected=demandDelivery("9004","YS202611050000000000_101","101"); var single=demandDelivery("9003","","101");
        when(demandGateway.demandPage(any(),anyString(),anyInt())).thenReturn(new com.wallace.whocool.vo.PageView<>(List.of(a,b,single),3,1,30));
        var fetches=new java.util.concurrent.atomic.AtomicInteger();
        when(demandGateway.demandDetails(any(),anyString(),any())).thenAnswer(call -> {
            fetches.incrementAndGet();
            var requested=(com.wallace.whocool.vo.DemandModels.Delivery)call.getArgument(2);
            return requested.id().equals("9003")?List.of(demandDetail(single,"4")):
                NativeReplies.merged(List.of(demandDetail(a,"2"),demandDetail(b,"3"),demandDetail(unselected,"7")));
        });
        try(Browser owner=new Browser();Browser other=new Browser();Browser guest=new Browser()) {
            owner.login("cache-owner@example.com");other.login("cache-other@example.com");
            var created=owner.request("POST","/manyibao-accounts",Map.of("username","cache-store","password","private-password","remark","缓存测试"),true);
            assertThat(created.status()).isEqualTo(201);
            long account=created.body().path("id").asLong();String base="/manyibao-accounts/"+account+"/demand";
            assertThat(owner.request("POST",base+"/query",null,true).status()).isEqualTo(200);
            var first=owner.request("POST",base+"/summary",Map.of("deliveryIds",List.of("9001")),true);
            assertThat(first.status()).isEqualTo(200);assertThat(first.body().path("goods").get(0).path("quantity").asString()).isEqualTo("2");
            assertThat(fetches.get()).isEqualTo(1);
            var two=owner.request("POST",base+"/summary",Map.of("deliveryIds",List.of("9001","9002")),true);
            assertThat(two.status()).isEqualTo(200);assertThat(two.body().path("goods").get(0).path("quantity").asString()).isEqualTo("5");
            assertThat(two.body().path("cachedCount").asInt()).isEqualTo(2);assertThat(fetches.get()).isEqualTo(1);
            var all=owner.request("POST",base+"/summary",Map.of("deliveryIds",List.of("9001","9002","9003")),true);
            assertThat(all.status()).isEqualTo(200);assertThat(all.body().path("goods").get(0).path("quantity").asString()).isEqualTo("9");
            assertThat(all.body().path("orderCount").asInt()).isEqualTo(2);assertThat(fetches.get()).isEqualTo(2);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM demand_documents WHERE account_id=? AND raw_detail_json IS NOT NULL",Integer.class,account)).isEqualTo(4);
            String before=jdbc.queryForObject("SELECT raw_detail_json::text FROM demand_documents WHERE account_id=? AND remote_id='9001'",String.class,account);
            doThrow(new IllegalStateException("Cached requests must not reach upstream")).when(demandGateway).demandDetails(any(),anyString(),any());
            assertThat(owner.request("POST",base+"/query",null,true).status()).isEqualTo(200);
            var cached=owner.request("POST",base+"/summary",Map.of("deliveryIds",List.of("9001","9002","9003")),true);
            assertThat(cached.status()).isEqualTo(200);assertThat(cached.body().path("cachedCount").asInt()).isEqualTo(3);
            assertThat(cached.body().path("goods").get(0).path("quantity").asString()).isEqualTo("9");
            assertThat(jdbc.queryForObject("SELECT raw_detail_json::text FROM demand_documents WHERE account_id=? AND remote_id='9001'",String.class,account)).isEqualTo(before);
            // 普通用户上报全部未匹配项，服务端从缓存提取四项资料，并按编码去重。
            var selection=Map.of("deliveryIds",List.of("9001","9002","9003"));
            assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_pending_items WHERE data->>'delivery_code'='D-CACHE'",Integer.class)).isEqualTo(1);
            var report=owner.request("POST",base+"/report-unmatched",selection,true);
            assertThat(report.status()).isEqualTo(200);
            assertThat(report.body().path("reportedCount").asInt()).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_delivery_options WHERE delivery_code='D-CACHE'",Integer.class)).isZero();
            var draft=jdbc.queryForMap("SELECT data->>'delivery_name' AS delivery_name,data->>'specification' AS specification,data->>'delivery_unit' AS delivery_unit,data->>'material_code' AS material_code,data->>'conversion_factor' AS conversion_factor,data->>'conversion_unit' AS conversion_unit FROM catalog_pending_items WHERE data->>'delivery_code'='D-CACHE'");
            assertThat(draft.get("delivery_name")).isEqualTo("测试货物");
            assertThat(draft.get("specification")).isEqualTo("规格");
            assertThat(draft.get("delivery_unit")).isEqualTo("箱");
            assertThat(draft.get("material_code")).isNull();
            assertThat(draft.get("conversion_factor")).isNull();
            assertThat(draft.get("conversion_unit")).isNull();
            var repeat=owner.request("POST",base+"/report-unmatched",selection,true);
            assertThat(repeat.status()).isEqualTo(200);
            assertThat(repeat.body().path("reportedCount").asInt()).isZero();
            assertThat(repeat.body().path("existingCount").asInt()).isEqualTo(1);
            assertThat(other.request("POST",base+"/report-unmatched",selection,true).status()).isEqualTo(404);
            assertThat(guest.request("POST",base+"/report-unmatched",selection,true).status()).isEqualTo(401);
            assertThat(owner.request("POST",base+"/report-unmatched",selection,false).status()).isEqualTo(403);
            assertThat(owner.request("POST",base+"/report-unmatched",Map.of("deliveryIds",List.of("999999")),true).status()).isEqualTo(404);
            assertThat(owner.request("GET","/admin/catalog/catalog_delivery_options",null,false).status()).isEqualTo(403);
            try(Browser admin=new Browser()) {
                admin.login("admin");
                var pending=admin.request("GET","/admin/catalog/pending?query=D-CACHE",null,false);
                assertThat(pending.status()).isEqualTo(200);
                var row=pending.body().path("items").get(0);
                assertThat(row.path("target_table").asString()).isEqualTo("catalog_delivery_options");
                assertThat(row.path("missing_labels").asString()).contains("物料编码","换算系数");
                var completed=Map.of("keys",Map.of("delivery_code","D-CACHE"),"version",row.path("version").asString(),
                    "values",Map.of("delivery_code","D-CACHE","delivery_name","管理员补齐货物","specification","新规格","delivery_unit","箱",
                        "material_code","11003","conversion_factor","10","conversion_unit","片"));
                String completePath="/admin/catalog/pending/"+row.path("id").asString()+"/complete";
                assertThat(owner.request("POST",completePath,completed,true).status()).isEqualTo(403);
                assertThat(admin.request("POST",completePath,completed,false).status()).isEqualTo(403);
                assertThat(admin.request("POST",completePath,Map.of("version",row.path("version").asString(),"values",Map.of()),true).status()).isEqualTo(400);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_pending_items WHERE data->>'delivery_code'='D-CACHE'",Integer.class)).isEqualTo(1);
                assertThat(admin.request("POST",completePath,completed,true).status()).isEqualTo(204);
                assertThat(admin.request("POST",completePath,completed,true).status()).isEqualTo(409);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_pending_items WHERE data->>'delivery_code'='D-CACHE'",Integer.class)).isZero();
                // 同一张待完善表还可保存商品、物料和组合业务主键的配方，无配送字段依赖。
                var targets=List.of("catalog_products","catalog_materials","catalog_recipe_lines");
                var data=List.of(Map.of("code","P-PENDING","name","待完善商品"),Map.of("code","M-PENDING","name","待完善物料","standard_unit","克"),
                    Map.of("product_code","P-PENDING","material_code","M-PENDING","quantity","2"));
                var keys=List.of(Map.of("code","P-PENDING"),Map.of("code","M-PENDING"),Map.of("product_code","P-PENDING","material_code","M-PENDING"));
                for(int index=0;index<targets.size();index++) {
                    var completeValues=new java.util.LinkedHashMap<String,String>(data.get(index));
                    if(index==0)completeValues.put("status",null);
                    long pendingId=jdbc.queryForObject("INSERT INTO catalog_pending_items(target_table,record_key,data,missing_fields) VALUES(?,?::jsonb,?::jsonb,'[]') RETURNING id",Long.class,
                        targets.get(index),JSON.writeValueAsString(keys.get(index)),JSON.writeValueAsString(completeValues));
                    String pendingVersion=jdbc.queryForObject("SELECT xmin::text FROM catalog_pending_items WHERE id=?",String.class,pendingId);
                    assertThat(admin.request("POST","/admin/catalog/pending/"+pendingId+"/complete",Map.of("version",pendingVersion,"values",completeValues),true).status()).isEqualTo(204);
                }
            }
            var afterCompletion=owner.request("POST",base+"/report-unmatched",selection,true);
            assertThat(afterCompletion.status()).isEqualTo(200);
            assertThat(afterCompletion.body().path("reportedCount").asInt()).isZero();
            assertThat(jdbc.queryForObject("SELECT delivery_name FROM catalog_delivery_options WHERE delivery_code='D-CACHE'",String.class)).isEqualTo("管理员补齐货物");
            assertThat(fetches.get()).isEqualTo(2);
            // A newly constructed cache service has no in-memory state and must still use the database.
            var mapper=demandDocuments;
            var newCache=new com.wallace.whocool.service.DemandCacheService(businessAccounts,mapper,businessCipher,demandGateway,transactions,new com.wallace.whocool.service.ManyibaoResponseParser(JSON),salesClient,
                new com.wallace.whocool.service.ManyibaoBusinessCache(businessCacheMapper, JSON));
            long actualOwner=jdbc.queryForObject("SELECT owner_id FROM manyibao_accounts WHERE id=?",Long.class,account);
            assertThat(newCache.detail(actualOwner,account,"9001").detail().lines().getFirst().quantity()).isEqualByComparingTo("2");
            assertThat(other.request("POST",base+"/summary",Map.of("deliveryIds",List.of("9001")),true).status()).isEqualTo(404);
            assertThat(guest.request("POST",base+"/summary",Map.of("deliveryIds",List.of("9001")),true).status()).isEqualTo(401);
            assertThat(owner.request("POST",base+"/summary",Map.of("deliveryIds",List.of("9001")),false).status()).isEqualTo(403);
            assertThat(owner.request("POST",base+"/summary",Map.of("deliveryIds",List.of("9001","9001")),true).status()).isEqualTo(400);
            assertThat(owner.request("POST",base+"/summary",Map.of("deliveryIds",List.of()),true).status()).isEqualTo(400);
            assertThat(owner.request("POST",base+"/summary",Map.of("deliveryIds",List.of("999999")),true).status()).isEqualTo(404);
            var another=owner.request("POST","/manyibao-accounts",Map.of("username","other-cache-store","password","password","remark",""),true).body().path("id").asLong();
            assertThat(owner.request("POST","/manyibao-accounts/"+another+"/demand/summary",Map.of("deliveryIds",List.of("9001")),true).status()).isEqualTo(404);
            assertThat(owner.request("PUT","/manyibao-accounts/"+account,Map.of("username","rebound-store","password","","remark",""),true).status()).isEqualTo(409);
            if (mysql()) {
                assertThat(businessAccounts.update(ownerId, account, "forbidden-rebind", "test", "", "13", null)).isNull();
            } else {
                org.assertj.core.api.Assertions.assertThatThrownBy(()->jdbc.update("UPDATE manyibao_accounts SET username='forbidden-rebind' WHERE id=?",account)).isInstanceOf(org.springframework.dao.DataAccessException.class);
            }
            org.assertj.core.api.Assertions.assertThatThrownBy(()->jdbc.update("INSERT INTO demand_documents(owner_id,account_id,remote_id,store_id,store_name,deliver_date) VALUES(?,?,'999','101','bad',CURRENT_DATE)",foreignOwner,account)).isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThat(cached.raw()).doesNotContain("private-password","passwordCiphertext","x-token");
        }
    }

    @Test
    void demandCacheRejectsForeignMergedChildrenWithoutSavingPartialDetails() throws Exception {
        createAccount("cache-atomic@example.com",userRoleId);
        var a=demandDelivery("1101","YH-ATOMIC","101"); var b=demandDelivery("1102","YH-ATOMIC","101");
        when(demandGateway.demandPage(any(),anyString(),anyInt())).thenReturn(new com.wallace.whocool.vo.PageView<>(List.of(a,b),2,1,30));
        when(demandGateway.demandDetails(any(),anyString(),any())).thenReturn(List.of(demandDetail(a,"2"),demandDetail(demandDelivery("1102","YH-ATOMIC","999"),"3")));
        try(Browser owner=new Browser()) {
            owner.login("cache-atomic@example.com");
            long account=owner.request("POST","/manyibao-accounts",Map.of("username","atomic-store","password","password","remark",""),true).body().path("id").asLong();
            String base="/manyibao-accounts/"+account+"/demand";
            assertThat(owner.request("POST",base+"/query",null,true).status()).isEqualTo(200);
            assertThat(owner.request("POST",base+"/summary",Map.of("deliveryIds",List.of("1101")),true).status()).isEqualTo(502);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM demand_documents WHERE account_id=? AND raw_detail_json IS NOT NULL",Integer.class,account)).isZero();
            when(demandGateway.demandDetails(any(),anyString(),any())).thenReturn(List.of(demandDetail(a,"2"),demandDetail(b,"3")));
            var retried=owner.request("POST",base+"/summary",Map.of("deliveryIds",List.of("1101","1102")),true);
            assertThat(retried.status()).isEqualTo(200);assertThat(retried.body().path("goods").get(0).path("quantity").asString()).isEqualTo("5");
        }
    }

    @Test
    void ambiguousDeliveryUnitStagesWithoutMaterialAndBlankUnitDoesNotStage() throws Exception {
        String code = "D-AMBIGUOUS-UNIT";
        jdbc.update("""
                INSERT INTO catalog_delivery_options(delivery_code, delivery_name, delivery_unit,
                    material_code, conversion_factor, conversion_unit)
                VALUES (?, '腿肉', '箱', '11003', 150, '片'), (?, '沙拉酱', '包', '21004', 25, '克')
                """, code, code);
        var delivery = demandDelivery("1202", "", "101");
        var rows = List.of(
                new com.wallace.whocool.vo.DemandModels.Line("L1", code, "配送货物", "", "袋",
                        BigDecimal.ONE, null, null, null),
                new com.wallace.whocool.vo.DemandModels.Line("L2", code, "配送货物", "", "",
                        BigDecimal.ONE, null, null, null));
        when(demandGateway.demandPage(any(), anyString(), anyInt()))
                .thenReturn(new com.wallace.whocool.vo.PageView<>(List.of(delivery), 1, 1, 30));
        when(demandGateway.demandDetails(any(), anyString(), any()))
                .thenReturn(List.of(NativeReplies.demand(delivery, rows)));

        try (Browser admin = new Browser()) {
            admin.login("admin");
            var account = admin.request("POST", "/manyibao-accounts",
                    Map.of("username", "ambiguous-unit-store", "password", "private-password", "remark", ""), true);
            String base = "/manyibao-accounts/" + account.body().path("id").asLong() + "/demand";
            assertThat(admin.request("POST", base + "/query", null, true).status()).isEqualTo(200);
            var report = admin.request("POST", base + "/report-unmatched",
                    Map.of("deliveryIds", List.of(delivery.id())), true);
            assertThat(report.status()).isEqualTo(200);
            assertThat(report.body().path("reportedCount").asInt()).isZero();
            assertThat(report.body().path("existingCount").asInt()).isEqualTo(1);
            var pending = jdbc.queryForList("""
                    SELECT data->>'delivery_unit' AS unit, data->>'material_code' AS material,
                           data->>'conversion_unit' AS conversion_unit, missing_fields::text AS missing_fields
                    FROM catalog_pending_items WHERE data->>'delivery_code'=?
                    """, code);
            assertThat(pending).singleElement().satisfies(draft -> {
                assertThat(draft.get("unit")).isEqualTo("袋");
                assertThat(draft.get("material")).isNull();
                assertThat(draft.get("conversion_unit")).isNull();
                assertThat(draft.get("missing_fields")).asString().contains("material_code", "conversion_unit");
            });
        } finally {
            jdbc.update("DELETE FROM catalog_pending_items WHERE data->>'delivery_code'=?", code);
            jdbc.update("DELETE FROM catalog_delivery_options WHERE delivery_code=?", code);
        }
    }

    @Test
    void demandReportUnitMismatchStoresActualUnitAndUpdatesOnlyAfterAdminCompletion() throws Exception {
        createAccount("unit-report@example.com",userRoleId);
        var delivery=demandDelivery("1201","","101");
        var line=new com.wallace.whocool.vo.DemandModels.Line("L1201","D-UNIT-REPORT","待核对腿肉","25片/包","包",new BigDecimal("2"),null,null,null);
        jdbc.update("INSERT INTO catalog_delivery_options(delivery_code,delivery_name,specification,delivery_unit,material_code,conversion_factor,conversion_unit) VALUES('D-UNIT-REPORT','原腿肉','150片/箱','箱','11003',150,'片')");
        when(demandGateway.demandPage(any(),anyString(),anyInt())).thenReturn(new com.wallace.whocool.vo.PageView<>(List.of(delivery),1,1,30));
        when(demandGateway.demandDetails(any(),anyString(),any())).thenReturn(List.of(NativeReplies.demand(delivery,List.of(line))));
        try(Browser owner=new Browser();Browser admin=new Browser()) {
            owner.login("unit-report@example.com");admin.login("admin");
            var account=owner.request("POST","/manyibao-accounts",Map.of("username","unit-store","password","private-password","remark",""),true);
            String base="/manyibao-accounts/"+account.body().path("id").asLong()+"/demand";
            var selected=Map.of("deliveryIds",List.of("1201"));
            assertThat(owner.request("POST",base+"/query",null,true).status()).isEqualTo(200);
            assertThat(owner.request("POST",base+"/summary",selected,true).body().path("goods").get(0).path("mapping").path("status").asString()).startsWith("配送单位不一致：");
            var first=owner.request("POST",base+"/report-unmatched",selected,true);
            assertThat(first.status()).isEqualTo(200);assertThat(first.body().path("reportedCount").asInt()).isZero();
            var stored=jdbc.queryForMap("SELECT action,base_version,data->>'delivery_unit' AS unit,data->>'material_code' AS material,data->>'conversion_factor' AS factor,data->>'conversion_unit' AS conversion_unit FROM catalog_pending_items WHERE data->>'delivery_code'='D-UNIT-REPORT'");
            assertThat(stored.get("action")).isEqualTo("create");assertThat(stored.get("base_version")).isNull();
            assertThat(stored.get("unit")).isEqualTo("包");assertThat(stored.get("material")).isEqualTo("11003");
            assertThat(stored.get("factor")).isNull();assertThat(stored.get("conversion_unit")).isEqualTo("片");
            assertThat(jdbc.queryForObject("SELECT delivery_unit FROM catalog_delivery_options WHERE delivery_code='D-UNIT-REPORT'",String.class)).isEqualTo("箱");
            assertThat(owner.request("POST",base+"/report-unmatched",selected,true).body().path("existingCount").asInt()).isEqualTo(1);
            var pending=admin.request("GET","/admin/catalog/pending?query=D-UNIT-REPORT",null,false).body().path("items").get(0);
            assertThat(pending.path("missing_labels").asString()).isEqualTo("换算系数");
            String complete="/admin/catalog/pending/"+pending.path("id").asString()+"/complete";
            var values=Map.of("delivery_code","D-UNIT-REPORT","delivery_name","待核对腿肉","specification","25片/包","delivery_unit","包","material_code","11003","conversion_factor","25","conversion_unit","片");
            var body=Map.of("version",pending.path("version").asString(),"values",values);
            assertThat(owner.request("POST",complete,body,true).status()).isEqualTo(403);
            assertThat(admin.request("POST",complete,body,true).status()).isEqualTo(204);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_delivery_options WHERE delivery_code='D-UNIT-REPORT'",Integer.class)).isEqualTo(2);
            assertThat(jdbc.queryForObject("SELECT conversion_factor FROM catalog_delivery_options WHERE delivery_code='D-UNIT-REPORT' AND delivery_unit='箱'",BigDecimal.class)).isEqualByComparingTo("150");
            assertThat(jdbc.queryForObject("SELECT conversion_factor FROM catalog_delivery_options WHERE delivery_code='D-UNIT-REPORT' AND delivery_unit='包'",BigDecimal.class)).isEqualByComparingTo("25");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_pending_items WHERE data->>'delivery_code'='D-UNIT-REPORT'",Integer.class)).isZero();
            assertThat(owner.request("POST",base+"/report-unmatched",selected,true).body().path("reportedCount").asInt()).isZero();
            assertThat(owner.request("POST",base+"/summary",selected,true).body().path("goods").get(0).path("mapping").path("quantity").asString()).isEqualTo("50");
            // 同一编码的箱和包各自编辑与删除，不会误操作另一行。
            var all=admin.request("GET","/admin/catalog/catalog_delivery_options?query=D-UNIT-REPORT",null,false).body().path("items");
            tools.jackson.databind.JsonNode box=null,pack=null;
            for(var item:all) {if(item.path("delivery_unit").asString().equals("箱"))box=item;else pack=item;}
            var boxValues=Map.of("material_code","11003","delivery_name","箱规格修订","specification","151片/箱","conversion_factor","151","conversion_unit","片");
            assertThat(admin.request("PUT","/admin/catalog/catalog_delivery_options",Map.of("keys",Map.of("delivery_code","D-UNIT-REPORT","delivery_unit","箱"),"version",box.path("version").asString(),"values",boxValues),true).status()).isEqualTo(204);
            assertThat(jdbc.queryForObject("SELECT conversion_factor FROM catalog_delivery_options WHERE delivery_code='D-UNIT-REPORT' AND delivery_unit='包'",BigDecimal.class)).isEqualByComparingTo("25");
            assertThat(admin.request("POST","/admin/catalog/catalog_delivery_options",Map.of("values",values),true).status()).isEqualTo(409);
            assertThat(admin.request("DELETE","/admin/catalog/catalog_delivery_options",Map.of("keys",Map.of("delivery_code","D-UNIT-REPORT","delivery_unit","包"),"version",pack.path("version").asString()),true).status()).isEqualTo(204);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_delivery_options WHERE delivery_code='D-UNIT-REPORT' AND delivery_unit='箱'",Integer.class)).isEqualTo(1);
        }
    }

    @Test
    void demandSupplierCandidatesUseMaterialIdDeduplicateAndRequireAdminCompletion() throws Exception {
        var account=businessAccounts.create(adminId,"supplier-fixture",businessCipher.encrypt(adminId,"supplier-fixture","secret"),"");
        String id="SUPPLIER-"+UUID.randomUUID();String existing=id+"-KNOWN";
        jdbc.update("INSERT INTO catalog_supplier_materials(manyibao_material_id,material_name,storage_condition) VALUES(?, '已有物料', '常温')",existing);
        var info=demandDelivery("14001","","101");
        var line=new com.wallace.whocool.vo.DemandModels.Line("line-id","delivery-code","供应商候选物料","规格","箱",BigDecimal.ONE,null,null,null,id,"明细供应商");
        var known=new com.wallace.whocool.vo.DemandModels.Line("other-line","other-code","已有物料","","箱",BigDecimal.ONE,null,null,null,existing,"");
        var legacy=new com.wallace.whocool.vo.DemandModels.Line("legacy-line","legacy-code","无物料ID","","箱",BigDecimal.ONE,null,null,null);
        var source=new com.wallace.whocool.vo.DemandModels.Source(info,java.time.OffsetDateTime.now(),true,List.of(line,line,known,legacy));
        try {
            // 读取永久缓存进行首次汇总即自动生成候选，无需调用上报接口。
            demandDocuments.upsert(adminId,account.id(),info);
            demandDocuments.cache(adminId,account.id(),info.id(),NativeReplies.demand(info,source.lines()).rawResponseJson());
            try(Browser admin=new Browser()) {
                admin.login("admin");
                String path="/manyibao-accounts/"+account.id()+"/demand/summary";
                assertThat(admin.request("POST",path,Map.of("deliveryIds",List.of(info.id())),true).status()).isEqualTo(200);
                assertThat(admin.request("POST",path,Map.of("deliveryIds",List.of(info.id())),true).status()).isEqualTo(200);
            }
            assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_pending_items WHERE data->>'manyibao_material_id' LIKE ?",Integer.class,id+"%")).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_supplier_materials WHERE manyibao_material_id=?",Integer.class,id)).isZero();
            var data=jdbc.queryForMap("SELECT data->>'supplier_name' supplier,data->>'contact_phone' phone,data->>'storage_condition' storage FROM catalog_pending_items WHERE data->>'manyibao_material_id'=?",id);
            assertThat(data.get("supplier")).isEqualTo("明细供应商");assertThat(data.get("phone")).isNull();assertThat(data.get("storage")).isNull();
            jdbc.update("UPDATE catalog_pending_items SET data=jsonb_set(data,'{supplier_name}','\"人工修订\"') WHERE data->>'manyibao_material_id'=?",id);
            demandSuppliers.stage(account,List.of(source));
            assertThat(jdbc.queryForObject("SELECT data->>'supplier_name' FROM catalog_pending_items WHERE data->>'manyibao_material_id'=?",String.class,id)).isEqualTo("人工修订");
            createAccount("supplier-reader@example.com",userRoleId);
            try(Browser admin=new Browser();Browser reader=new Browser()) {
                admin.login("admin");reader.login("supplier-reader@example.com");
                var page=admin.request("GET","/admin/catalog/pending?query="+id,null,false);
                assertThat(page.status()).isEqualTo(200);var row=page.body().path("items").get(0);
                assertThat(row.path("source_type").asString()).isEqualTo("demand_supplier");
                assertThat(row.path("source_label").asString()).startsWith("要货：");
                var values=Map.of("manyibao_material_id",id,"material_name","供应商候选物料","supplier_name","人工修订","contact_phone","13800138000","storage_condition","冷冻");
                var request=Map.of("version",row.path("version").asString(),"values",values);
                String path="/admin/catalog/pending/"+row.path("id").asString()+"/complete";
                assertThat(reader.request("POST",path,request,true).status()).isEqualTo(403);
                assertThat(admin.request("POST",path,request,true).status()).isEqualTo(204);
                demandSuppliers.stage(account,List.of(source));
                assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_pending_items WHERE data->>'manyibao_material_id'=?",Integer.class,id)).isZero();
                assertThat(jdbc.queryForObject("SELECT storage_condition FROM catalog_supplier_materials WHERE manyibao_material_id=?",String.class,id)).isEqualTo("冷冻");
            }
        } finally {
            jdbc.update("DELETE FROM catalog_pending_items WHERE data->>'manyibao_material_id' LIKE ?",id+"%");
            jdbc.update("DELETE FROM catalog_supplier_materials WHERE manyibao_material_id IN (?,?)",id,existing);
        }
    }
    private com.wallace.whocool.vo.DemandModels.Delivery demandDelivery(String id,String order,String store) {
        return new com.wallace.whocool.vo.DemandModels.Delivery(id,store,"门店"+store,"PS"+id,order,LocalDate.of(2026,10,27),"9","供应商","YQS");
    }
    private com.wallace.whocool.vo.DemandModels.Detail demandDetail(com.wallace.whocool.vo.DemandModels.Delivery info,String quantity) {
        return NativeReplies.demand(info,List.of(new com.wallace.whocool.vo.DemandModels.Line("L"+info.id(),"D-CACHE","测试货物","规格","箱",new BigDecimal(quantity),null,null,null)));
    }

    @Test
    void fullRepliesStayInExistingCachesAndLedgersKeepTheirOwnSnapshot() throws Exception {
        var account=businessAccounts.create(adminId,"store-a",businessCipher.encrypt(adminId,"store-a","secret"),"");
        String raw="{\"code\":200,\"data\":{\"unknown\":[null,{\"materialId\":12345}],\"exact\":0.12345678901234567890},\"msg\":\"完整回复\"}";
        configureInventoryGateway();
        var listed=inventories.synchronize(adminId,account.id()).getFirst();
        var rows=List.of(new InventoryModels.Material(0,"RAW-MATERIAL","原件物料","克",new BigDecimal("0.12345678"),null,null,null));
        when(inventoryGateway.detail(any(),anyString(),eq("900"))).thenReturn(NativeReplies.inventory(inventorySummary("store-a"),rows,raw));
        inventories.fetchDetail(adminId,account.id(),listed.id());
        var ledger=inventories.createLedger(adminId,account.id(),listed.id());
        assertThat(PRECISE_JSON.readTree(jdbc.queryForObject("SELECT raw_detail_json FROM inventory_documents WHERE id=?",
                    String.class, listed.id())).path("data").path("exact").asString()).isEqualTo("0.12345678901234567890");
        assertThat(PRECISE_JSON.readTree(jdbc.queryForObject("SELECT raw_source_json FROM inventory_ledgers WHERE id=?",
                    String.class, ledger.id())).path("data").path("exact").asString()).isEqualTo("0.12345678901234567890");
        when(inventoryGateway.detail(any(),anyString(),eq("900"))).thenReturn(NativeReplies.inventory(inventorySummary("store-a"),rows,raw.replace("0.12345678901234567890","9")));
        inventories.fetchDetail(adminId,account.id(),listed.id());
        assertThat(PRECISE_JSON.readTree(jdbc.queryForObject("SELECT raw_source_json FROM inventory_ledgers WHERE id=?",
                    String.class, ledger.id())).path("data").path("exact").asString()).isEqualTo("0.12345678901234567890");
        var delivery=demandDelivery("15001","","101");
        when(demandGateway.demandPage(any(),anyString(),anyInt())).thenReturn(new com.wallace.whocool.vo.PageView<>(List.of(delivery),1,1,30,raw));
        var detail=demandDetail(delivery,"0.3333");
        when(demandGateway.demandDetails(any(),anyString(),any())).thenReturn(List.of(NativeReplies.demand(delivery,detail.lines(),raw)));
        try(Browser admin=new Browser()) {
            admin.login("admin");String base="/manyibao-accounts/"+account.id()+"/demand";
            assertThat(admin.request("POST",base+"/query",null,true).status()).isEqualTo(200);
            var firstSummary=admin.request("POST",base+"/summary",Map.of("deliveryIds",List.of("15001")),true);
            assertThat(firstSummary.status()).isEqualTo(200);
            doThrow(new IllegalStateException("Local cache must not call upstream")).when(demandGateway).demandDetails(any(),anyString(),any());
            assertThat(admin.request("POST",base+"/summary",Map.of("deliveryIds",List.of("15001")),true).status()).isEqualTo(200);

            var history=admin.request("GET",base+"/records",null,false);
            assertThat(history.status()).isEqualTo(200);
            assertThat(history.body().path("total").asInt()).isEqualTo(2);
            var record=history.body().path("items").get(1);
            assertThat(record.path("startDate").asString()).isEqualTo("2026-10-27");
            assertThat(record.path("orderCount").asInt()).isEqualTo(1);
            assertThat(record.path("name").asString()).isEqualTo(listed.storeName() + " 2026-10-27 要货");
            assertThat(record.path("version").asLong()).isZero();
            assertThat(record.path("deliveryDates")).isEqualTo(JSON.readTree("[\"2026-10-27\"]"));

            String recordPath="/demand/records/"+record.path("id").asString();
            var saved=admin.request("GET","/manyibao-accounts/"+account.id()+recordPath,null,false);
            assertThat(saved.status()).isEqualTo(200);
            assertThat(saved.body().path("summary")).isEqualTo(firstSummary.body());
            assertThat(saved.body().path("ledger").path("unclassified").get(0).path("productName").asString()).isEqualTo("测试货物");

            var other=businessAccounts.create(adminId,"other-store",businessCipher.encrypt(adminId,"other-store","secret"),"");
            assertThat(admin.request("GET","/manyibao-accounts/"+other.id()+recordPath,null,false).status()).isEqualTo(404);
            assertThat(admin.request("DELETE","/manyibao-accounts/"+other.id()+recordPath,null,true).status()).isEqualTo(404);
            String ownedRecord="/manyibao-accounts/"+account.id()+recordPath;
            var rename=Map.of("name","  十月底补货  ","version",0);
            assertThat(admin.request("PATCH","/manyibao-accounts/"+other.id()+recordPath+"/name",rename,true).status()).isEqualTo(404);
            assertThat(admin.request("PATCH",ownedRecord+"/name",rename,false).status()).isEqualTo(403);
            assertThat(admin.request("PATCH",ownedRecord+"/name",Map.of("name"," ","version",0),true).status()).isEqualTo(400);
            var renamed=admin.request("PATCH",ownedRecord+"/name",rename,true);
            assertThat(renamed.status()).isEqualTo(200);
            assertThat(renamed.body().path("name").asString()).isEqualTo("十月底补货");
            assertThat(renamed.body().path("version").asLong()).isEqualTo(1);
            assertThat(admin.request("PATCH",ownedRecord+"/name",rename,true).status()).isEqualTo(409);
            assertThat(admin.request("GET",base+"/records",null,false).body().path("items").get(1).path("name").asString()).isEqualTo("十月底补货");
            assertThat(admin.request("GET",ownedRecord,null,false).body()).isEqualTo(saved.body());
            assertThat(admin.request("DELETE",ownedRecord,null,false).status()).isEqualTo(403);
            assertThat(admin.request("DELETE",ownedRecord,null,true).status()).isEqualTo(204);
            assertThat(admin.request("GET",ownedRecord,null,false).status()).isEqualTo(404);
            assertThat(admin.request("GET",base+"/records",null,false).body().path("total").asInt()).isEqualTo(1);
        }
        assertThat(PRECISE_JSON.readTree(jdbc.queryForObject("SELECT raw_detail_json FROM demand_documents WHERE account_id=? AND remote_id='15001'",
                    String.class, account.id())).path("data").path("exact").asString()).isEqualTo("0.12345678901234567890");
        assertThat(jdbc.queryForObject("SELECT raw_list_json->>'code' FROM demand_documents WHERE account_id=? AND remote_id='15001'",String.class,account.id())).isEqualTo("200");
        assertThat(hasLegacyCache()).isFalse();
    }
    private void configureInventoryGateway() {
        configureInventoryGateway("M1");
    }

    private void configureInventoryGateway(String materialCode) {
        when(inventoryGateway.recent(any(),anyString())).thenAnswer(call -> List.of(inventorySummary(((com.wallace.whocool.entity.ManyibaoAccount)call.getArgument(0)).username())));
        when(inventoryGateway.detail(any(),anyString(),eq("900"))).thenAnswer(call -> {
            var account=(com.wallace.whocool.entity.ManyibaoAccount)call.getArgument(0);
            return NativeReplies.inventory(inventorySummary(account.username()),List.of(new InventoryModels.Material(0,materialCode,"鸡肉","千克",
                new BigDecimal(account.username().equals("store-a")?"100":"200"),null,null,null)));
        });
    }

    private String disableAfter(CountDownLatch start, long userId) {
        try {
            if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("并发测试未能启动");
            administration.updateStatus(adminId, userId, false);
            return "OK";
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(error);
        } catch (ApiException error) {
            return error.code();
        }
    }

    @Test
    void scrapRequiresOwnershipAndCsrfAndCachesCompleteDetailsIndependentlyPerAccount() throws Exception {
        createAccount("scrap-owner@example.com",userRoleId);
        createAccount("scrap-other@example.com",userRoleId);
        when(scrapGateway.page(any(), anyString(), anyInt(), isNull(), isNull())).thenAnswer(call->{
            var account=(com.wallace.whocool.entity.ManyibaoAccount)call.getArgument(0);
            return new com.wallace.whocool.vo.PageView<>(List.of(scrapBill(account.username())),1,1,10,"{\"code\":200,\"listOpaque\":123456789.123456789}");
        });
        when(scrapGateway.catalog(any(),anyString())).thenReturn(NativeReplies.catalog(List.of(
            new com.wallace.whocool.vo.ScrapModels.Material("110","21003","鸡米花","份")),"{\"code\":200,\"catalogOpaque\":true}"));
        when(scrapGateway.detail(any(),anyString(),any())).thenAnswer(call->{
            var bill=(com.wallace.whocool.vo.ScrapModels.Bill)call.getArgument(2);
            var line=new com.wallace.whocool.vo.ScrapModels.Line("99","110","","","",new BigDecimal(bill.storeId().equals("101")?"0.1":"0.2"),new BigDecimal("2"),null);
            return NativeReplies.scrap(bill,List.of(line),"{\"code\":200,\"detailOpaque\":123456789.123456789}");
        });
        try(Browser owner=new Browser();Browser other=new Browser();Browser guest=new Browser()) {
            owner.login("scrap-owner@example.com");other.login("scrap-other@example.com");
            long first=owner.request("POST","/manyibao-accounts",Map.of("username","scrap-a","password","private-password"),true).body().path("id").asLong();
            long second=owner.request("POST","/manyibao-accounts",Map.of("username","scrap-b","password","private-password"),true).body().path("id").asLong();
            String firstBase="/manyibao-accounts/"+first+"/scrap",secondBase="/manyibao-accounts/"+second+"/scrap";
            var selection=Map.of("billIds",List.of("1001"));
            assertThat(guest.request("POST",firstBase+"/query",null,true).status()).isEqualTo(401);
            assertThat(owner.request("POST",firstBase+"/query",null,false).status()).isEqualTo(403);
            assertThat(other.request("POST",firstBase+"/query",null,true).status()).isEqualTo(404);
            assertThat(other.request("POST",firstBase+"/summary",selection,true).status()).isEqualTo(404);
            assertThat(owner.request("POST",firstBase+"/query?page=0",null,true).status()).isEqualTo(400);
            assertThat(owner.request("POST",firstBase+"/query?page=1501",null,true).status()).isEqualTo(400);
            verifyNoInteractions(scrapGateway);
            assertThat(owner.request("POST",firstBase+"/query",null,true).status()).isEqualTo(200);
            assertThat(owner.request("POST",secondBase+"/query",null,true).status()).isEqualTo(200);
            assertThat(owner.request("POST",firstBase+"/summary",Map.of("billIds",List.of("1001","9999")),true).status()).isEqualTo(404);
            assertThat(owner.request("POST",firstBase+"/summary",Map.of("billIds",List.of("1001","1001")),true).status()).isEqualTo(400);
            assertThat(owner.request("POST",firstBase+"/summary",selection,false).status()).isEqualTo(403);
            verify(scrapGateway,never()).detail(any(),anyString(),any());
            var result=owner.request("POST",firstBase+"/summary",selection,true);
            assertThat(result.status()).isEqualTo(200);
            assertThat(result.body().path("goods").get(0).path("quantity").asString()).isEqualTo("0.1");
            assertThat(result.body().path("goods").get(0).path("amount").asString()).isEqualTo("0.2");
            assertThat(result.body().path("goods").get(0).path("name").asString()).isEqualTo("鸡米花");
            assertThat(result.body().path("fetchedCount").asInt()).isEqualTo(1);
            assertThat(result.raw()).doesNotContain("private-password","Opaque","rawResponseJson","ciphertext");
            assertThat(owner.request("POST",firstBase+"/summary",selection,true).body().path("cachedCount").asInt()).isEqualTo(1);
            assertThat(owner.request("GET", firstBase + "/records", null, false).body().path("total").asLong()).isZero();
            var accepted = owner.request("POST", firstBase + "/summary?save=true", selection, true, true);
            assertThat(accepted.status()).isEqualTo(202);
            String resultPath = "/background-tasks/" + accepted.body().path("taskId").asString() + "/result";
            var recorded = owner.request("GET", resultPath, null, false);
            for (int attempt = 0; recorded.status() == 202 && attempt < 40; attempt++) {
                Thread.sleep(100);
                recorded = owner.request("GET", resultPath, null, false);
            }
            assertThat(recorded.status()).isEqualTo(200);
            assertThat(jdbc.queryForObject("SELECT result IS NULL FROM background_tasks WHERE id=?",
                    Boolean.class, UUID.fromString(accepted.body().path("taskId").asString()))).isTrue();
            var history = owner.request("GET", firstBase + "/records", null, false).body();
            assertThat(history.path("total").asLong()).isEqualTo(1);
            var saved = history.path("items").get(0);
            assertThat(saved.path("billDates").get(0).asString()).isEqualTo(scrapBill("scrap-a").billDate().toString());
            String recordPath = "/records/" + saved.path("id").asLong();
            assertThat(owner.request("GET", firstBase + recordPath, null, false).body()).isEqualTo(recorded.body());
            assertThat(owner.request("GET", secondBase + recordPath, null, false).status()).isEqualTo(404);
            assertThat(other.request("GET", firstBase + recordPath, null, false).status()).isEqualTo(404);
            var rename = Map.of("name", "月末报废", "version", 0);
            assertThat(owner.request("PATCH", firstBase + recordPath + "/name", rename, true).body().path("name").asString())
                    .isEqualTo("月末报废");
            assertThat(owner.request("PATCH", firstBase + recordPath + "/name", rename, true).status()).isEqualTo(409);
            assertThat(owner.request("DELETE", firstBase + recordPath, null, true).status()).isEqualTo(204);
            assertThat(owner.request("GET", firstBase + recordPath, null, false).status()).isEqualTo(404);
            var secondResult=owner.request("POST",secondBase+"/summary",selection,true);
            assertThat(secondResult.status()).isEqualTo(200);
            assertThat(secondResult.body().path("goods").get(0).path("quantity").asString()).isEqualTo("0.2");
            verify(scrapGateway,times(2)).detail(any(),anyString(),any());
            verify(scrapGateway,times(2)).catalog(any(),anyString());
            assertThat(jdbc.queryForList("SELECT raw_detail_json FROM scrap_documents WHERE raw_detail_json IS NOT NULL", String.class))
                    .extracting(raw -> PRECISE_JSON.readTree(raw).path("detailOpaque").asString())
                    .containsExactly("123456789.123456789", "123456789.123456789");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM scrap_catalogs WHERE raw_response_json->>'catalogOpaque'='true'",Integer.class)).isEqualTo(2);
            assertThat(owner.request("PUT","/manyibao-accounts/"+first,Map.of("username","changed-store","password","private-password","remark",""),true).status()).isEqualTo(409);
            assertThat(owner.request("DELETE","/manyibao-accounts/"+first,null,true).status()).isEqualTo(204);
            assertThat(owner.request("POST",firstBase+"/summary",selection,true).status()).isEqualTo(404);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM scrap_documents WHERE account_id=?",Integer.class,first)).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM scrap_catalogs WHERE account_id=?",Integer.class,first)).isZero();
        }
    }
    @Test
    void scrapRejectsMismatchedDetailsWithoutCachingAndRetriesOnlyTheSelectedBill() throws Exception {
        createAccount("scrap-retry@example.com",userRoleId);
        var bill=scrapBill("scrap-a");
        when(scrapGateway.page(any(), anyString(), anyInt(), isNull(), isNull())).thenReturn(new com.wallace.whocool.vo.PageView<>(List.of(bill),1,1,10,"{}"));
        when(scrapGateway.catalog(any(),anyString())).thenReturn(NativeReplies.catalog(List.of(),"{}"));
        var line=new com.wallace.whocool.vo.ScrapModels.Line("99","110","M1","鸡肉","份",new BigDecimal("2"),null,null);
        when(scrapGateway.detail(any(),anyString(),any())).thenReturn(
            NativeReplies.scrap(scrapBill("scrap-b"),List.of(line),"{}"),
            NativeReplies.scrap(bill,List.of(line),"{}"));
        try(Browser owner=new Browser()) {
            owner.login("scrap-retry@example.com");
            long id=owner.request("POST","/manyibao-accounts",Map.of("username","scrap-a","password","private-password"),true).body().path("id").asLong();
            String endpoint="/manyibao-accounts/"+id+"/scrap";
            assertThat(owner.request("POST",endpoint+"/query",null,true).status()).isEqualTo(200);
            var selection=Map.of("billIds",List.of("1001"));
            assertThat(owner.request("POST",endpoint+"/summary",selection,true).status()).isEqualTo(502);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM scrap_documents WHERE raw_detail_json IS NOT NULL",Integer.class)).isZero();
            var result=owner.request("POST",endpoint+"/summary",selection,true);
            assertThat(result.status()).isEqualTo(200);
            assertThat(result.body().path("goods").get(0).path("amount").isNull()).isTrue();
            assertThat(result.body().path("goods").get(0).path("missingAmountLines").asInt()).isEqualTo(1);
            verify(scrapGateway,times(2)).detail(any(),anyString(),eq(bill));
        }
    }
    @Test
    void scrapPendingDetailsAlwaysRefreshAndOnlyBecomeCacheableAfterApproval() throws Exception {
        createAccount("scrap-pending@example.com",userRoleId);
        var original=scrapBill("scrap-a");
        var pending=new com.wallace.whocool.vo.ScrapModels.Bill(original.id(),original.storeId(),original.storeName(),original.billNo(),original.billDate(),"approving","",BigDecimal.ZERO);
        var approved=new java.util.concurrent.atomic.AtomicBoolean(false);
        when(scrapGateway.page(any(), anyString(), anyInt(), isNull(), isNull())).thenReturn(new com.wallace.whocool.vo.PageView<>(List.of(pending),1,1,10,"{}"));
        when(scrapGateway.catalog(any(),anyString())).thenReturn(NativeReplies.catalog(List.of(),"{}"));
        var line=new com.wallace.whocool.vo.ScrapModels.Line("99","110","M1","鸡肉","份",new BigDecimal("2"),new BigDecimal("5"),BigDecimal.ZERO);
        when(scrapGateway.detail(any(),anyString(),any())).thenAnswer(call->NativeReplies.scrap(approved.get()?original:pending,List.of(line),"{\"code\":200}"));
        try(Browser owner=new Browser()) {
            owner.login("scrap-pending@example.com");
            long id=owner.request("POST","/manyibao-accounts",Map.of("username","scrap-a","password","private-password"),true).body().path("id").asLong();
            String endpoint="/manyibao-accounts/"+id+"/scrap";
            assertThat(owner.request("POST",endpoint+"/query",null,true).body().path("items").get(0).path("amount").isNull()).isTrue();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM scrap_documents WHERE account_id=?",Integer.class,id)).isZero();
            var selection=Map.of("billIds",List.of("1001"));
            for(int attempt=0;attempt<2;attempt++) {
                var result=owner.request("POST",endpoint+"/summary?save=true",selection,true);
                assertThat(result.status()).isEqualTo(200);
                assertThat(result.body().path("cachedCount").asInt()).isZero();
                assertThat(owner.request("GET",endpoint+"/records",null,false).body().path("total").asLong()).isZero();
                assertThat(result.body().path("goods").get(0).path("amount").isNull()).isTrue();
                var returnedLine=result.body().path("sources").get(0).path("lines").get(0);
                assertThat(returnedLine.path("price").isNull()).isTrue();assertThat(returnedLine.path("amount").isNull()).isTrue();
                assertThat(jdbc.queryForObject("SELECT count(*) FROM scrap_documents WHERE account_id=?",Integer.class,id)).isZero();
            }
            verify(scrapGateway,times(2)).detail(any(),anyString(),any());
            approved.set(true);
            when(scrapGateway.page(any(), anyString(), anyInt(), isNull(), isNull())).thenReturn(new com.wallace.whocool.vo.PageView<>(List.of(original),1,1,10,"{}"));
            assertThat(owner.request("POST",endpoint+"/query",null,true).status()).isEqualTo(200);
            assertThat(owner.request("POST",endpoint+"/summary",selection,true).body().path("fetchedCount").asInt()).isEqualTo(1);
            var cached=owner.request("POST",endpoint+"/summary",selection,true);
            assertThat(cached.body().path("cachedCount").asInt()).isEqualTo(1);
            assertThat(cached.body().path("goods").get(0).path("amount").asString()).isEqualTo("0");
            verify(scrapGateway,times(3)).detail(any(),anyString(),any());
            // 列表重新返回审核中时，删除整个缓存记录。
            when(scrapGateway.page(any(), anyString(), anyInt(), isNull(), isNull())).thenReturn(new com.wallace.whocool.vo.PageView<>(List.of(pending),1,1,10,"{}"));
            assertThat(owner.request("POST",endpoint+"/query",null,true).status()).isEqualTo(200);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM scrap_documents WHERE account_id=? AND raw_detail_json IS NOT NULL",Integer.class,id)).isZero();
        }
    }

    @Test
    void scrapNonPendingCachesOriginalResponseWithoutAnExtraPriceCondition() throws Exception {
        createAccount("scrap-missing-price@example.com",userRoleId);
        var approved=scrapBill("scrap-a");
        var reviewing=new com.wallace.whocool.vo.ScrapModels.Bill("1002",approved.storeId(),approved.storeName(),"BF1002",approved.billDate(),"reviewing","",null);
        when(scrapGateway.page(any(), anyString(), anyInt(), isNull(), isNull())).thenReturn(new com.wallace.whocool.vo.PageView<>(List.of(approved,reviewing),2,1,10,"{}"));
        when(scrapGateway.detail(any(),anyString(),any())).thenAnswer(call->NativeReplies.scrap(call.getArgument(2),List.of(
            new com.wallace.whocool.vo.ScrapModels.Line("99","110","CACHE-ONLY","物料","份",new BigDecimal("2"),null,new BigDecimal("6"))),
            "{\"unknown\":{\"precision\":123456789.123456789,\"array\":[null,true,\"原件\"]}}"));
        try(Browser owner=new Browser()) {
            owner.login("scrap-missing-price@example.com");
            long account=owner.request("POST","/manyibao-accounts",Map.of("username","scrap-a","password","private-password"),true).body().path("id").asLong();
            String endpoint="/manyibao-accounts/"+account+"/scrap";
            assertThat(owner.request("POST",endpoint+"/query",null,true).status()).isEqualTo(200);
            var selection=Map.of("billIds",List.of("1001","1002"));
            var first=owner.request("POST",endpoint+"/summary",selection,true);
            assertThat(first.status()).isEqualTo(200);
            assertThat(first.body().path("fetchedCount").asInt()).isEqualTo(2);
            String before=jdbc.queryForObject("SELECT raw_detail_json::text FROM scrap_documents WHERE account_id=? AND remote_id='1001'",String.class,account);
            assertThat(PRECISE_JSON.readTree(jdbc.queryForObject("SELECT raw_detail_json FROM scrap_documents WHERE account_id=? AND remote_id='1001'",
                    String.class, account)).path("unknown").path("precision").asString()).isEqualTo("123456789.123456789");
            doThrow(new IllegalStateException("Cache hit must remain local")).when(scrapGateway).detail(any(),anyString(),any());
            var second=owner.request("POST",endpoint+"/summary",selection,true);
            assertThat(second.status()).isEqualTo(200);
            assertThat(second.body().path("cachedCount").asInt()).isEqualTo(2);
            assertThat(second.body().path("sources").get(0).path("lines").get(0).path("price").isNull()).isTrue();
            assertThat(second.body().path("goods").get(0).path("amount").asString()).isEqualTo("12");
            assertThat(jdbc.queryForObject("SELECT raw_detail_json::text FROM scrap_documents WHERE account_id=? AND remote_id='1001'",String.class,account)).isEqualTo(before);
        }
    }

    private com.wallace.whocool.vo.ScrapModels.Bill scrapBill(String username) {
        return new com.wallace.whocool.vo.ScrapModels.Bill("1001",username.equals("scrap-a")?"101":"202",username,"BF1001",LocalDate.of(2026,10,29),"approved","过期",new BigDecimal("1.00"));
    }

    @Test
    void materialPricesLearnFromDemandAndFillLedgerAndPendingScrapWithoutCachingEstimates() throws Exception {
        String code="PRICE-FLOW",deliveryCode="D-PRICE-FLOW";
        jdbc.update("INSERT INTO catalog_materials(code,name,standard_unit) VALUES(?,?,'克')",code,"单价联动物料");
        jdbc.update("INSERT INTO catalog_delivery_options(delivery_code,material_code,delivery_name,delivery_unit,conversion_factor,conversion_unit,specification) VALUES(?,?,?,'箱',1000,'克','1000克/箱')",deliveryCode,code,"单价联动物料");
        createAccount("price-flow@example.com",userRoleId);
        var delivery=demandDelivery("9901","","101");
        when(demandGateway.demandPage(any(),anyString(),anyInt())).thenReturn(new com.wallace.whocool.vo.PageView<>(List.of(delivery),1,1,30,"{}"));
        when(demandGateway.demandDetails(any(),anyString(),any())).thenReturn(List.of(NativeReplies.demand(delivery,List.of(
            new com.wallace.whocool.vo.DemandModels.Line("L1",deliveryCode,"单价联动物料","1000克/箱","箱",new BigDecimal("2"),null,new BigDecimal("12"),new BigDecimal("24"))),"{}")));
        var inventoryInfo=new InventoryModels.Summary("9901","101","门店","ORG",LocalDate.of(2026,9,30),"INV-PRICE","approved");
        when(inventoryGateway.page(any(),anyString(),anyInt())).thenReturn(new com.wallace.whocool.vo.PageView<>(List.of(inventoryInfo),1,1,10));
        when(inventoryGateway.detail(any(),anyString(),anyString())).thenReturn(NativeReplies.inventory(inventoryInfo,List.of(
            new InventoryModels.Material(0,code,"单价联动物料","千克",new BigDecimal("10"),null,null,null))));
        var pending=new com.wallace.whocool.vo.ScrapModels.Bill("9901","101","门店","BF-PRICE",LocalDate.of(2026,10,29),"approving","",BigDecimal.ZERO);
        when(scrapGateway.page(any(), anyString(), anyInt(), isNull(), isNull())).thenReturn(new com.wallace.whocool.vo.PageView<>(List.of(pending),1,1,10,"{}"));
        when(scrapGateway.catalog(any(),anyString())).thenReturn(NativeReplies.catalog(List.of(),"{}"));
        when(scrapGateway.detail(any(),anyString(),any())).thenReturn(NativeReplies.scrap(pending,List.of(
            new com.wallace.whocool.vo.ScrapModels.Line("L1","110",code,"单价联动物料","千克",new BigDecimal("2"),BigDecimal.ZERO,BigDecimal.ZERO)),"{}"));
        try(Browser owner=new Browser();Browser admin=new Browser()) {
            owner.login("price-flow@example.com");admin.login("admin");
            long account=owner.request("POST","/manyibao-accounts",Map.of("username","price-store","password","private-password"),true).body().path("id").asLong();
            String base="/manyibao-accounts/"+account;
            assertThat(owner.request("POST",base+"/demand/query",null,true).status()).isEqualTo(200);
            assertThat(owner.request("POST",base+"/demand/summary",Map.of("deliveryIds",List.of("9901")),true).status()).isEqualTo(200);
            assertThat(jdbc.queryForObject("SELECT unit_price FROM catalog_materials WHERE code=?",BigDecimal.class,code)).isEqualByComparingTo("0.012");
            var catalog=admin.request("GET","/admin/catalog/catalog_materials?query="+code,null,false);
            // 资料列表的 MySQL 投影去掉定点列补零，PostgreSQL 沿用八位小数文本。
            assertThat(catalog.body().path("items").get(0).path("unit_price").asString())
                    .isEqualTo(mysql() ? "0.012" : "0.01200000");
            assertThat(admin.request("POST","/admin/catalog/catalog_materials",Map.of("values",Map.of("code","MANUAL-PRICE","name","手工价格","standard_unit","克","unit_price","9")),true).status()).isEqualTo(400);
            var listed=owner.request("POST",base+"/inventory/query",null,true);
            long document=listed.body().path("items").get(0).path("id").asLong();
            var detailTask = owner.request("POST", base + "/inventory/" + document + "/fetch", null, true, true);
            assertThat(detailTask.status()).isEqualTo(202);
            String taskId = detailTask.body().path("taskId").asString();
            String resultPath = "/background-tasks/" + taskId + "/result";
            var inventoryResult = owner.request("GET", resultPath, null, false);
            for (int attempt = 0; inventoryResult.status() == 202 && attempt < 40; attempt++) {
                Thread.sleep(100);
                inventoryResult = owner.request("GET", resultPath, null, false);
            }
            assertThat(inventoryResult.status()).isEqualTo(200);
            assertThat(inventoryResult.body().path("info").path("billNo").asString()).isEqualTo(inventoryInfo.billNo());
            assertThat(jdbc.queryForObject("SELECT result IS NULL FROM background_tasks WHERE id=?",
                    Boolean.class, UUID.fromString(taskId))).isTrue();
            var ledger=owner.request("POST",base+"/inventory/"+document+"/ledgers?taskId="+taskId,null,true);
            assertThat(ledger.status()).isEqualTo(201);
            assertThat(ledger.headers().firstValue("X-Background-Task")).contains(taskId);
            var messages = owner.request("GET", "/background-tasks", null, false).body();
            assertThat(messages.get(0).path("ledgerId").asString()).isEqualTo(ledger.body().path("id").asString());
            assertThat(messages.get(0).path("ledgerName").asString()).isEqualTo(ledger.body().path("name").asString());
            assertThat(messages.get(0).path("storeName").asString()).isEqualTo(inventoryInfo.storeName());
            assertThat(messages.size()).isEqualTo(1);
            assertThat(messages.get(0).path("id").asString()).isEqualTo(taskId);
            var cachedLedger = owner.request("POST", base + "/inventory/" + document + "/ledgers", null, true);
            assertThat(cachedLedger.status()).isEqualTo(201);
            String cachedLedgerId = cachedLedger.body().path("id").asString();
            assertThat(cachedLedger.headers().firstValue("X-Background-Task")).contains(cachedLedgerId);
            messages = owner.request("GET", "/background-tasks", null, false).body();
            assertThat(messages.size()).isEqualTo(2);
            assertThat(messages.get(0).path("id").asString()).isEqualTo(cachedLedgerId);
            assertThat(messages.get(0).path("ledgerId").asString()).isEqualTo(cachedLedgerId);
            assertThat(messages.get(0).path("kind").asString()).isEqualTo("INVENTORY_LEDGER");
            assertThat(messages.get(0).path("ledgerName").asString()).isEqualTo(cachedLedger.body().path("name").asString());
            assertThat(messages.get(0).path("storeName").asString()).isEqualTo(inventoryInfo.storeName());
            assertThat(messages.get(0).path("unread").asBoolean()).isTrue();
            assertThat(owner.request("POST", "/background-tasks/" + cachedLedgerId + "/read", null, true).status()).isEqualTo(204);
            messages = owner.request("GET", "/background-tasks", null, false).body();
            assertThat(messages.get(0).path("id").asString()).isEqualTo(taskId);
            assertThat(messages.get(1).path("id").asString()).isEqualTo(cachedLedgerId);
            assertThat(messages.get(1).path("unread").asBoolean()).isFalse();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM background_tasks WHERE account_id=?", Long.class, account))
                    .isEqualTo(1L);
            assertThat(ledger.body().path("rows").get(0).path("referencePrice").asString()).isEqualTo("12.00000000");
            String path=base+"/inventory/ledgers/"+ledger.body().path("id").asString();
            var saved=owner.request("PUT",path,Map.of("version",ledger.body().path("version").asLong(),"inputs",Map.of("0",Map.of("C","0","E","0","G","8"))),true);
            assertThat(saved.status()).isEqualTo(200);
            assertThat(new BigDecimal(saved.body().path("rows").get(0).path("calculated").path("P").asString())).isEqualByComparingTo("-24");
            assertThat(saved.body().path("rows").get(0).path("inputs").has("O")).isFalse();
            var manual=owner.request("PUT",path,Map.of("version",saved.body().path("version").asLong(),"inputs",Map.of("0",Map.of("C","0","E","0","G","8","O","7"))),true);
            assertThat(new BigDecimal(manual.body().path("rows").get(0).path("calculated").path("P").asString())).isEqualByComparingTo("-14");
            assertThat(owner.request("POST",base+"/scrap/query",null,true).status()).isEqualTo(200);
            for(int attempt=0;attempt<2;attempt++) {
                var scrap=owner.request("POST",base+"/scrap/summary",Map.of("billIds",List.of("9901")),true);
                assertThat(scrap.status()).isEqualTo(200);
                assertThat(new BigDecimal(scrap.body().path("goods").get(0).path("amount").asString())).isEqualByComparingTo("24");
                assertThat(scrap.body().path("sources").get(0).path("lines").get(0).has("estimated")).isFalse();
            }
            assertThat(jdbc.queryForObject("SELECT count(*) FROM scrap_documents WHERE account_id=? AND raw_detail_json IS NOT NULL",Integer.class,account)).isZero();
            assertThat(jdbc.queryForObject("SELECT unit_price_date::text FROM catalog_materials WHERE code=?",String.class,code)).isEqualTo(delivery.deliverDate().toString());
            verify(scrapGateway,times(2)).detail(any(),anyString(),any());
        } finally {
            jdbc.update("DELETE FROM catalog_delivery_options WHERE delivery_code=?",deliveryCode);
            jdbc.update("DELETE FROM catalog_materials WHERE code=?",code);
        }
    }
    @Test
    void materialPricesUseLatestBusinessDateIgnoreMissingSourcePricesAndResetOnUnitChanges() {
        String code="PRICE-POLICY";
        jdbc.update("INSERT INTO catalog_materials(code,name,standard_unit) VALUES(?,?,'克')",code,"价格策略物料");
        var observed=java.time.OffsetDateTime.parse("2026-10-29T12:00:00+08:00");
        try {
            for(int index=0;index<2;index++) {
                var bill=new com.wallace.whocool.vo.ScrapModels.Bill("1","101","门店","BF1",LocalDate.of(2026,10,29-index),"approved","",null);
                var line=new com.wallace.whocool.vo.ScrapModels.Line("1","110",code,"物料","千克",BigDecimal.ONE,new BigDecimal(index==0?"15":"99"),null);
                materialPrices.observeScrap(List.of(new com.wallace.whocool.vo.ScrapModels.Source(bill,List.of(line),observed.plusHours(index),false)));
            }
            assertThat(jdbc.queryForObject("SELECT unit_price FROM catalog_materials WHERE code=?",BigDecimal.class,code)).isEqualByComparingTo("0.015");
            var newer=new com.wallace.whocool.vo.ScrapModels.Bill("2","101","门店","BF2",LocalDate.of(2026,10,30),"approved","",null);
            var missing=new com.wallace.whocool.vo.ScrapModels.Line("1","110",code,"物料","千克",BigDecimal.ONE,null,null);
            var missingSource=new com.wallace.whocool.vo.ScrapModels.Source(newer,List.of(missing),observed.plusDays(1),false);
            materialPrices.observeScrap(List.of(missingSource));
            assertThat(materialPrices.fillScrap(List.of(missingSource)).getFirst().lines().getFirst().price()).isNull();
            var wrongUnit=new com.wallace.whocool.vo.ScrapModels.Line("1","110",code,"物料","箱",BigDecimal.ONE,new BigDecimal("999"),null);
            materialPrices.observeScrap(List.of(new com.wallace.whocool.vo.ScrapModels.Source(newer,List.of(wrongUnit),observed.plusDays(1),false)));
            assertThat(jdbc.queryForObject("SELECT unit_price FROM catalog_materials WHERE code=?",BigDecimal.class,code)).isEqualByComparingTo("0.015");
            var sameDate = new com.wallace.whocool.vo.ScrapModels.Bill("3","101","门店","BF3",LocalDate.of(2026,10,29),"approved","",null);
            var revisedPrice = new com.wallace.whocool.vo.ScrapModels.Line("1","110",code,"物料","千克",BigDecimal.ONE,new BigDecimal("25"),null);
            materialPrices.observeScrap(List.of(new com.wallace.whocool.vo.ScrapModels.Source(sameDate,List.of(revisedPrice),observed,false)));
            assertThat(jdbc.queryForObject("SELECT unit_price FROM catalog_materials WHERE code=?",BigDecimal.class,code)).isEqualByComparingTo("0.015");
            materialPrices.observeScrap(List.of(new com.wallace.whocool.vo.ScrapModels.Source(sameDate,List.of(revisedPrice),observed.plusSeconds(1),false)));
            assertThat(jdbc.queryForObject("SELECT unit_price FROM catalog_materials WHERE code=?",BigDecimal.class,code)).isEqualByComparingTo("0.025");
            changeUnit(code, "千克");
            var belowHalf = new com.wallace.whocool.vo.ScrapModels.Line(
                    "1", "110", code, "物料", "克", BigDecimal.ONE, null, new BigDecimal("0.00000000000499999"));
            var amounts = new com.wallace.whocool.vo.ScrapModels.Source(
                    newer, List.of(belowHalf), observed.plusDays(1), false);
            materialPrices.observeScrap(List.of(amounts));
            assertThat(jdbc.queryForObject("SELECT unit_price FROM catalog_materials WHERE code=?",
                    BigDecimal.class, code)).isNull();
            var exactHalf = new com.wallace.whocool.vo.ScrapModels.Line(
                    "1", "110", code, "物料", "克", BigDecimal.ONE, null, new BigDecimal("0.000000000005"));
            materialPrices.observeScrap(List.of(new com.wallace.whocool.vo.ScrapModels.Source(
                    newer, List.of(exactHalf), observed.plusDays(1), false)));
            assertThat(jdbc.queryForObject("SELECT unit_price FROM catalog_materials WHERE code=?",
                    BigDecimal.class, code)).isEqualByComparingTo("0.00000001");
            changeUnit(code, "片");
            assertThat(jdbc.queryForObject("SELECT unit_price FROM catalog_materials WHERE code=?",BigDecimal.class,code)).isNull();
            assertThat(materialPrices.prices()).doesNotContainKey(code);
        } finally {jdbc.update("DELETE FROM catalog_materials WHERE code=?",code);}
    }


    private record LedgerFixture(String id,String materialId,String createdAt,String sentQuantity,String thirdBatch,
            String materialQuantity,String batch) { }

    private com.wallace.whocool.vo.DemandModels.Detail ledgerDetail(
            com.wallace.whocool.vo.DemandModels.Delivery delivery,List<LedgerFixture> rows) {
        var lines=rows.stream().map(row->new com.wallace.whocool.vo.DemandModels.Line(
            row.id(),"LD-"+row.materialId(),"原始物料","25片/包；6包/箱；1.875kg/包","箱",new BigDecimal("88"),
            null,null,null,row.materialId(),"原始供应商")).toList();
        var detail=NativeReplies.demand(delivery,lines);
        var raw=JSON.readTree(detail.rawResponseJson());
        for(int index=0;index<rows.size();index++) {
            var fixture=rows.get(index);
            var item=(tools.jackson.databind.node.ObjectNode)raw.path("data").path("list").get(index);
            item.put("tenancyId","ledger-fixture");
            item.put("createTime",fixture.createdAt());
            item.put("deliveNum",fixture.sentQuantity());
            if (fixture.sentQuantity() == null) {
                item.putNull("materialDeliveryQty");
                item.put("materialQty",fixture.materialQuantity());
            }
            if ("000302".equals(fixture.thirdBatch()) || "000304".equals(fixture.batch())) item.put("sendUnitName","包");
            item.put("thirdBatchNo",fixture.thirdBatch());
            item.put("batchNo",fixture.batch());
        }
        return new com.wallace.whocool.vo.DemandModels.Detail(delivery,lines,JSON.writeValueAsString(raw));
    }

    @Test
    void demandLedgerUsesOriginalFieldsDeduplicatesAndJoinsOnlySelectedSupplierMaterials() throws Exception {
        createAccount("ledger-owner@example.com",userRoleId);
        createAccount("ledger-other@example.com",userRoleId);
        String frozen="LEDGER-FROZEN",chilled="LEDGER-CHILLED",dry="LEDGER-DRY",unknown="LEDGER-UNKNOWN";
        jdbc.update("""
            INSERT INTO catalog_supplier_materials(manyibao_material_id,material_name,supplier_name,contact_phone,storage_condition)
            VALUES (?, '台账腿肉', '台账供应商', '0539-0000000', '冷冻'),
                   (?, '台账冷藏', NULL, NULL, '冷藏'),
                   (?, '台账干货', NULL, NULL, '常温')
            """,frozen,chilled,dry);
        var first=demandDelivery("9801","","101");
        var second=demandDelivery("9802","","101");
        var older=ledgerDetail(first,List.of(
            new LedgerFixture("991",frozen,"2026-08-01 09:10:11","1","000301",null,null),
            new LedgerFixture("992",dry,"2026-08-02 09:10:11",null,null,"0.3333",null),
            new LedgerFixture("993",unknown,"2026-08-03 09:10:11","7","",null,null),
            new LedgerFixture("995",dry,"2026-08-05 09:10:11",null," ","0","000304"),
            new LedgerFixture("996",dry,"2026-08-06 09:10:11",null,null,null,null)));
        var newer=ledgerDetail(second,List.of(
            new LedgerFixture("991",frozen,"2026-08-04 09:10:11","2.25","000302",null,"999999"),
            new LedgerFixture("994",chilled,"2026-08-01 08:10:11","4","000303",null,null)));
        when(demandGateway.demandPage(any(),anyString(),anyInt())).thenReturn(
            new com.wallace.whocool.vo.PageView<>(List.of(first,second),2,1,30));
        when(demandGateway.demandDetails(any(),anyString(),eq(first))).thenReturn(List.of(older));
        when(demandGateway.demandDetails(any(),anyString(),eq(second))).thenReturn(List.of(newer));
        try(Browser owner=new Browser();Browser other=new Browser()) {
            owner.login("ledger-owner@example.com");
            other.login("ledger-other@example.com");
            var created=owner.request("POST","/manyibao-accounts",Map.of("username","ledger-store","password","private-password",
                "remark","台账测试","provinceCode","13","cityCode","130900"),true);
            assertThat(created.status()).isEqualTo(201);
            String base="/manyibao-accounts/"+created.body().path("id").asLong()+"/demand";
            assertThat(owner.request("POST",base+"/query",null,true).status()).isEqualTo(200);
            var all=Map.of("deliveryIds",List.of(first.id(),second.id()));
            assertThat(owner.request("POST",base+"/summary",all,true).status()).isEqualTo(200);
            var result=owner.request("POST",base+"/ledger",all,true);
            assertThat(result.status()).isEqualTo(200);
            var cold=result.body().path("frozen");
            assertThat(cold.size()).isEqualTo(2);
            assertThat(cold.get(0).path("storageCondition").asString()).isEqualTo("冷藏");
            assertThat(cold.get(1).path("productName").asString()).isEqualTo("台账腿肉");
            assertThat(cold.get(1).path("purchaseDate").asString()).isEqualTo("2026-08-04");
            assertThat(cold.get(1).path("quantity").asString()).isEqualTo("2.25");
            assertThat(cold.get(0).path("quantityUnit").asString()).isEqualTo("箱");
            assertThat(cold.get(0).path("specification").asString()).isEqualTo("6包/箱");
            assertThat(cold.get(1).path("quantityUnit").asString()).isEqualTo("包");
            assertThat(cold.get(1).path("specification").asString()).isEqualTo("25片/包；1.875kg/包");
            assertThat(cold.get(1).path("batchNumber").asString()).isEqualTo("000302");
            assertThat(cold.get(1).path("phone").asString()).isEqualTo("0539-0000000");
            var dryRows=result.body().path("dry");
            assertThat(dryRows.size()).isEqualTo(3);
            assertThat(dryRows.get(0).path("quantity").asString()).isEqualTo("0.3333");
            assertThat(dryRows.get(0).path("batchNumber").asString()).isEmpty();
            assertThat(dryRows.get(1).path("quantity").asString()).isEqualTo("0");
            assertThat(dryRows.get(1).path("quantityUnit").asString()).isEqualTo("箱");
            assertThat(dryRows.get(1).path("specification").asString()).isEqualTo("6包/箱");
            assertThat(dryRows.get(1).path("batchNumber").asString()).isEqualTo("000304");
            assertThat(dryRows.get(2).path("quantity").isNull()).isTrue();
            assertThat(result.body().path("unclassified").get(0).path("materialId").asString()).isEqualTo(unknown);

            var selected=owner.request("POST",base+"/ledger",Map.of("deliveryIds",List.of(first.id())),true);
            assertThat(selected.status()).isEqualTo(200);
            assertThat(selected.body().path("frozen").size()).isEqualTo(1);
            assertThat(selected.body().path("frozen").get(0).path("batchNumber").asString()).isEqualTo("000301");
            assertThat(other.request("POST",base+"/ledger",all,true).status()).isEqualTo(404);
            verify(demandGateway,times(2)).demandDetails(any(),anyString(),any());
        } finally {
            jdbc.update("DELETE FROM catalog_supplier_materials WHERE manyibao_material_id IN (?,?,?)",frozen,chilled,dry);
            jdbc.update("DELETE FROM catalog_pending_items WHERE data->>'manyibao_material_id'=?",unknown);
        }
    }

    @Test
    void driverOrderUsesBatchAndStockWithoutCountingTheSameLegacyChildTwice() throws Exception {
        createAccount("driver-ledger-owner@example.com",userRoleId);
        String code="DRIVER-TEST", stockCode="DRIVER-STOCK", alias="DRIVER-OLD-ID";
        jdbc.update("INSERT INTO catalog_materials(code,name,standard_unit) VALUES(?,?,?)",stockCode,"盘点物料","个");
        jdbc.update("""
            INSERT INTO catalog_delivery_options(delivery_code,material_code,delivery_name,delivery_unit,conversion_factor,conversion_unit)
            VALUES (?,?,'配送表名称','包',6,'个')
            """,code,stockCode);
        jdbc.update("""
            INSERT INTO catalog_delivery_suppliers(delivery_code,material_name,supplier_name,contact_phone,storage_condition)
            VALUES (?,'迁移时名称','配送供应商','0539-0000000','常温')
            """,code);
        jdbc.update("INSERT INTO catalog_delivery_supplier_aliases(manyibao_material_id,delivery_code) VALUES (?,?)",alias,code);
        var old=demandDelivery("9810","","101");
        var driver=new com.wallace.whocool.vo.DemandModels.Delivery("driver:9811",old.storeId(),old.storeName(),
            "YS-DRIVER","YS-DRIVER",old.deliverDate(),"","","delivery_driver_order");
        String raw=JSON.writeValueAsString(Map.of("code",200,"data",Map.of(
            "info",Map.of("id",9811,"storeId",driver.storeId(),"storeName",driver.storeName(),"billNo",driver.billNo(),
                "billType",driver.billType(),"deliveryDate",driver.deliverDate().toString()),
            "list",List.of(Map.of("id",1,"billId",9811,"billNo",driver.billNo(),"xcCode",old.billNo(),
                "materialCode",code,"materialName","远端名称","materialSpec","6个/包","unitName","包","deliveNum","2",
                "vbatchCode","000315")))));
        var parsed=new com.wallace.whocool.service.ManyibaoResponseParser(JSON).driverDetail(raw,driver);
        var month=java.time.YearMonth.from(old.deliverDate());
        when(demandGateway.driverPage(any(),anyString(),eq(1),eq(month.atDay(1)),eq(month.atEndOfMonth()))).thenReturn(
            new com.wallace.whocool.vo.PageView<>(List.of(driver),1,1,30));
        var endDate=month.plusMonths(1).atDay(2);
        when(demandGateway.driverPage(any(),anyString(),eq(1),eq(driver.deliverDate()),eq(endDate))).thenReturn(
            new com.wallace.whocool.vo.PageView<>(List.of(driver),1,1,30));
        when(demandGateway.demandPage(any(),anyString(),eq(1))).thenReturn(
            new com.wallace.whocool.vo.PageView<>(List.of(old),1,1,30));
        when(demandGateway.demandDetails(any(),anyString(),eq(driver))).thenReturn(List.of(parsed));
        when(demandGateway.demandDetails(any(),anyString(),eq(old))).thenReturn(List.of(ledgerDetail(old,List.of(
            new LedgerFixture("9812",alias,old.deliverDate()+" 09:10:11","3","000314",null,null)))));
        try(Browser owner=new Browser()) {
            owner.login("driver-ledger-owner@example.com");
            var account=owner.request("POST","/manyibao-accounts",Map.of("username","driver-store","password","private-password",
                "remark","","provinceCode","13","cityCode","130900"),true);
            assertThat(account.status()).isEqualTo(201);
            String base="/manyibao-accounts/"+account.body().path("id").asLong()+"/demand";
            var listed=owner.request("POST",base+"/query?source=driver&month="+month,null,true);
            assertThat(listed.status()).isEqualTo(200);
            assertThat(listed.body().path("items").get(0).path("id").asString()).isEqualTo(driver.id());
            String range="&startDate="+driver.deliverDate()+"&endDate="+endDate;
            var ranged=owner.request("POST",base+"/query?source=driver"+range,null,true);
            assertThat(ranged.status()).isEqualTo(200);
            assertThat(ranged.body().path("items").get(0).path("id").asString()).isEqualTo(driver.id());
            assertThat(owner.request("POST",base+"/query?source=driver&startDate=2026-02-30&endDate="+endDate,null,true).status()).isEqualTo(400);
            assertThat(owner.request("POST",base+"/query?source=driver&startDate="+endDate+"&endDate="+driver.deliverDate(),null,true).status()).isEqualTo(400);
            assertThat(owner.request("POST",base+"/query?source=driver&month="+month+range,null,true).status()).isEqualTo(400);
            assertThat(owner.request("POST",base+"/query",null,true).status()).isEqualTo(200);
            var oldLedger=owner.request("POST",base+"/ledger",Map.of("deliveryIds",List.of(old.id())),true);
            assertThat(oldLedger.body().path("dry").get(0).path("productName").asString()).isEqualTo("配送表名称");

            var both=Map.of("deliveryIds",List.of(driver.id(),old.id()));
            var summary=owner.request("POST",base+"/summary",both,true);
            assertThat(summary.status()).isEqualTo(200);
            assertThat(summary.body().path("lineCount").asInt()).isEqualTo(1);
            assertThat(summary.body().path("stock").get(0).path("quantity").asString()).isEqualTo("12");
            var ledger=owner.request("POST",base+"/ledger",both,true);
            assertThat(ledger.status()).isEqualTo(200);
            var row=ledger.body().path("dry").get(0);
            assertThat(row.path("batchNumber").asString()).isEqualTo("000315");
            assertThat(row.path("productName").asString()).isEqualTo("配送表名称");
            assertThat(row.path("quantityUnit").asString()).isEqualTo("包");
            verify(demandGateway,times(1)).demandDetails(any(),anyString(),eq(driver));
        } finally {
            jdbc.update("DELETE FROM catalog_delivery_supplier_aliases WHERE delivery_code=?",code);
            jdbc.update("DELETE FROM catalog_delivery_suppliers WHERE delivery_code=?",code);
            jdbc.update("DELETE FROM catalog_delivery_options WHERE delivery_code=?",code);
            jdbc.update("DELETE FROM catalog_materials WHERE code=?",stockCode);
        }
    }

    @Test
    void driverSummaryStagesOneSupplierDraftPerCodeAndCompletionOnlyFillsMissingFields() throws Exception {
        String login="driver-supplier-owner@example.com";
        createAccount(login,userRoleId);
        String fresh="DRIVER-SUPPLIER-NEW", partial="DRIVER-SUPPLIER-PART", complete="DRIVER-SUPPLIER-FULL";
        jdbc.update("""
            INSERT INTO catalog_delivery_suppliers(delivery_code,material_name,supplier_name,contact_phone,storage_condition)
            VALUES (?,'正式名称','  正式供应商  ','\t',NULL),(?,'完整名称','完整供应商','010-12345678','常温')
            """,partial,complete);

        var driver=new com.wallace.whocool.vo.DemandModels.Delivery("driver:9821","101","门店","YS-SUPPLIER",
                "YS-SUPPLIER",LocalDate.of(2026,10,29),"","","delivery_driver_order");
        var lines=new java.util.ArrayList<Map<String,Object>>();
        for (String code : List.of(fresh,partial,complete,partial)) {
            lines.add(Map.of("id",lines.size()+1,"billId",9821,"billNo",driver.billNo(),"xcCode","XC9821",
                    "materialCode",code,"materialName","远端名称","unitName",lines.size()==3?"袋":"包","deliveNum","2"));
        }
        String raw=JSON.writeValueAsString(Map.of("code",200,"data",Map.of(
                "info",Map.of("id",9821,"storeId",driver.storeId(),"storeName",driver.storeName(),"billNo",driver.billNo(),
                        "billType",driver.billType(),"deliveryDate",driver.deliverDate().toString()),"list",lines)));
        var detail=new com.wallace.whocool.service.ManyibaoResponseParser(JSON).driverDetail(raw,driver);
        when(demandGateway.driverPage(any(),anyString(),eq(1),isNull(),isNull())).thenReturn(
                new com.wallace.whocool.vo.PageView<>(List.of(driver),1,1,30));
        when(demandGateway.demandDetails(any(),anyString(),eq(driver))).thenReturn(List.of(detail));

        String drafts="SELECT count(*) FROM catalog_pending_items WHERE target_table='catalog_delivery_suppliers' AND record_key->>'delivery_code' LIKE 'DRIVER-SUPPLIER-%'";
        try (Browser owner=new Browser(); Browser admin=new Browser()) {
            owner.login(login);
            admin.login("admin");
            var account=owner.request("POST","/manyibao-accounts",Map.of("username","driver-supplier-store",
                    "password","private-password","remark","","provinceCode","13","cityCode","130900"),true);
            assertThat(account.status()).isEqualTo(201);
            String base="/manyibao-accounts/"+account.body().path("id").asLong()+"/demand";
            assertThat(owner.request("POST",base+"/query?source=driver",null,true).status()).isEqualTo(200);
            assertThat(jdbc.queryForObject(drafts,Integer.class)).isZero();
            var selection=Map.of("deliveryIds",List.of(driver.id()));
            assertThat(owner.request("POST",base+"/summary",selection,true).status()).isEqualTo(200);
            assertThat(jdbc.queryForObject(drafts,Integer.class)).isEqualTo(2);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_delivery_suppliers WHERE delivery_code=?",Integer.class,fresh)).isZero();

            String pendingPath="/admin/catalog/pending?query=DRIVER-SUPPLIER-";
            assertThat(admin.request("GET",pendingPath+"&targetTable=catalog_pending_items",null,false).status()).isEqualTo(400);
            var supplierDrafts=new java.util.HashMap<String,JsonNode>();
            for (int page=1;page<=2;page++) {
                var result=admin.request("GET",pendingPath+"&targetTable=catalog_delivery_suppliers&size=1&page="+page,null,false);
                assertThat(result.status()).isEqualTo(200);
                assertThat(result.body().path("total").asInt()).isEqualTo(2);
                assertThat(result.body().path("items").size()).isEqualTo(1);
                var item=result.body().path("items").get(0);
                assertThat(item.path("target_table").asString()).isEqualTo("catalog_delivery_suppliers");
                supplierDrafts.put(item.path("record_code").asString(),item);
            }
            assertThat(supplierDrafts).containsOnlyKeys(fresh,partial);
            var newDraft=supplierDrafts.get(fresh);
            assertThat(newDraft.path("action").asString()).isEqualTo("create");
            assertThat(newDraft.path("missing_labels").asString()).isEqualTo("供应商、联系电话、保存条件");
            assertThat(newDraft.path("source_label").asString()).startsWith("要货：");
            var partialDraft=supplierDrafts.get(partial);
            assertThat(partialDraft.path("action").asString()).isEqualTo("update");
            assertThat(partialDraft.path("missing_labels").asString()).isEqualTo("联系电话、保存条件");
            assertThat(JSON.readTree(partialDraft.path("data_json").asString()).path("supplier_name").asString()).isEqualTo("  正式供应商  ");

            jdbc.update("UPDATE catalog_delivery_suppliers SET contact_phone='010-99999999' WHERE delivery_code=?",partial);
            assertThat(owner.request("POST",base+"/summary",selection,true).status()).isEqualTo(200);
            assertThat(jdbc.queryForObject(drafts,Integer.class)).isEqualTo(2);
            String partialPath="/admin/catalog/pending/"+partialDraft.path("id").asLong()+"/complete";
            var values=Map.of("delivery_code",partial,"material_name","不应覆盖","supplier_name","不应覆盖",
                    "contact_phone","不应覆盖","storage_condition","冷藏");
            assertThat(admin.request("POST",partialPath,Map.of("version",partialDraft.path("version").asString(),"values",values),true).status()).isEqualTo(204);
            var row=jdbc.queryForMap("SELECT material_name,supplier_name,contact_phone,storage_condition FROM catalog_delivery_suppliers WHERE delivery_code=?",partial);
            assertThat(row).containsEntry("material_name","正式名称").containsEntry("supplier_name","  正式供应商  ")
                    .containsEntry("contact_phone","010-99999999").containsEntry("storage_condition","冷藏");

            String newPath="/admin/catalog/pending/"+newDraft.path("id").asLong()+"/complete";
            String version=newDraft.path("version").asString();
            var newValues=new java.util.HashMap<>(Map.of("delivery_code",fresh,"material_name","新配送物料","supplier_name","新供应商",
                    "contact_phone","010-12345678","storage_condition",""));
            assertThat(admin.request("POST",newPath,Map.of("version",version,"values",newValues),true).status()).isEqualTo(400);
            newValues.put("storage_condition","冷冻");
            assertThat(admin.request("POST",newPath,Map.of("version",version,"values",newValues),true).status()).isEqualTo(204);
            assertThat(owner.request("POST",base+"/summary",selection,true).status()).isEqualTo(200);
            assertThat(jdbc.queryForObject(drafts,Integer.class)).isZero();
        } finally {
            jdbc.update("DELETE FROM catalog_pending_items WHERE data->>'delivery_code' IN (?,?,?)",fresh,partial,complete);
            jdbc.update("DELETE FROM catalog_delivery_suppliers WHERE delivery_code IN (?,?,?)",fresh,partial,complete);
        }
    }

    private void changeUnit(String code, String unit) {
        if (!mysql()) {
            jdbc.update("UPDATE catalog_materials SET standard_unit=? WHERE code=?", unit, code);
            return;
        }
        var table = com.wallace.whocool.service.CatalogTables.require("catalog_materials");
        var version = jdbc.queryForObject("SELECT row_version FROM catalog_materials WHERE code=?", String.class, code);
        assertThat(context.getBean(com.wallace.whocool.mapper.CatalogAdministrationMapper.class)
                .update(table, Map.of("standard_unit", unit), Map.of("code", code), version)).isOne();
    }

    private long createAccount(String username, long roleId) {
        return createAccount(username, roleId, null);
    }

    private long createAccount(String username, long roleId, Long createdByUserId) {
        var user = users.create(username, passwords.encode(PASSWORD), createdByUserId);
        access.assignRole(user.id(), roleId);
        return user.id();
    }

    @Test
    void marinadeUsesHistoricalDailyCacheAndAlwaysRefetchesTodayAndFuture() throws Exception {
        grantUserPermission("ai:use");
        createAccount("marinade-owner@example.com", userRoleId);
        createAccount("marinade-other@example.com", userRoleId);
        String product = "MARINADE-" + UUID.randomUUID();
        String newProduct = "000" + UUID.randomUUID();
        jdbc.update("INSERT INTO catalog_products(code,name) VALUES(?,?)", product, "测试鸡腿堡");
        jdbc.update("INSERT INTO catalog_recipe_lines(product_code,material_code,quantity) VALUES(?,'11003',1)", product);
        jdbc.update("INSERT INTO catalog_recipe_lines(product_code,material_code,quantity) VALUES(?,'21003',1)", product);
        LocalDate today = LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"));
        LocalDate first = today.minusDays(2), empty = today.minusDays(1), tomorrow = today.plusDays(1);
        var scope = new com.wallace.whocool.service.ManyibaoClient.SalesCacheScope(
            new com.wallace.whocool.service.ManyibaoClient.CacheIdentity("987", "101"), Map.of("ifWholeStore", "true"));
        org.mockito.stubbing.Answer<SalesModels.Report> dailyReport = call -> {
            LocalDate start = call.getArgument(2), end = call.getArgument(3);
            assertThat(start).isEqualTo(end);
            var rows = new java.util.ArrayList<SalesModels.Row>();
            if (!start.equals(empty)) rows.add(new SalesModels.Row(product, "香辣鸡腿堡", BigDecimal.valueOf(25)));
            if (start.equals(first)) {
                rows.add(new SalesModels.Row(newProduct, "腌制新商品", BigDecimal.ONE));
                rows.add(new SalesModels.Row(newProduct, "同编码的其他名称", BigDecimal.ONE));
            }
            return new SalesModels.Report(start, end, java.time.OffsetDateTime.now(), rows);
        };
        when(salesClient.sales(any(), anyString(), any(), any())).thenAnswer(dailyReport);
        when(salesClient.salesCacheScope(any(), eq("private-password"))).thenReturn(scope);
        when(salesClient.salesCacheScope(any(), eq("wrong-password")))
            .thenThrow(new com.wallace.whocool.common.ApiException(
                org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY, "MANYIBAO_AUTH_REJECTED", "无效的满意堡凭据"));
        when(salesClient.salesWithScope(any(), anyString(), any(), any())).thenAnswer(call ->
            new com.wallace.whocool.service.ManyibaoClient.ScopedSales(dailyReport.answer(call), scope));
        try (Browser owner = new Browser(); Browser other = new Browser()) {
            owner.login("marinade-owner@example.com");
            other.login("marinade-other@example.com");
            var created = owner.request("POST", "/manyibao-accounts", Map.of("username", "marinade-store",
                "password", "private-password", "remark", ""), true);
            assertThat(created.status()).isEqualTo(201);
            long account = created.body().path("id").asLong();
            String endpoint = "/manyibao-accounts/" + account + "/sales/marinade/query";
            var range = Map.of("startDate", first.toString(), "endDate", tomorrow.toString());
            assertThat(other.request("POST", endpoint, range, true).status()).isEqualTo(404);
            assertThat(owner.request("POST", endpoint, range, false).status()).isEqualTo(403);
            verifyNoInteractions(salesClient);

            var initial = owner.request("POST", endpoint, range, true);
            assertThat(initial.status()).isEqualTo(200);
            String firstRecord = initial.body().path("record").path("id").asString();
            var items = initial.body().path("report").path("items");
            assertThat(items.size()).isEqualTo(15);
            assertThat(items.get(14).path("name").asString()).isEqualTo("面包");
            var initialDays = initial.body().path("report").path("days");
            assertThat(initialDays.get(0).path("quantities").get(0).asString()).isEqualTo("1.0");
            assertThat(initialDays.get(0).path("quantities").get(14).asString()).isEqualTo("1.3");
            assertThat(initialDays.get(1).path("quantities").isNull()).isTrue();
            var issue = initial.body().path("report").path("issues").get(0).path("sale");
            assertThat(issue.path("code").asString()).isEqualTo(newProduct);
            assertThat(issue.path("reason").asString()).isEqualTo("未填写原料配方");
            assertThat(jdbc.queryForObject("SELECT name FROM catalog_products WHERE code=?", String.class, newProduct)).isEqualTo("腌制新商品");
            assertThat(jdbc.queryForObject("SELECT name FROM catalog_products WHERE code=?", String.class, product)).isEqualTo("测试鸡腿堡");
            assertThat(jdbc.queryForList("SELECT sales_date FROM daily_sales_cache WHERE account_id=? ORDER BY sales_date",
                java.sql.Date.class, account)).containsExactly(java.sql.Date.valueOf(first), java.sql.Date.valueOf(empty));

            jdbc.update("UPDATE catalog_recipe_lines SET quantity=2 WHERE product_code=? AND material_code='11003'", product);
            jdbc.update("DELETE FROM catalog_products WHERE code=?", newProduct);
            var again = owner.request("POST", endpoint, range, true);
            assertThat(again.status()).isEqualTo(200);
            String secondRecord = again.body().path("record").path("id").asString();
            assertThat(secondRecord).isNotEqualTo(firstRecord);
            var days = again.body().path("report").path("days");
            assertThat(days.get(0).path("cached").asBoolean()).isTrue();
            assertThat(days.get(0).path("quantities").get(0).asString()).isEqualTo("2.0");
            assertThat(days.get(1).path("cached").asBoolean()).isTrue();
            assertThat(days.get(1).path("quantities").isNull()).isTrue();
            assertThat(days.get(2).path("cached").asBoolean()).isFalse();
            assertThat(days.get(3).path("cached").asBoolean()).isFalse();
            assertThat(jdbc.queryForObject("SELECT name FROM catalog_products WHERE code=?", String.class, newProduct)).isEqualTo("腌制新商品");
            verify(salesClient).salesWithScope(any(), anyString(), eq(first), eq(first));
            verify(salesClient).salesWithScope(any(), anyString(), eq(empty), eq(empty));
            verify(salesClient, times(2)).sales(any(), anyString(), eq(today), eq(today));
            verify(salesClient, times(2)).sales(any(), anyString(), eq(tomorrow), eq(tomorrow));
            assertThat(jdbc.queryForObject("SELECT count(*) FROM daily_sales_cache WHERE account_id=?", Integer.class, account)).isEqualTo(2);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM sales_records WHERE account_id=?", Integer.class, account)).isZero();

            var secondBinding = other.request("POST", "/manyibao-accounts", Map.of("username", "marinade-store",
                "password", "wrong-password", "remark", ""), true);
            assertThat(secondBinding.status()).isEqualTo(201);
            long secondAccount = secondBinding.body().path("id").asLong();
            String otherHistory = "/manyibao-accounts/" + secondAccount + "/sales/marinade";
            var past = Map.of("startDate", first.toString(), "endDate", empty.toString());
            assertThat(other.request("POST", otherHistory + "/query", past, true).status()).isEqualTo(422);
            assertThat(other.request("GET", otherHistory, null, false).body().path("total").asInt()).isZero();
            assertThat(other.request("PUT", "/manyibao-accounts/" + secondAccount, Map.of("username", "marinade-store",
                "password", "private-password", "remark", ""), true).status()).isEqualTo(200);
            var reused = other.request("POST", otherHistory + "/query", past, true);
            assertThat(reused.status()).isEqualTo(200);
            assertThat(reused.body().path("report").path("days").get(0).path("cached").asBoolean()).isTrue();
            assertThat(reused.body().path("report").path("days").get(1).path("cached").asBoolean()).isTrue();
            assertThat(reused.body().path("record").path("id").asString()).isNotEqualTo(firstRecord);
            assertThat(other.request("GET", otherHistory, null, false).body().path("total").asInt()).isEqualTo(1);
            assertThat(other.request("GET", otherHistory + "/" + firstRecord, null, false).status()).isEqualTo(404);
            verify(salesClient, times(2)).salesCacheScope(any(), eq("private-password"));
            verify(salesClient).salesCacheScope(any(), eq("wrong-password"));

            String historyPath = "/manyibao-accounts/" + account + "/sales/marinade";
            var history = owner.request("GET", historyPath, null, false);
            assertThat(history.status()).isEqualTo(200);
            assertThat(history.body().path("total").asInt()).isEqualTo(2);
            assertThat(history.body().path("items").get(0).path("id").asString()).isEqualTo(secondRecord);
            assertThat(jdbc.queryForObject("SELECT jsonb_array_length(daily_sales_json) FROM marinade_sales_records WHERE id=?",
                Integer.class, UUID.fromString(firstRecord))).isEqualTo(4);
            jdbc.update("UPDATE daily_sales_cache SET rows_json='[]'::jsonb WHERE account_id=? AND sales_date=?", account, first);
            jdbc.update("DELETE FROM catalog_products WHERE code=?", newProduct);
            String recordPath = historyPath + "/" + firstRecord;
            String openPath = recordPath + "/open";
            String analysisPath = recordPath + "/analysis?version=0";
            assertThat(other.request("POST", analysisPath, null, true).status()).isEqualTo(404);
            assertThat(owner.request("POST", analysisPath, null, false).status()).isEqualTo(403);
            verifyNoInteractions(analysisService);
            var analysis = owner.request("POST", analysisPath, null, true);
            assertThat(analysis.status()).isEqualTo(200);
            String conversation = "/manyibao-accounts/" + account + "/ai/marinade/conversations/"
                    + analysis.body().path("conversationId").asString();
            assertThat(owner.request("GET", conversation, null, false).raw()).contains("腌制消耗", "LOCAL");
            assertThat(other.request("GET", conversation, null, false).status()).isEqualTo(404);
            var stream = owner.analysisStream(recordPath + "/analysis/stream?version=0");
            try (var body = stream.body()) {
                assertThat(stream.statusCode()).isEqualTo(200);
                assertThat(new String(body.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8))
                        .containsSubsequence("event:start", "腌制消耗", "event:done", "notice");
            }
            assertThat(other.request("POST", openPath, null, true).status()).isEqualTo(404);
            assertThat(owner.request("POST", openPath, null, false).status()).isEqualTo(403);
            assertThat(owner.request("GET", recordPath, null, false).status()).isEqualTo(200);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_products WHERE code=?", Integer.class, newProduct)).isZero();

            var reopened = owner.request("POST", openPath, null, true);
            assertThat(reopened.status()).isEqualTo(200);
            assertThat(reopened.body().path("report").path("days").get(0).path("quantities").get(0).asString()).isEqualTo("2.0");
            assertThat(reopened.body().path("report").path("days").get(0).path("quantities").get(14).asString()).isEqualTo("1.3");
            var reopenedIssue = reopened.body().path("report").path("issues").get(0).path("sale");
            assertThat(reopenedIssue.path("code").asString()).isEqualTo(newProduct);
            assertThat(reopenedIssue.path("reason").asString()).isEqualTo("未填写原料配方");
            assertThat(jdbc.queryForObject("SELECT name FROM catalog_products WHERE code=?", String.class, newProduct)).isEqualTo("腌制新商品");
            assertThat(jdbc.queryForObject("SELECT rows_json::text FROM daily_sales_cache WHERE account_id=? AND sales_date=?",
                String.class, account, first)).isEqualTo("[]");
            assertThat(other.request("GET", recordPath, null, false).status()).isEqualTo(404);

            var name = Map.of("name", " 腌制消耗复核 ", "version", 0);
            assertThat(other.request("PATCH", recordPath + "/name", name, true).status()).isEqualTo(404);
            var renamed = owner.request("PATCH", recordPath + "/name", name, true);
            assertThat(renamed.status()).isEqualTo(200);
            assertThat(renamed.body().path("name").asString()).isEqualTo("腌制消耗复核");
            assertThat(renamed.body().path("version").asInt()).isEqualTo(1);
            assertThat(owner.request("PATCH", recordPath + "/name", name, true).status()).isEqualTo(409);
            assertThat(owner.request("GET", recordPath, null, false).body().path("record").path("name").asString())
                .isEqualTo("腌制消耗复核");
            assertThat(other.request("DELETE", recordPath, null, true).status()).isEqualTo(404);
            assertThat(owner.request("DELETE", recordPath, null, false).status()).isEqualTo(403);
            var cachedBefore = jdbc.queryForList("SELECT rows_json::text FROM daily_sales_cache WHERE account_id=? ORDER BY sales_date",
                String.class, account);
            assertThat(owner.request("DELETE", recordPath, null, true).status()).isEqualTo(204);
            assertThat(owner.request("GET", conversation, null, false).status()).isEqualTo(404);
            assertThat(owner.request("GET", recordPath, null, false).status()).isEqualTo(404);
            assertThat(owner.request("POST", openPath, null, true).status()).isEqualTo(404);
            assertThat(owner.request("GET", historyPath, null, false).body().path("total").asInt()).isEqualTo(1);
            assertThat(jdbc.queryForList("SELECT rows_json::text FROM daily_sales_cache WHERE account_id=? ORDER BY sales_date",
                String.class, account)).isEqualTo(cachedBefore);
            verifyNoMoreInteractions(salesClient);
        }
    }

    @Test
    void marinadeForecastChecksScopeStockAndChangesWithoutExternalFetch() throws Exception {
        grantUserPermission("ai:use");
        long owner = createAccount("forecast@example.com", userRoleId);
        long account = queueAccount(owner, "forecast");
        long other = queueAccount(owner, "elsewhere");
        var id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO marinade_sales_records(id, owner_id, account_id, start_date, end_date, saved_at,
                    line_count, name, daily_sales_json)
                VALUES(?, ?, ?, '2024-02-29', '2024-02-29', now(), 0, '私有备注',
                    '[{"date":"2024-02-29","cached":false,"rows":[]}]'::jsonb)
                """, id, owner, account);
        var path = "/manyibao-accounts/" + account + "/sales/marinade/" + id + "/forecast";
        var first = Map.of("version", 0, "inputs", Map.of());
        try (Browser member = new Browser()) {
            member.login("forecast@example.com");
            assertThat(member.request("POST", path, first, false).status()).isEqualTo(403);
            assertThat(member.request("POST", path.replace("/" + account + "/", "/" + other + "/"), first, true).status()).isEqualTo(404);
            var preview = member.request("POST", path, first, true);
            assertThat(preview.status()).as(preview.raw()).isEqualTo(200);
            assertThat(preview.raw()).contains("2024-03-01", "样本不足").doesNotContain("私有备注");
            String key = preview.body().path("fingerprint").asString();
            var inputs = Map.of("辣肉", Map.of("stock", "1.25", "demand", "3"));
            assertThat(member.request("POST", path, Map.of("version", 0, "fingerprint", "stale", "inputs", inputs), true)
                    .status()).isEqualTo(409);
            assertThat(member.request("POST", path, Map.of("version", 0, "fingerprint", key,
                    "inputs", Map.of("辣肉", Map.of("stock", "-1"))), true).status()).isEqualTo(400);
            verifyNoInteractions(analysisService);
            var request = Map.of("version", 0, "fingerprint", key, "inputs", inputs, "explain", true);
            var result = member.request("POST", path, request, true);
            assertThat(result.body().path("lines").get(0).path("suggestion").asString()).isEqualTo("1.8");
            verify(analysisService).generate(eq(new Scope(owner, account, "forecast")), any(), anyString(), eq(List.of()));
            jdbc.update("UPDATE marinade_sales_records SET version=1 WHERE id=?", id);
            assertThat(member.request("POST", path, request, true).status()).isEqualTo(409);
            jdbc.update("DELETE FROM app_role_permissions WHERE role_id=? AND permission_id IN "
                    + "(SELECT id FROM app_permissions WHERE code='marinade:access')", userRoleId);
            assertThat(member.request("POST", path, first, true).status()).isEqualTo(403);
            verifyNoInteractions(salesClient);
        }
    }

    @Test
    void replenishmentUsesSavedSalesAndChecksPacksSnapshotAndAccess() throws Exception {
        grantUserPermission("ai:use");
        long owner = createAccount("plan@example.com", userRoleId);
        long account = queueAccount(owner, "plan");
        long other = queueAccount(owner, "elsewhere");
        String sale = salesSample(owner, account, "2026-12-01", "2026-12-03", 0, 10, "plan-product");
        String path = "/manyibao-accounts/" + account + "/sales/" + sale + "/replenishment";
        try (Browser member = new Browser()) {
            jdbc.update("INSERT INTO catalog_products(code,name) VALUES('plan-product','鸡堡')");
            jdbc.update("INSERT INTO catalog_materials(code,name,standard_unit) VALUES('plan-material','鸡肉','千克')");
            jdbc.update("INSERT INTO catalog_recipe_lines(product_code,material_code,quantity) VALUES('plan-product','plan-material',1)");
            jdbc.update("""
                    INSERT INTO catalog_delivery_options(delivery_code,material_code,delivery_name,delivery_unit,
                        conversion_factor,conversion_unit,specification)
                    VALUES ('plan-pack','plan-material','鸡肉','箱',2000,'克','2kg')
                    """);
            member.login("plan@example.com");
            assertThat(member.request("GET", path.replace("/" + account + "/", "/" + other + "/"), null, false).status()).isEqualTo(404);
            var basis = member.request("GET", path, null, false);
            assertThat(basis.status()).isEqualTo(200);
            assertThat(basis.raw()).contains("3.33333333", "plan-pack").doesNotContain("私人备注", "plan-product");
            String key = basis.body().path("fingerprint").asString();
            var row = Map.of("code", "plan-material", "pack", "plan-pack", "stock", "3", "transit", "1", "safety", "1", "life", 2);
            var request = Map.of("fingerprint", key, "cycle", 3, "rows", List.of(row));
            var result = member.request("POST", path, request, true);
            assertThat(result.status()).as(result.raw()).isEqualTo(200);
            assertThat(result.body().path("lines").get(0).path("packs").asString()).isEqualTo("4");
            assertThat(result.raw()).contains("短于配送周期").doesNotContain("私人备注");
            assertThat(member.request("POST", path, Map.of("fingerprint", key, "cycle", 3, "rows", List.of(row),
                    "explain", true), true).status()).isEqualTo(200);
            assertThat(member.request("POST", path, Map.of("fingerprint", key, "cycle", 3, "rows", List.of(
                    Map.of("code", "plan-material", "stock", "-1"))), true).status()).isEqualTo(400);
            jdbc.update("UPDATE catalog_delivery_options SET conversion_factor=3000 WHERE delivery_code='plan-pack'");
            assertThat(member.request("POST", path, request, true).status()).isEqualTo(409);
            jdbc.update("DELETE FROM app_role_permissions WHERE role_id=? AND permission_id IN "
                    + "(SELECT id FROM app_permissions WHERE code='demand:access')", userRoleId);
            assertThat(member.request("GET", path, null, false).status()).isEqualTo(403);
            assertThat(member.request("POST", path, request, true).status()).isEqualTo(403);
            verifyNoInteractions(salesClient);
        } finally {
            jdbc.update("DELETE FROM catalog_delivery_options WHERE delivery_code='plan-pack'");
            jdbc.update("DELETE FROM catalog_recipe_lines WHERE product_code='plan-product'");
            jdbc.update("DELETE FROM catalog_materials WHERE code='plan-material'");
            jdbc.update("DELETE FROM catalog_products WHERE code='plan-product'");
        }
    }

    @Test
    void correlationUsesLedgerMonthAndChecksBothModulesOnGenerationAndHistory() throws Exception {
        grantUserPermission("ai:use");
        long owner = createAccount("correlation@example.com", userRoleId);
        long account = queueAccount(owner, "store-a");
        long other = queueAccount(owner, "store-b");
        configureInventoryGateway("correlation-material");
        try (Browser member = new Browser()) {
            member.login("correlation@example.com");
            String root = "/manyibao-accounts/" + account;
            String path = createHistoryLedger(member, root);
            var inputs = Map.of("0", Map.of("C", "20", "G", "75", "K", "80", "L", "2", "I", "5",
                    "transferIn", "4", "transferOut", "2", "E", "30", "O", "456.78"));
            assertThat(member.request("PUT", path, Map.of("version", 0, "inputs", inputs), true).status()).isEqualTo(200);
            // 建台账时会访问上游，下面只校验分析期间没有额外请求。
            org.mockito.Mockito.clearInvocations(salesClient);
            String endpoint = path + "/correlation/analysis";
            String url = endpoint + "?version=1";
            String start = "2026-10-01";
            String end = "2026-10-31";
            salesSample(owner, other, start, end, 5, 501);
            salesSample(owner, account, start, "2026-10-30", 4, 502);
            assertThat(member.request("POST", endpoint + "?version=0", null, true).status()).isEqualTo(409);
            assertThat(member.request("POST", url, null, true).raw()).contains("缺少完整销售", start, end);
            jdbc.update("INSERT INTO catalog_products(code,name) VALUES('correlation-product','鸡堡')");
            jdbc.update("INSERT INTO catalog_materials(code,name,standard_unit) VALUES('correlation-material','鸡肉','克') "
                    + "ON CONFLICT(code) DO UPDATE SET standard_unit='克'");
            jdbc.update("INSERT INTO catalog_recipe_lines(product_code,material_code,quantity) VALUES('correlation-product','correlation-material',1500)");
            salesSample(owner, account, start, end, 0, 503, "correlation-product");
            salesSample(owner, account, start, end, 1, 20, "correlation-product");
            var report = member.request("POST", url, null, true);
            assertThat(report.status()).isEqualTo(200);
            assertThat(report.raw()).contains("推算 35，理论 30，差额 5", "待核实", "2026-10-01 至 2026-10-31")
                    .doesNotContain("correlation-product", "456.78", "amountReview");
            String id = report.body().path("conversationId").asString();
            String history = root + "/ai/correlation/conversations/" + id;
            assertThat(member.request("GET", history, null, false).raw()).contains("推算 35");
            assertThat(member.request("GET", root + "/ai/inventory/conversations/" + id, null, false).status()).isEqualTo(404);
            try (var body = member.analysisStream(endpoint + "/stream?version=1&conversationId=" + id).body()) {
                assertThat(new String(body.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8))
                        .containsSubsequence("event:start", "推算 35", "event:done");
            }
            jdbc.update("UPDATE catalog_recipe_lines SET quantity=1600 WHERE product_code='correlation-product'");
            assertThat(member.request("POST", url + "&conversationId=" + id, null, true).status()).isEqualTo(409);
            jdbc.update("DELETE FROM app_role_permissions WHERE role_id=? AND permission_id IN "
                    + "(SELECT id FROM app_permissions WHERE code='sales:access')", userRoleId);
            assertThat(member.request("POST", url, null, true).status()).isEqualTo(403);
            assertThat(member.request("GET", history, null, false).status()).isEqualTo(403);
            assertThat(member.request("DELETE", history, null, true).status()).isEqualTo(403);
            grantUserPermission("sales:access");
            jdbc.update("DELETE FROM app_role_permissions WHERE role_id=? AND permission_id IN "
                    + "(SELECT id FROM app_permissions WHERE code='inventory:access')", userRoleId);
            assertThat(member.request("POST", url, null, true).status()).isEqualTo(403);
            assertThat(member.request("GET", history, null, false).status()).isEqualTo(403);
            verifyNoInteractions(salesClient);
        } finally {
            jdbc.update("DELETE FROM catalog_recipe_lines WHERE product_code='correlation-product'");
            jdbc.update("DELETE FROM catalog_materials WHERE code='correlation-material'");
            jdbc.update("DELETE FROM catalog_products WHERE code='correlation-product'");
        }
    }

    @Test
    void dailyReportReadsOnlyLatestSingleDayDataAndChecksPermissionsAgain() throws Exception {
        grantUserPermission("ai:use");
        long owner = createAccount("daily@example.com", userRoleId);
        long account = queueAccount(owner, "store-a");
        long other = queueAccount(owner, "store-b");
        String day = "2026-09-30";
        salesSample(owner, account, day, day, 0, 301);
        salesSample(owner, account, day, day, 1, 0);
        salesSample(owner, account, "2026-09-29", day, 2, 302);
        salesSample(owner, other, day, day, 3, 303);
        demandSample(owner, account, day, day, 4, 216);
        jdbc.update("""
                INSERT INTO scrap_records(owner_id,account_id,name,start_date,end_date,order_count,line_count,snapshot)
                VALUES(?,?,'报废','2026-09-30','2026-09-30',1,1,
                '{"billCount":1,"lineCount":1,"cachedCount":0,"fetchedCount":1,"goods":[
                {"name":"鸡肉","quantity":"2","unit":"克","amount":"777.89","missingAmountLines":0}],
                "sources":[{"info":{"status":"approved"},"previouslyCached":false,"lines":[]}]}')
                """, owner, account);
        configureInventoryGateway();
        try (Browser browser = new Browser()) {
            browser.login("daily@example.com");
            String root = "/manyibao-accounts/" + account;
            createHistoryLedger(browser, root);
            String path = root + "/ai/daily?day=" + day;
            assertThat(browser.request("POST", path, null, false).status()).isEqualTo(403);
            assertThat(browser.request("POST", root + "/ai/daily?day=2999-01-01", null, true).status()).isEqualTo(400);
            var accepted = browser.request("POST", path, null, true);
            assertThat(accepted.status()).isEqualTo(202);
            String id = accepted.body().path("taskId").asString();
            awaitQueueIdle();
            String result = "/background-tasks/" + id + "/result";
            var report = browser.request("GET", result, null, false);
            assertThat(report.status()).isEqualTo(200);
            assertThat(report.raw()).contains("净销量 0", "货单 1 张", "鸡肉 2克", "督导审批通过 1 单", "物料行数", "dataTime")
                    .doesNotContain("净销量 301", "净销量 302", "净销量 303", "secret-supplier", "777.89", "MISSING");
            assertThat(browser.request("POST", path, null, true).body().path("taskId").asString()).isEqualTo(id);
            assertThat(browser.request("GET", result, null, false).body()).isEqualTo(report.body());
            jdbc.update("DELETE FROM app_role_permissions WHERE role_id=? AND permission_id IN "
                    + "(SELECT id FROM app_permissions WHERE code='sales:access')", userRoleId);
            assertThat(browser.request("GET", result, null, false).status()).isEqualTo(403);
            assertThat(browser.request("POST", path + "&refresh=true", null, true).body().path("taskId").asString()).isEqualTo(id);
            awaitQueueIdle();
            assertThat(browser.request("GET", result, null, false).raw()).contains("DENIED", "物料行数").doesNotContain("净销量");
            assertThat(tasks.notices(owner).stream().filter(n -> n.kind() == Kind.AI_DAILY).count()).isOne();
        }
    }

    @Test
    void dailyFailureAndConcurrentRetriesReuseOneNotice() throws Exception {
        long owner = createAccount("daily-retry@example.com", userRoleId);
        long account = queueAccount(owner, "daily-retry");
        LocalDate day = LocalDate.parse("2026-03-01");
        String sale = salesSample(owner, account, day.toString(), day.toString(), 0, 20);
        jdbc.update("UPDATE sales_records SET raw_response_json='{}' WHERE id=?", sale);
        try (Browser member = new Browser()) {
            member.login("daily-retry@example.com");
            assertThat(member.request("POST", "/manyibao-accounts/" + account + "/ai/daily?day=" + day,
                    null, true).status()).isEqualTo(403);
        }
        grantUserPermission("ai:use");
        UUID id = tasks.submitDaily(owner, account, day, false).taskId();
        awaitQueueIdle();
        assertThat(taskStatus(id)).isEqualTo("FAILED");
        tasks.markRead(owner, id);
        salesSample(owner, account, day.toString(), day.toString(), 1, 25);
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(3)) {
            var retries = java.util.stream.IntStream.range(0, 4).mapToObj(i ->
                    pool.submit(() -> tasks.submitDaily(owner, account, day, false).taskId())).toList();
            for (var retry : retries) assertThat(retry.get()).isEqualTo(id);
        }
        awaitQueueIdle();
        assertThat(taskStatus(id)).isEqualTo("SUCCEEDED");
        assertThat(tasks.result(owner, id).value().toString()).contains("净销量 25", "MISSING");
        var notices = tasks.notices(owner);
        assertThat(notices).hasSize(1);
        assertThat(notices.getFirst().id()).isEqualTo(id.toString());
        assertThat(notices.getFirst().businessDay()).isEqualTo(day.toString());
        assertThat(notices.getFirst().unread()).isTrue();
        var next = tasks.submitDaily(owner, account, day.plusDays(1), false).taskId();
        awaitQueueIdle();
        assertThat(next).isNotEqualTo(id);
        assertThat(tasks.result(owner, next).value().toString()).contains("没有可用的单日记录");
    }

    private long demandSample(long owner, long account, String start, String end, int quantity, int amount) {
        String snapshot = """
                {"summary":{"orderCount":1,"deliveryCount":1,"lineCount":1,"cachedCount":0,"fetchedCount":1,
                 "goods":[{"code":"D","name":"鸡肉","unit":"箱","specification":"1kg","quantity":"%d",
                 "missingQuantityLines":0,"priceVaries":false,"amount":"%d","mapping":{"materialCode":"ai-dm",
                 "materialName":"鸡肉","standardUnit":"千克","quantity":"%d","factor":"1","conversionUnit":"千克",
                 "status":"已匹配"}}],"stock":[],"sources":[{"previouslyCached":false,"info":{"id":"secret-id",
                 "deliverDate":"%s","supplierName":"secret-supplier"},"lines":[{"code":"D","unit":"箱","specification":"1kg"}]}]}}
                """.formatted(quantity, amount, quantity, start);
        return jdbc.queryForObject("""
                INSERT INTO demand_records(owner_id,account_id,name,start_date,end_date,order_count,line_count,snapshot)
                VALUES(?,?,'要货',?::date,?::date,1,1,?::jsonb) RETURNING id
                """, Long.class, owner, account, start, end, snapshot);
    }

    @Test
    void operatingAlertsCompareOnlySameStoreLedgersAndApprovedScrapWithSales() throws Exception {
        grantUserPermission("ai:use");
        long owner = createAccount("alert-sources@example.com", userRoleId);
        long account = queueAccount(owner, "store-a");
        configureInventoryGateway();
        jdbc.update("INSERT INTO catalog_products(code,name) VALUES('alert-product','鸡堡')");
        jdbc.update("INSERT INTO catalog_materials(code,name,standard_unit) VALUES('alert-m','鸡肉','克')");
        jdbc.update("INSERT INTO catalog_recipe_lines(product_code,material_code,quantity) VALUES('alert-product','alert-m',2)");
        String salesId = null;
        for (int i = 1; i <= 4; i++) {
            String day = "2026-03-0" + i;
            salesId = salesSample(owner, account, day, day, i, 50, "alert-product");
            String snapshot = """
                    {"billCount":1,"lineCount":1,"cachedCount":1,"fetchedCount":0,"goods":[],"sources":[
                      {"previouslyCached":true,"fetchedAt":"2026-03-05T12:00:00Z",
                       "info":{"id":"11","billDate":"%s","status":"approved"},
                       "lines":[{"id":"22","materialId":"33","code":"alert-m","name":"鸡肉","unit":"克","quantity":"%d"}]}]}
                    """.formatted(day, i == 4 ? 7 : 2);
            jdbc.update("""
                    INSERT INTO scrap_records(owner_id,account_id,name,start_date,end_date,order_count,line_count,snapshot)
                    VALUES(?,?,'报废',?::date,?::date,1,1,?::jsonb)
                    """, owner, account, day, day, snapshot);
        }
        try (Browser member = new Browser()) {
            member.login("alert-sources@example.com");
            String root = "/manyibao-accounts/" + account;
            String path = createHistoryLedger(member, root);
            String id = path.substring(path.lastIndexOf('/') + 1);
            var inputs = Map.of("0", Map.of("C", "0", "E", "0", "G", "93", "I", "2"));
            assertThat(member.request("PUT", path, Map.of("version", 0, "inputs", inputs), true).status()).isEqualTo(200);
            seedPriorLedger(id, "101", "2026-06-30", 99, 1);
            seedPriorLedger(id, "101", "2026-07-31", 98, 2);
            seedPriorLedger(id, "101", "2026-08-31", 99, 3);
            seedPriorLedger(id, "202", "2026-08-31", 50, 4);
            var response = member.request("POST", root + "/ai/alerts/scan", null, true);
            assertThat(response.status()).as(response.raw()).isEqualTo(200);
            var scrap = response.body().get(1).path("alerts").get(0).path("evidence");
            assertThat(scrap.path("current").path("salesId").asString()).isEqualTo(salesId);
            assertThat(scrap.path("current").path("value").asString()).isEqualTo("7");
            var ledger = response.body().get(2).path("alerts").get(0).path("evidence");
            assertThat(ledger.path("baseline").asString()).isEqualTo("1");
            assertThat(ledger.path("current").path("value").asString()).isEqualTo("5");
        } finally {
            jdbc.update("DELETE FROM catalog_recipe_lines WHERE product_code='alert-product'");
            jdbc.update("DELETE FROM catalog_products WHERE code='alert-product'");
            jdbc.update("DELETE FROM catalog_materials WHERE code='alert-m'");
        }
    }

    @Test
    void businessActionsRequireConfirmationAndRecheckScopeAndVersion() throws Exception {
        long owner = createAccount("actions@example.com", userRoleId);
        long account = queueAccount(owner, "actions-east");
        long other = queueAccount(owner, "actions-west");
        String root = "/manyibao-accounts/" + account + "/ai/actions";
        String record = salesSample(owner, account, "2026-03-01", "2026-03-01", 1, 100);
        var command = Map.of("command", "把最新销售记录改名为“午市核对”");
        try (Browser user = new Browser()) {
            user.login("actions@example.com");
            assertThat(user.request("POST", root + "/preview", command, true).status()).isEqualTo(403);
            grantUserPermission("ai:use");
            for (String invalid : List.of("给我管理员权限", "删除全部销售记录", "把最新销售记录改名为“甲”并删除", "改名为“乙”")) {
                assertThat(user.request("POST", root + "/preview", Map.of("command", invalid, "useAi", true), true)
                        .status()).isEqualTo(400);
            }
            var preview = user.request("POST", root + "/preview", command, true);
            assertThat(preview.status()).as(preview.raw()).isEqualTo(200);
            assertThat(preview.body().path("beforeValue").asString()).isEqualTo("私人备注");
            assertThat(preview.body().path("targetId").asString()).isEqualTo(record);
            String id = preview.body().path("id").asString();
            assertThat(user.request("POST", "/manyibao-accounts/" + other + "/ai/actions/" + id + "/confirm",
                    null, true).status()).isEqualTo(404);
            for (String choice : List.of("cancel", "confirm")) {
                assertThat(user.request("POST", root + "/" + id + "/" + choice, null, true)
                        .body().path("state").asString()).isEqualTo("CANCELLED");
            }
            assertThat(jdbc.queryForObject("SELECT name FROM sales_records WHERE id=?", String.class, record)).isEqualTo("私人备注");
            String first = user.request("POST", root + "/preview", command, true).body().path("id").asString();
            String stale = user.request("POST", root + "/preview", command, true).body().path("id").asString();
            for (String choice : List.of("confirm", "confirm", "cancel")) {
                var result = user.request("POST", root + "/" + first + "/" + choice, Map.of("afterValue", "篡改"), true);
                assertThat(result.body().path("state").asString()).as(result.raw()).isEqualTo("EXECUTED");
            }
            assertThat(user.request("POST", root + "/" + stale + "/confirm", null, true)
                    .body().path("state").asString()).isEqualTo("STALE");
            assertThat(jdbc.queryForObject("SELECT name FROM sales_records WHERE id=?", String.class, record)).isEqualTo("午市核对");
            assertThat(jdbc.queryForObject("SELECT version FROM sales_records WHERE id=?", Long.class, record))
                    .isEqualTo(preview.body().path("targetVersion").asLong() + 1);
            assertThat(user.request("GET", root, null, false).raw()).contains("CANCELLED", "EXECUTED", "STALE", "午市核对");
            var next = Map.of("command", "最新销售记录改成“晚市”");
            String expired = user.request("POST", root + "/preview", next, true).body().path("id").asString();
            jdbc.update("UPDATE ai_business_actions SET expires_at=now() WHERE id=?::uuid", expired);
            assertThat(user.request("POST", root + "/" + expired + "/confirm", null, true)
                    .body().path("state").asString()).isEqualTo("EXPIRED");
            String pending = user.request("POST", root + "/preview", next, true).body().path("id").asString();
            jdbc.update("""
                    DELETE FROM app_role_permissions WHERE role_id=?
                    AND permission_id IN (SELECT id FROM app_permissions WHERE code='sales:access')
                    """, userRoleId);
            assertThat(user.request("POST", root + "/" + pending + "/confirm", null, true).status()).isEqualTo(403);
            assertThat(user.request("GET", root, null, false).body().size()).isZero();
            assertThat(jdbc.queryForObject("SELECT name FROM sales_records WHERE id=?", String.class, record)).isEqualTo("午市核对");
        }
    }

    @Test
    void businessActionsRenameSingleRecordsAndRejectReplacedTargets() throws Exception {
        grantUserPermission("ai:use");
        long owner = createAccount("actions-records@example.com", userRoleId);
        long account = queueAccount(owner, "store-a");
        String root = "/manyibao-accounts/" + account;
        String actions = root + "/ai/actions/";
        String day = "2026-03-01";
        demandSample(owner, account, day, day, 1, 100);
        jdbc.update("""
                INSERT INTO scrap_records(owner_id,account_id,name,start_date,end_date,order_count,line_count,snapshot)
                VALUES(?,?,'报废','2026-03-01','2026-03-01',1,1,'{"sources":[]}')
                """, owner, account);
        configureInventoryGateway();
        try (Browser user = new Browser()) {
            user.login("actions-records@example.com");
            createHistoryLedger(user, root);
            for (String module : List.of("要货记录", "报废记录", "盘点台账")) {
                var command = Map.of("command", "请将最新的" + module + "更名为“已核对”");
                var preview = user.request("POST", actions + "preview", command, true);
                assertThat(preview.status()).as(module + preview.raw()).isEqualTo(200);
                var result = user.request("POST", actions + preview.body().path("id").asString() + "/confirm", null, true);
                assertThat(result.body().path("state").asString()).as(module + result.raw()).isEqualTo("EXECUTED");
                assertThat(user.request("POST", actions + "preview", command, true).status()).isEqualTo(400);
            }
            var rename = Map.of("command", "把最新要货记录改名为“夜班”");
            String id = user.request("POST", actions + "preview", rename, true).body().path("id").asString();
            demandSample(owner, account, day, day, 2, 100);
            assertThat(user.request("POST", actions + id + "/confirm", null, true)
                    .body().path("state").asString()).isEqualTo("STALE");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM demand_records WHERE account_id=? AND name='夜班'",
                    Integer.class, account)).isZero();
        }
    }

    @Test
    void businessActionsCanDismissAndRestoreOnlyTheCurrentSalesAlert() throws Exception {
        long owner = createAccount("actions-alert@example.com", userRoleId);
        long account = queueAccount(owner, "actions-alert");
        grantUserPermission("ai:use");
        for (int i = 1; i <= 5; i++) {
            String day = "2026-03-0" + i;
            salesSample(owner, account, day, day, i, i == 5 ? 500 : 100);
        }
        String root = "/manyibao-accounts/" + account + "/ai";
        try (Browser user = new Browser()) {
            user.login("actions-alert@example.com");
            assertThat(user.request("POST", root + "/alerts/scan", null, true).status()).isEqualTo(200);
            for (String command : List.of("把净销量预警标记为误报", "撤销净销量预警的误报标记")) {
                var preview = user.request("POST", root + "/actions/preview", Map.of("command", command), true);
                assertThat(preview.status()).as(preview.raw()).isEqualTo(200);
                var result = user.request("POST", root + "/actions/" + preview.body().path("id").asString() + "/confirm", null, true);
                assertThat(result.body().path("state").asString()).as(result.raw()).isEqualTo("EXECUTED");
                assertThat(jdbc.queryForObject("SELECT state FROM ai_operating_alerts WHERE account_id=? AND module='sales'",
                        String.class, account)).isEqualTo(command.startsWith("撤销") ? "ACTIVE" : "DISMISSED");
            }
        }
    }

    @Test
    void knowledgeIsPrivateVersionedAndExpiredOrDeletedSourcesAreNotSearchable() throws Exception {
        long owner = createAccount("knowledge@example.com", userRoleId);
        createAccount("stranger-kb@example.com", userRoleId);
        long account = queueAccount(owner, "kb-east");
        long west = queueAccount(owner, "kb-west");
        String root = "/manyibao-accounts/" + account + "/ai/knowledge";
        String other = "/manyibao-accounts/" + west + "/ai/knowledge";
        String question = "如何交接班";
        var request = Map.of("question", question);
        var doc = Map.of("title", "门店交接制度", "source", "值班手册第3页", "content", "每日检查。\n交接班时双方签字。");
        try (Browser member = new Browser(); Browser stranger = new Browser()) {
            member.login("knowledge@example.com");
            stranger.login("stranger-kb@example.com");
            assertThat(member.request("GET", root, null, false).status()).isEqualTo(403);
            grantUserPermission("ai:use");
            assertThat(member.request("POST", root, doc, false).status()).isEqualTo(403);
            assertThat(member.request("POST", root, doc, true).status()).isEqualTo(201);
            var first = member.request("POST", root + "/query", request, true);
            assertThat(first.status()).as(first.raw()).isEqualTo(200);
            var citation = first.body().path("citations").get(0);
            assertThat(citation.path("line").asInt()).isEqualTo(2);
            assertThat(citation.path("source").asString()).isEqualTo("值班手册第3页");
            String suffix = "/" + citation.path("id").asString();
            var confirmed = Map.of("question", question, "fingerprint", first.body().path("fingerprint").asString());
            assertThat(member.request("POST", root + "/query", confirmed, true).status()).isEqualTo(200);
            assertThat(stranger.request("POST", root + "/query", request, true).status()).isEqualTo(404);
            assertThat(member.request("POST", other + "/query", request, true).raw()).doesNotContain("签字").contains("没有找到");
            assertThat(member.request("DELETE", other + suffix + "?version=1", null, true).status()).isEqualTo(409);
            assertThat(member.request("POST", root + "/query", Map.of("question", "外卖包装"), true).raw())
                    .doesNotContain("签字").contains("没有找到");
            var revised = Map.of("title", "交接制度", "source", "手册", "content", "交接班填写记录表",
                    "expiresOn", "2020-01-01", "version", 1);
            assertThat(member.request("PUT", root + suffix, revised, true).status()).isEqualTo(204);
            assertThat(member.request("PUT", root + suffix, revised, true).status()).isEqualTo(409);
            assertThat(member.request("POST", root + "/query", confirmed, true).status()).isEqualTo(409);
            assertThat(member.request("POST", root + "/query", request, true).raw()).contains("没有找到").doesNotContain("记录表");
            assertThat(member.request("GET", root, null, false).body().get(0).path("version").asInt()).isEqualTo(2);
            assertThat(member.request("DELETE", root + suffix + "?version=1", null, true).status()).isEqualTo(409);
            assertThat(member.request("DELETE", root + suffix + "?version=2", null, true).status()).isEqualTo(204);
            assertThat(member.request("GET", root, null, false).body().size()).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM ai_conversations WHERE owner_id=?", Integer.class, owner)).isZero();
        }
    }

    @Test
    void comparisonScopesAllStoresAndKeepsPricesAndReportsOutOfHistory() throws Exception {
        long owner = createAccount("compare-stores@example.com", userRoleId);
        long other = createAccount("compare-other@example.com", userRoleId);
        long first = queueAccount(owner, "private-east");
        long second = queueAccount(owner, "private-west");
        long third = queueAccount(owner, "private-south");
        long foreign = queueAccount(other, "private-foreign");
        String url = "/ai/store-comparison";
        String start = "2026-03-01", end = "2026-03-02";
        salesSample(owner, first, start, end, 1, 999);
        salesSample(owner, first, start, end, 2, 0);
        salesSample(owner, second, start, end, 1, 21);
        salesSample(owner, third, start, start, 2, 80);
        salesSample(other, foreign, start, end, 1, 950);
        demandSample(owner, first, start, end, 2, 100);
        demandSample(owner, second, start, end, 1, 70);
        var body = new java.util.HashMap<String, Object>();
        body.put("start", start);
        body.put("end", end);
        body.put("module", "sales");
        body.put("accounts", List.of(first, second, third));
        body.put("explain", true);
        try (Browser user = new Browser()) {
            user.login("compare-stores@example.com");
            assertThat(user.request("POST", url, body, true).status()).isEqualTo(403);
            grantUserPermission("ai:use");
            assertThat(user.request("POST", url, body, false).status()).isEqualTo(403);
            var result = user.request("POST", url, body, true);
            assertThat(result.status()).as(result.raw()).isEqualTo(200);
            var row = result.body().path("summary").path("rows").get(0);
            assertThat(row.path("coverage").asInt()).isEqualTo(2);
            assertThat(row.path("median").asString()).isEqualTo("10.5");
            assertThat(row.path("points").get(0).path("delta").asString()).isEqualTo("-10.5");
            assertThat(row.path("points").get(2).path("value").isNull()).isTrue();
            assertThat(result.raw()).contains("缺少完整同期销售").doesNotContain("私人备注", "private-east", "conversationId");
            body.put("accounts", List.of(first, foreign));
            assertThat(user.request("POST", url, body, true).status()).isEqualTo(404);
            body.put("accounts", List.of(first, first));
            assertThat(user.request("POST", url, body, true).status()).isEqualTo(400);
            body.put("accounts", List.of(first, second));
            body.put("module", "inventory");
            assertThat(user.request("POST", url, body, true).status()).isEqualTo(400);
            body.put("module", "scrap");
            assertThat(user.request("POST", url, body, true).body().path("summary").path("rows").size()).isZero();
            body.put("module", "demand");
            assertThat(user.request("POST", url, body, true).status()).isEqualTo(403);
            grantUserPermission("goods:price:view");
            var prices = user.request("POST", url, body, true);
            assertThat(prices.status()).as(prices.raw()).isEqualTo(200);
            assertThat(prices.body().path("summary").path("rows").get(0).path("median").asString()).isEqualTo("60");
            assertThat(prices.body().path("analysis").asString()).isEmpty();
            assertThat(prices.raw()).doesNotContain("secret-supplier", "secret-id");
            for (String permission : List.of("goods:price:view", "sales:access")) {
                jdbc.update("DELETE FROM app_role_permissions WHERE role_id=? AND permission_id IN "
                        + "(SELECT id FROM app_permissions WHERE code=?)", userRoleId, permission);
                assertThat(user.request("POST", url, body, true).status()).isEqualTo(403);
                body.put("module", "sales");
            }
            assertThat(jdbc.queryForObject("SELECT count(*) FROM ai_conversations WHERE owner_id=?", Integer.class, owner)).isZero();
            verifyNoInteractions(salesClient, demandGateway);
        }
    }

    @Test
    void operatingAlertsMergeRecoverAndRespectStoreAndPriceAccess() throws Exception {
        grantUserPermission("ai:use");
        grantUserPermission("goods:price:view");
        long owner = createAccount("alerts@example.com", userRoleId);
        long account = queueAccount(owner, "alert-store");
        long other = queueAccount(owner, "elsewhere");
        String root = "/manyibao-accounts/" + account + "/ai/alerts/";
        for (int i = 1; i <= 5; i++) {
            String day = "2026-03-0" + i;
            salesSample(owner, account, day, day, i, i == 5 ? 170 : 100);
            demandSample(owner, account, day, day, 1, i == 5 ? 9876 : 1234);
        }
        salesSample(owner, account, "2026-03-05", "2026-03-05", 0, 999);
        salesSample(owner, account, "2026-03-02", "2026-03-04", 8, 888);
        try (Browser member = new Browser()) {
            member.login("alerts@example.com");
            var first = member.request("POST", root + "scan", null, true);
            assertThat(first.status()).as(first.raw()).isEqualTo(200);
            var sale = first.body().get(0).path("alerts").get(0);
            assertThat(sale.path("evidence").path("baseline").asString()).isEqualTo("100");
            assertThat(sale.path("evidence").path("current").path("value").asString()).isEqualTo("170");
            var id = sale.path("id").asString();
            var price = first.body().get(2).path("alerts").get(0);
            assertThat(price.path("evidence").path("current").path("value").asString()).isEqualTo("9876");
            assertThat(jdbc.queryForObject("SELECT evidence::text FROM ai_operating_alerts WHERE module='demand' AND owner_id=?",
                    String.class, owner)).doesNotContain("\"9876\"", "\"1234\"");
            String explain = root + price.path("id").asString() + "/explain?version=0";
            var result = member.request("POST", explain, null, true);
            assertThat(result.status()).isEqualTo(200);
            assertThat(result.raw()).contains("标准进价").doesNotContain("9876", "1234", "secret-supplier");
            assertThat(member.request("POST", root + "scan", null, true).body()).isEqualTo(first.body());
            String feedback = id + "/feedback?version=0&dismiss=true";
            assertThat(member.request("POST", "/manyibao-accounts/" + other + "/ai/alerts/" + feedback,
                    null, true).status()).isEqualTo(404);
            assertThat(member.request("POST", root + feedback, null, true).status()).isEqualTo(204);
            assertThat(member.request("POST", root + feedback, null, true).status()).isEqualTo(409);
            assertThat(member.request("POST", root + "scan", null, true).raw()).contains("DISMISSED");
            assertThat(member.request("POST", root + id + "/feedback?version=1&dismiss=false", null, true).status()).isEqualTo(204);
            salesSample(owner, account, "2026-03-06", "2026-03-06", 6, 100);
            var recovered = member.request("POST", root + "scan", null, true).body().get(0).path("alerts").get(0);
            assertThat(recovered.path("state").asString()).isEqualTo("RECOVERED");
            assertThat(recovered.path("id").asString()).isEqualTo(id);
            salesSample(owner, account, "2026-03-07", "2026-03-07", 7, 30);
            var reopened = member.request("POST", root + "scan", null, true).body().get(0).path("alerts").get(0);
            assertThat(reopened.path("direction").asString()).isEqualTo("LOW");
            assertThat(reopened.path("firstDay").asString()).isEqualTo("2026-03-07");
            jdbc.update("DELETE FROM sales_records WHERE account_id=? AND end_date='2026-03-07'", account);
            assertThat(member.request("POST", root + "scan", null, true).body().get(0).path("alerts").get(0)
                    .path("fresh").asBoolean()).isFalse();
            jdbc.update("DELETE FROM app_role_permissions WHERE role_id=? AND permission_id IN "
                    + "(SELECT id FROM app_permissions WHERE code='goods:price:view')", userRoleId);
            assertThat(member.request("POST", root + "scan", null, true).raw()).doesNotContain("标准进价", "9876");
            assertThat(member.request("POST", root + price.path("id").asString() + "/explain?version=0",
                    null, true).status()).isEqualTo(403);
        }
    }

    @Test
    void demandAnalysisScopesSnapshotsAndKeepsPricesOutOfHistoryAndStreamStart() throws Exception {
        grantUserPermission("ai:use");
        grantUserPermission("goods:price:view");
        long owner = createAccount("demand-ai@example.com", userRoleId);
        long account = businessAccounts.create(owner, "store-a", businessCipher.encrypt(owner, "store-a", "secret"), "").id();
        long other = businessAccounts.create(owner, "store-b", businessCipher.encrypt(owner, "store-b", "secret"), "").id();
        jdbc.update("INSERT INTO catalog_materials(code,name,standard_unit,unit_price) VALUES('ai-dm','鸡肉','千克',85.75)");
        demandSample(owner, account, "2026-03-01", "2026-03-02", 2, 90);
        demandSample(owner, account, "2026-03-03", "2026-03-03", 1, 999);
        demandSample(owner, other, "2026-03-02", "2026-03-03", 1, 998);
        demandSample(owner, account, "2026-03-03", "2026-03-04", 1, 997);
        long id = demandSample(owner, account, "2026-03-04", "2026-03-05", 4, 216);
        String root = "/manyibao-accounts/" + account;
        String path = "/demand/records/" + id + "/analysis";
        String url = root + path + "?version=0";
        try (Browser member = new Browser()) {
            member.login("demand-ai@example.com");
            assertThat(member.request("POST", "/manyibao-accounts/" + other + path + "?version=0", null, true).status()).isEqualTo(404);
            assertThat(member.request("POST", root + path + "?version=1", null, true).status()).isEqualTo(409);
            var first = member.request("POST", url, null, true);
            assertThat(first.status()).isEqualTo(200);
            assertThat(first.raw()).contains("2026-03-01 至 2026-03-02", "采购量变化 +2", "本店基期 45，本期 54",
                    "进价变化 +9（20%）", "共享参考价 85.75").doesNotContain("secret-supplier", "secret-id");
            String conversation = first.body().path("conversationId").asString();
            String history = root + "/ai/demand/conversations/" + conversation;
            assertThat(member.request("GET", history, null, false).raw()).contains("采购量变化")
                    .doesNotContain("amountReview", "进价变化", "85.75", "secret-supplier");
            try (var body = member.analysisStream(root + path + "/stream?version=0").body()) {
                String events = new String(body.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                assertThat(events).containsSubsequence("event:start", "采购量变化", "event:done", "85.75");
                assertThat(events.substring(0, events.indexOf("event:done"))).doesNotContain("amountReview", "进价变化", "85.75");
            }
            jdbc.update("DELETE FROM app_role_permissions WHERE role_id=? AND permission_id IN "
                    + "(SELECT id FROM app_permissions WHERE code='goods:price:view')", userRoleId);
            String follow = url + "&conversationId=" + conversation;
            var restricted = member.request("POST", follow, null, true);
            assertThat(restricted.status()).isEqualTo(200);
            assertThat(restricted.raw()).contains("采购量变化").doesNotContain("amountReview", "进价变化", "85.75");
            demandSample(owner, account, "2026-03-02", "2026-03-03", 3, 150);
            assertThat(member.request("POST", follow, null, true).status()).isEqualTo(409);
            jdbc.update("DELETE FROM demand_records WHERE id=?", id);
            assertThat(member.request("GET", history, null, false).status()).isEqualTo(404);
            verifyNoInteractions(demandGateway);
        }
    }

    @Test
    void scrapAnalysisSeparatesPricesAndChecksSalesAccessOnHistory() throws Exception {
        grantUserPermission("ai:use");
        grantUserPermission("goods:price:view");
        long owner = createAccount("scrap-ai@example.com", userRoleId);
        long account = businessAccounts.create(owner, "scrap-ai", businessCipher.encrypt(owner, "scrap-ai", "secret"), "").id();
        long other = businessAccounts.create(owner, "elsewhere", businessCipher.encrypt(owner, "elsewhere", "secret"), "").id();
        String snapshot = """
                {"billCount":1,"lineCount":1,"cachedCount":1,"fetchedCount":0,"goods":[],"sources":[
                  {"previouslyCached":true,"fetchedAt":"2026-03-02T12:00:00Z",
                   "info":{"id":"11","billDate":"2026-03-01","status":"approved","reason":"private-reason"},
                   "lines":[{"id":"22","materialId":"33","code":"scrap-ai-m","name":"鸡肉","unit":"克",
                             "quantity":"6","price":"7.25","amount":null}]}]}
                """;
        long id = jdbc.queryForObject("""
                INSERT INTO scrap_records(owner_id,account_id,name,start_date,end_date,order_count,line_count,snapshot)
                VALUES(?,?,'报废','2026-03-01','2026-03-01',1,1,?::jsonb) RETURNING id
                """, Long.class, owner, account, snapshot);
        jdbc.update("INSERT INTO catalog_products(code,name) VALUES('private-code','鸡堡')");
        jdbc.update("INSERT INTO catalog_materials(code,name,standard_unit) VALUES('scrap-ai-m','鸡肉','克')");
        jdbc.update("INSERT INTO catalog_recipe_lines(product_code,material_code,quantity) VALUES('private-code','scrap-ai-m',2)");
        salesSample(owner, other, "2026-03-01", "2026-03-01", 4, 500);
        salesSample(owner, account, "2026-03-01", "2026-03-02", 2, 300);
        String root = "/manyibao-accounts/" + account;
        String url = root + "/scrap/records/" + id + "/analysis?version=0";
        try (Browser member = new Browser()) {
            member.login("scrap-ai@example.com");
            assertThat(member.request("POST", url.replace("version=0", "version=1"), null, true).status()).isEqualTo(409);
            assertThat(member.request("POST", url, null, true).raw()).contains("缺少同店同起止日");
            salesSample(owner, account, "2026-03-01", "2026-03-01", 0, 600);
            salesSample(owner, account, "2026-03-01", "2026-03-01", 1, 2);
            var report = member.request("POST", url, null, true);
            assertThat(report.status()).isEqualTo(200);
            try (var body = member.analysisStream(url.replace("/analysis?", "/analysis/stream?")).body()) {
                String events = new String(body.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                assertThat(events).containsSubsequence("event:start", "报废率 150%", "event:done", "43.5 元");
                assertThat(events.substring(0, events.indexOf("event:done"))).doesNotContain("amountReview", "43.5", "7.25");
            }
            assertThat(report.raw()).contains("报废率 150%", "异常高值", "43.5 元").doesNotContain("private-reason");
            String conversation = report.body().path("conversationId").asString();
            String history = root + "/ai/scrap/conversations/" + conversation;
            assertThat(member.request("GET", history, null, false).raw()).contains("150%")
                    .doesNotContain("amountReview", "7.25", "43.5");
            jdbc.update("DELETE FROM app_role_permissions WHERE role_id=? AND permission_id IN "
                    + "(SELECT id FROM app_permissions WHERE code IN ('goods:price:view','sales:access'))", userRoleId);
            assertThat(member.request("GET", history, null, false).status()).isEqualTo(403);
            assertThat(member.request("POST", url + "&conversationId=" + conversation, null, true).status()).isEqualTo(409);
            assertThat(member.request("POST", url, null, true).raw()).contains("无销售权限").doesNotContain("150%", "43.5", "amountReview");
            jdbc.update("DELETE FROM scrap_records WHERE id=?", id);
            assertThat(member.request("GET", history, null, false).status()).isEqualTo(404);
            verifyNoInteractions(salesClient);
        }
    }

    private String salesSample(long owner, long account, String start, String end, int order, int quantity) {
        return salesSample(owner, account, start, end, order, quantity, "private-code");
    }

    private String salesSample(long owner, long account, String start, String end, int order, int quantity, String code) {
        String id = UUID.randomUUID().toString();
        String raw = """
                {"status":0,"data":{"columns":[{"id":"item_num"},{"id":"item_name"},{"id":"item_count"}],
                "rows":[{"item_num":"%s","item_name":"鸡堡","item_count":%d}]}}
                """.formatted(code, quantity);
        jdbc.update("""
                INSERT INTO sales_records(id,owner_id,account_id,start_date,end_date,fetched_at,line_count,name,raw_response_json)
                VALUES(?,?,?,?::date,?::date,now() + ? * interval '1 day',1,'私人备注',?)
                """, id, owner, account, start, end, order, raw);
        return id;
    }

    @Test
    void salesAnalysisUsesSelectedAndLatestExactPeriodsAndScopesHistory() throws Exception {
        long owner = createAccount("sales-ai@example.com", userRoleId);
        long account = businessAccounts.create(owner, "store-a", businessCipher.encrypt(owner, "store-a", "secret"), "").id();
        long other = businessAccounts.create(owner, "store-b", businessCipher.encrypt(owner, "store-b", "secret"), "").id();
        String id = salesSample(owner, account, "2026-03-01", "2026-03-02", 0, 12);
        salesSample(owner, account, "2026-03-01", "2026-03-02", 1, 500);
        salesSample(owner, account, "2026-02-27", "2026-02-28", 0, 501);
        salesSample(owner, account, "2026-02-27", "2026-02-28", 1, 8);
        salesSample(owner, account, "2026-02-28", "2026-03-01", 2, 502);
        salesSample(owner, other, "2026-02-27", "2026-02-28", 3, 503);
        String root = "/manyibao-accounts/" + account;
        String path = root + "/sales/" + id + "/analysis?version=0";
        try (Browser member = new Browser()) {
            member.login("sales-ai@example.com");
            assertThat(member.request("POST", path, null, true).status()).isEqualTo(403);
        }
        grantUserPermission("ai:use");
        try (Browser member = new Browser()) {
            member.login("sales-ai@example.com");
            assertThat(member.request("POST", "/manyibao-accounts/" + other + "/sales/" + id +
                    "/analysis?version=0", null, true).status()).isEqualTo(404);
            assertThat(member.request("POST", path.replace("version=0", "version=1"), null, true).status()).isEqualTo(409);
            var response = member.request("POST", path, null, true);
            assertThat(response.status()).isEqualTo(200);
            var facts = response.body().path("facts");
            assertThat(facts.path("details").toString()).contains("增长率 +50%", "贡献 +4", "2026-02-27")
                    .doesNotContain("private-code", "私人备注", "503");
            assertThat(facts.path("metrics").get(5).path("value").asInt()).isEqualTo(2);
            assertThat(facts.path("metrics").get(6).path("value").asInt()).isEqualTo(1);
            String conversation = response.body().path("conversationId").asString();
            String history = root + "/ai/sales/conversations/" + conversation;
            assertThat(member.request("GET", history, null, false).status()).isEqualTo(200);
            String follow = path + "&conversationId=" + conversation;
            assertThat(member.request("POST", follow, null, true).status()).isEqualTo(200);
            salesSample(owner, account, "2026-02-27", "2026-02-28", 4, 0);
            assertThat(member.request("POST", follow, null, true).status()).isEqualTo(409);
            jdbc.update("DELETE FROM sales_records WHERE id=?", id);
            assertThat(member.request("GET", history, null, false).status()).isEqualTo(404);
            verifyNoInteractions(salesClient);
        }
    }

    @Test
    void salesRecordsPersistOriginalJsonRecalculateRecipesAndStayAccountScoped() throws Exception {
        createAccount("sales-owner@example.com",userRoleId);createAccount("sales-other@example.com",userRoleId);
        String product="SALE-P-"+UUID.randomUUID(),material="SALE-M-"+UUID.randomUUID();
        jdbc.update("INSERT INTO catalog_products(code,name) VALUES(?,?)",product,"测试菜品");
        jdbc.update("INSERT INTO catalog_materials(code,name,standard_unit) VALUES(?,?,?)",material,"测试原料","克");
        jdbc.update("INSERT INTO catalog_recipe_lines(product_code,material_code,quantity) VALUES(?,?,1.5)",product,material);
        String added="000"+UUID.randomUUID(),tagged="SALE-T-"+UUID.randomUUID();
        jdbc.update("INSERT INTO catalog_products(code,name,status) VALUES(?,?,?)",tagged,"已有礼品名称","_礼品");
        String raw=" {\"status\":0,\"opaque\":\"keep-original\",\"data\":{\"columns\":[{\"id\":\"item_num\"},{\"id\":\"item_name\"},{\"id\":\"item_count\"}],\"rows\":[{\"item_num\":\""+product+"\",\"item_name\":\"销售菜品\",\"item_count\":2},{\"item_num\":\""+added+"\",\"item_name\":\"自动补充商品\",\"item_count\":1},{\"item_num\":\""+added+"\",\"item_name\":\"同编码其他名称\",\"item_count\":-0.5},{\"item_num\":\""+tagged+"\",\"item_name\":\"销售中的礼品名称\",\"item_count\":3}]}} ";
        when(salesClient.sales(any(),anyString(),any(),any())).thenReturn(new com.wallace.whocool.vo.SalesModels.Report(LocalDate.of(2026,10,1),LocalDate.of(2026,10,29),java.time.OffsetDateTime.now(),List.of(),raw));
        try(Browser owner=new Browser();Browser other=new Browser();Browser guest=new Browser()) {
            owner.login("sales-owner@example.com");other.login("sales-other@example.com");
            long account=owner.request("POST","/manyibao-accounts",Map.of("username","sales-store","password","private-password","remark",""),true).body().path("id").asLong();
            long second=owner.request("POST","/manyibao-accounts",Map.of("username","sales-second","password","private-password","remark",""),true).body().path("id").asLong();
            String base="/manyibao-accounts/"+account+"/sales";
            var body=Map.of("startDate","2026-10-01","endDate","2026-10-29");
            assertThat(guest.request("GET",base,null,false).status()).isEqualTo(401);
            assertThat(other.request("POST",base+"/query",body,true).status()).isEqualTo(404);
            assertThat(owner.request("POST",base+"/query",body,false).status()).isEqualTo(403);
            assertThat(owner.request("POST",base+"/query",Map.of("startDate","2026-10-30","endDate","2026-10-01"),true).status()).isEqualTo(400);
            verifyNoInteractions(salesClient);
            var result=owner.request("POST",base+"/query",body,true);
            assertThat(result.status()).isEqualTo(200);
            String id=result.body().path("record").path("id").asString();
            String initialName=result.body().path("record").path("name").asString();
            assertThat(initialName).contains("sales-store", "2026-10-01 至 2026-10-29", "销售", id.substring(0,8));
            assertThat(result.body().path("record").path("version").asLong()).isZero();
            String renamePath=base+"/"+id+"/name";
            var renameBody=Map.of("name","  十月销售  ","version",0);
            assertThat(guest.request("PATCH",renamePath,renameBody,true).status()).isEqualTo(401);
            assertThat(owner.request("PATCH",renamePath,renameBody,false).status()).isEqualTo(403);
            assertThat(other.request("PATCH",renamePath,renameBody,true).status()).isEqualTo(404);
            assertThat(owner.request("PATCH","/manyibao-accounts/"+second+"/sales/"+id+"/name",renameBody,true).status()).isEqualTo(404);
            for(String invalid:List.of("   ","a".repeat(121),"bad\nname"))
                assertThat(owner.request("PATCH",renamePath,Map.of("name",invalid,"version",0),true).status()).isEqualTo(400);
            assertThat(owner.request("PATCH",renamePath,Map.of("name","test"),true).status()).isEqualTo(400);
            var renamed=owner.request("PATCH",renamePath,renameBody,true);
            assertThat(renamed.status()).isEqualTo(200);
            assertThat(renamed.body().path("name").asString()).isEqualTo("十月销售");
            assertThat(renamed.body().path("version").asLong()).isEqualTo(1);
            assertThat(owner.request("PATCH",renamePath,renameBody,true).status()).isEqualTo(409);
            assertThat(owner.request("GET",base+"/"+id,null,false).body().path("record").path("name").asString()).isEqualTo("十月销售");
            assertThat(owner.request("GET",base,null,false).body().path("items").get(0).path("name").asString()).isEqualTo("十月销售");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_products WHERE code=?",Integer.class,added)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT name FROM catalog_products WHERE code=?",String.class,added)).isEqualTo("自动补充商品");
            assertThat(jdbc.queryForObject("SELECT status FROM catalog_product_recipes WHERE code=?",String.class,added)).isEqualTo("未记录");
            assertThat(jdbc.queryForObject("SELECT name FROM catalog_products WHERE code=?",String.class,product)).isEqualTo("测试菜品");
            assertThat(jdbc.queryForObject("SELECT name FROM catalog_products WHERE code=?",String.class,tagged)).isEqualTo("已有礼品名称");
            assertThat(jdbc.queryForObject("SELECT status FROM catalog_products WHERE code=?",String.class,tagged)).isEqualTo("_礼品");
            assertThat(result.body().path("usage").path("issues").get(0).path("reason").asString()).isEqualTo("未填写原料配方");

            assertThat(new BigDecimal(result.body().path("usage").path("materials").get(0).path("quantity").asString())).isEqualByComparingTo("3");
            assertThat(result.body().path("rawResponseJson").asString()).isEqualTo(raw);
            assertThat(jdbc.queryForObject("SELECT raw_response_json FROM sales_records WHERE id=?",String.class,id)).isEqualTo(raw);
            var listed=owner.request("GET",base,null,false);
            assertThat(listed.body().path("total").asInt()).isEqualTo(1);
            assertThat(listed.raw()).doesNotContain("rawResponseJson");
            assertThat(other.request("GET",base+"/"+id,null,false).status()).isEqualTo(404);
            assertThat(owner.request("GET","/manyibao-accounts/"+second+"/sales/"+id,null,false).status()).isEqualTo(404);
            jdbc.update("UPDATE catalog_recipe_lines SET quantity=2 WHERE product_code=?",product);
            var reopened=owner.request("GET",base+"/"+id,null,false);
            assertThat(new BigDecimal(reopened.body().path("usage").path("materials").get(0).path("quantity").asString())).isEqualByComparingTo("4");
            assertThat(reopened.body().path("rawResponseJson").asString()).isEqualTo(raw);
            verify(salesClient,times(1)).sales(any(),anyString(),any(),any());
            var otherDates = Map.of("startDate", "2026-10-02", "endDate", "2026-10-29");
            var mismatched = owner.request("POST", base + "/query", otherDates, true);
            assertThat(mismatched.status()).isEqualTo(502);
            assertThat(mismatched.body().path("code").asString()).isEqualTo("SALES_INVALID_DATA");
            assertThat(owner.request("GET", base, null, false).body().path("total").asInt()).isEqualTo(1);
            var again=owner.request("POST",base+"/query",body,true);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_products WHERE code=?",Integer.class,added)).isEqualTo(1);
            assertThat(again.body().path("record").path("name").asString()).isNotEqualTo(initialName);
            assertThat(again.status()).isEqualTo(200);assertThat(again.body().path("record").path("id").asString()).isNotEqualTo(id);
            assertThat(owner.request("GET",base,null,false).body().path("total").asInt()).isEqualTo(2);
            when(salesClient.sales(any(),anyString(),any(),any())).thenReturn(new com.wallace.whocool.vo.SalesModels.Report(LocalDate.of(2026,10,1),LocalDate.of(2026,10,29),java.time.OffsetDateTime.now(),List.of(),"{}"));
            assertThat(owner.request("POST",base+"/query",body,true).status()).isEqualTo(502);
            assertThat(owner.request("GET",base,null,false).body().path("total").asInt()).isEqualTo(2);
            assertThat(owner.request("PUT","/manyibao-accounts/"+account,Map.of("username","changed-sales-store","password","private-password","remark",""),true).status()).isEqualTo(409);
            assertThat(guest.request("DELETE",base+"/"+id,null,true).status()).isEqualTo(401);
            assertThat(owner.request("DELETE",base+"/"+id,null,false).status()).isEqualTo(403);
            assertThat(other.request("DELETE",base+"/"+id,null,true).status()).isEqualTo(404);
            assertThat(owner.request("DELETE","/manyibao-accounts/"+second+"/sales/"+id,null,true).status()).isEqualTo(404);
            assertThat(owner.request("GET",base,null,false).body().path("total").asInt()).isEqualTo(2);
            assertThat(owner.request("DELETE",base+"/"+id,null,true).status()).isEqualTo(204);
            assertThat(owner.request("GET",base+"/"+id,null,false).status()).isEqualTo(404);
            assertThat(owner.request("DELETE",base+"/"+id,null,true).status()).isEqualTo(404);
            assertThat(owner.request("GET",base,null,false).body().path("total").asInt()).isEqualTo(1);
            assertThat(owner.request("GET",base+"/"+again.body().path("record").path("id").asString(),null,false).status()).isEqualTo(200);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_products WHERE code=?",Integer.class,added)).isEqualTo(1);
            assertThat(owner.request("DELETE","/manyibao-accounts/"+account,null,true).status()).isEqualTo(204);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM sales_records WHERE account_id=?",Integer.class,account)).isZero();
        }
    }

    @Test
    void efficiencyUsesOnlyConfirmedOwnedExactPeriodsAndRechecksPermissions() throws Exception {
        long owner = createAccount("efficiency@example.com", userRoleId);
        long other = createAccount("elsewhere-hours@example.com", userRoleId);
        long account = queueAccount(owner, "hours-store");
        long foreign = queueAccount(other, "foreign-store");
        String day = "2026-08-23";
        salesSample(owner, account, day, "2026-08-24", 1, 700);
        salesSample(other, foreign, day, day, 2, 900);
        try (Browser user = new Browser(); Browser stranger = new Browser()) {
            user.login("efficiency@example.com");
            stranger.login("elsewhere-hours@example.com");
            var created = user.uploadHours(WorkHoursFixtures.simple(), "隐私.xlsx", "", true);
            String url = "/work-hours/" + created.body().path("record").path("id").asString() + "/ai/efficiency";
            var body = new java.util.HashMap<String, Object>();
            body.put("version", 0);
            body.put("explain", false);
            body.put("confirmed", false);
            assertThat(user.request("POST", url, body, true).status()).isEqualTo(403);
            grantUserPermission("ai:use");
            assertThat(stranger.request("POST", url, body, true).status()).isEqualTo(404);
            var base = user.request("POST", url, body, true);
            assertThat(base.status()).as(base.raw()).isEqualTo(200);
            assertThat(base.raw()).contains("配对工时 4.75", "不计算人效").doesNotContain("员工甲", "测试部门", "隐私", "001234");
            body.put("accountId", account);
            assertThat(user.request("POST", url, body, true).status()).isEqualTo(400);
            body.put("confirmed", true);
            assertThat(user.request("POST", url, body, true).raw()).contains("没有完整同期");
            body.put("accountId", foreign);
            assertThat(user.request("POST", url, body, true).status()).isEqualTo(404);
            body.put("accountId", account);
            var early = salesSample(owner, account, day, day, 1, 500);
            jdbc.update("UPDATE sales_records SET fetched_at=? WHERE id=?",
                    java.time.OffsetDateTime.parse("2026-08-23T15:59:00Z"), early);
            assertThat(user.request("POST", url, body, true).raw()).contains("不计算人效");
            var source = salesSample(owner, account, day, day, 2, 95);
            body.put("explain", true);
            var result = user.request("POST", url, body, true);
            assertThat(result.raw()).contains(source, "人效 20 件/工时").doesNotContain("鸡堡", "私人备注", "员工甲");
            var date = LocalDate.parse(day);
            var employee = new ScheduleModels.Employee(UUID.randomUUID().toString(), "本人", "前台", "001234567890123456789");
            var night = new ScheduleModels.Shift(UUID.randomUUID().toString(), "夜班", "22:00", "03:00", 15, "green");
            var cell = new ScheduleModels.Cell(employee.id(), date, List.of(night.id()), false, "私密");
            var content = new ScheduleModels.Content(List.of(employee), List.of(night), List.of(cell), "");
            var plan = user.request("POST", "/schedules", new ScheduleModels.Create("私密", date, date, content), true);
            String id = plan.body().path("record").path("id").asString();
            body.put("scheduleId", id);
            body.put("scheduleVersion", 0);
            body.put("explain", false);
            assertThat(user.request("POST", url, body, true).status()).isEqualTo(409);
            var save = new ScheduleModels.Save("私密", 0L, "PUBLISHED", content);
            assertThat(user.request("PUT", "/schedules/" + id, save, true).status()).isEqualTo(200);
            body.put("scheduleVersion", 1);
            assertThat(user.request("POST", url, body, true).raw()).contains("同期计划 4.75", "已配对出勤人日")
                    .doesNotContain("私密", "本人", "001234", "前台");
            for (var permission : List.of("schedules:access", "sales:access")) {
                jdbc.update("DELETE FROM app_role_permissions WHERE role_id=? AND permission_id IN "
                        + "(SELECT id FROM app_permissions WHERE code=?)", userRoleId, permission);
                assertThat(user.request("POST", url, body, true).status()).isEqualTo(403);
                body.remove("scheduleId");
                body.remove("scheduleVersion");
            }
            body.remove("accountId");
            assertThat(user.request("POST", url, body, true).status()).isEqualTo(200);
            body.put("version", 1);
            assertThat(user.request("POST", url, body, true).status()).isEqualTo(409);
        }
    }

    @Test
    void workHoursUploadCalculatesAndPersistsPrivateRecordsWithVersionedRenameAndDelete() throws Exception {
        long ownerId = createAccount("hours-owner@example.com", userRoleId);
        createAccount("hours-other@example.com", userRoleId);
        byte[] workbook = WorkHoursFixtures.simple();
        try (Browser owner = new Browser(); Browser other = new Browser(); Browser admin = new Browser(); Browser guest = new Browser()) {
            owner.login("hours-owner@example.com"); other.login("hours-other@example.com"); admin.login("admin");
            assertThat(guest.request("GET", "/work-hours", null, false).status()).isEqualTo(401);
            assertThat(owner.uploadHours(workbook, "考勤.xlsx", "", false).status()).isEqualTo(403);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM work_hours_records", Integer.class)).isZero();
            String namePrefix = "店".repeat(69) + Character.toString(0x1F3EA);
            String filename = namePrefix + "门店考勤.xlsx";
            var created = owner.uploadHours(workbook, filename, "2026-08-24,2026-08-25,2026-08-24", true);
            assertThat(created.status()).isEqualTo(201);
            var record = created.body().path("record");
            String id = record.path("id").asString();
            assertThat(record.path("sourceFilename").asString()).isEqualTo(filename);
            assertThat(record.path("name").asString()).isEqualTo(namePrefix + " 工时 · " + id.substring(0, 8));
            assertThat(record.path("totalHours").asDouble()).isEqualTo(4.5);
            assertThat(record.path("nightHours").asDouble()).isEqualTo(2.5);
            assertThat(record.path("tripleHours").asDouble()).isEqualTo(2.5);
            assertThat(record.path("subsidyDays").asInt()).isEqualTo(1);
            assertThat(created.body().path("calculation").path("tripleDates").size()).isEqualTo(2);
            assertThat(jdbc.queryForObject("SELECT source_file FROM work_hours_records WHERE id=?", byte[].class, id)).isEqualTo(workbook);
            var reopened = owner.request("GET", "/work-hours/" + id, null, false);
            assertThat(reopened.body().path("calculation")).isEqualTo(created.body().path("calculation"));
            assertThat(reopened.body().path("record").path("name").asString()).isEqualTo(record.path("name").asString());
            for (var stranger : List.of(other, admin)) {
                assertThat(stranger.request("GET", "/work-hours/" + id, null, false).status()).isEqualTo(404);
                assertThat(stranger.request("GET", "/work-hours", null, false).body().path("total").asInt()).isZero();
                assertThat(stranger.request("PATCH", "/work-hours/" + id + "/name", Map.of("name", "别人的工时", "version", 0), true).status()).isEqualTo(404);
                assertThat(stranger.request("DELETE", "/work-hours/" + id + "?version=0", null, true).status()).isEqualTo(404);
            }
            var employee = reopened.body().path("calculation").path("employees").get(0).path("employee");
            var rate = Map.of("employee", employee, "rate", "20.25");
            var rateBody = Map.of("version", 0, "hourlyRates", List.of(rate));
            assertThat(owner.request("PUT", "/work-hours/" + id + "/hourly-rates", rateBody, false).status()).isEqualTo(403);
            for (var stranger : List.of(other, admin))
                assertThat(stranger.request("PUT", "/work-hours/" + id + "/hourly-rates", rateBody, true).status()).isEqualTo(404);
            var savedRates = owner.request("PUT", "/work-hours/" + id + "/hourly-rates", rateBody, true);
            assertThat(savedRates.status()).isEqualTo(200);
            assertThat(savedRates.body().path("hourlyRatesVersion").asLong()).isEqualTo(1);
            assertThat(savedRates.body().path("hourlyRates").get(0).path("rate").asString()).isEqualTo("20.25");
            assertThat(owner.request("GET", "/work-hours/" + id, null, false).body().path("hourlyRates")).isEqualTo(savedRates.body().path("hourlyRates"));
            assertThat(owner.request("PUT", "/work-hours/" + id + "/hourly-rates", rateBody, true).status()).isEqualTo(409);
            for (String invalidRate : List.of("-1", "1.001", "1000001", "NaN"))
                assertThat(owner.request("PUT", "/work-hours/" + id + "/hourly-rates", Map.of("version", 1, "hourlyRates", List.of(Map.of("employee", employee, "rate", invalidRate))), true).status()).isEqualTo(400);
            assertThat(owner.request("PUT", "/work-hours/" + id + "/hourly-rates", Map.of("version", 1, "hourlyRates", List.of(rate, rate)), true).status()).isEqualTo(400);
            assertThat(owner.request("PUT", "/work-hours/" + id + "/hourly-rates", Map.of("version", 1, "hourlyRates", List.of(Map.of("employee", Map.of("name", "其他人", "userId", "unknown", "department", ""), "rate", "20"))), true).status()).isEqualTo(400);
            var zeroRate = owner.request("PUT", "/work-hours/" + id + "/hourly-rates", Map.of("version", 1, "hourlyRates", List.of(Map.of("employee", employee, "rate", "0"))), true);
            assertThat(zeroRate.status()).isEqualTo(200);
            assertThat(zeroRate.body().path("hourlyRates").get(0).path("rate").asString()).isEqualTo("0");
            assertThat(owner.request("PUT", "/work-hours/" + id + "/hourly-rates", Map.of("version", 2, "hourlyRates", List.of()), true).status()).isEqualTo(200);
            assertThat(owner.request("GET", "/work-hours/" + id, null, false).body().path("hourlyRates")).isEmpty();
            var managerBody = Map.of("version", 3, "hourlyRates", List.of(Map.of("employee", employee, "rate", "", "manager", true)));
            var managerRates = owner.request("PUT", "/work-hours/" + id + "/hourly-rates", managerBody, true);
            assertThat(managerRates.status()).isEqualTo(200);
            assertThat(managerRates.body().path("hourlyRates").get(0).path("manager").asBoolean()).isTrue();
            assertThat(owner.request("GET", "/work-hours/" + id, null, false).body().path("hourlyRates").get(0).path("manager").asBoolean()).isTrue();
            assertThat(owner.request("PUT", "/work-hours/" + id + "/hourly-rates", managerBody, true).status()).isEqualTo(409);
            assertThat(owner.request("PUT", "/work-hours/" + id + "/hourly-rates", Map.of("version", 4, "hourlyRates", List.of(Map.of("employee", employee, "rate", "", "manager", false))), true).status()).isEqualTo(400);
            assertThat(owner.request("PUT", "/work-hours/" + id + "/hourly-rates", Map.of("version", 4, "hourlyRates", List.of()), true).status()).isEqualTo(200);
            assertThat(reopened.body().path("subsidyStandard").asString()).isEqualTo("3");
            var subsidy = owner.request("PUT", "/work-hours/" + id + "/hourly-rates", Map.of("version", 5, "hourlyRates", List.of(), "subsidyStandard", "5.25"), true);
            assertThat(subsidy.status()).isEqualTo(200);
            assertThat(subsidy.body().path("subsidyStandard").asString()).isEqualTo("5.25");
            assertThat(owner.request("GET", "/work-hours/" + id, null, false).body().path("subsidyStandard").asString()).isEqualTo("5.25");
            for (String invalidStandard : List.of("-1", "", "1.001", "1000001", "NaN"))
                assertThat(owner.request("PUT", "/work-hours/" + id + "/hourly-rates", Map.of("version", 6, "hourlyRates", List.of(), "subsidyStandard", invalidStandard), true).status()).isEqualTo(400);
            assertThat(owner.request("PUT", "/work-hours/" + id + "/hourly-rates", Map.of("version", 6, "hourlyRates", List.of()), true).body().path("subsidyStandard").asString()).isEqualTo("5.25");
            assertThat(owner.request("PUT", "/work-hours/" + id + "/hourly-rates", Map.of("version", 7, "hourlyRates", List.of(), "subsidyStandard", "0"), true).status()).isEqualTo(200);
            var renamed = owner.request("PATCH", "/work-hours/" + id + "/name", Map.of("name", " 八月门店工时 ", "version", 0), true);
            assertThat(renamed.status()).isEqualTo(200);
            assertThat(renamed.body().path("name").asString()).isEqualTo("八月门店工时");
            assertThat(renamed.body().path("version").asLong()).isEqualTo(1);
            assertThat(owner.request("PATCH", "/work-hours/" + id + "/name", Map.of("name", "过期名称", "version", 0), true).status()).isEqualTo(409);
            assertThat(owner.request("DELETE", "/work-hours/" + id + "?version=0", null, true).status()).isEqualTo(409);
            assertThat(owner.request("PATCH", "/work-hours/" + id + "/name", Map.of("name", " ", "version", 1), true).status()).isEqualTo(400);
            assertThat(owner.request("GET", "/work-hours?page=0", null, false).status()).isEqualTo(400);
            assertThat(owner.request("GET", "/work-hours", null, false).raw()).doesNotContain("calculation", "punches", "\"sourceFile\":");
            assertThat(owner.request("DELETE", "/work-hours/" + id + "?version=1", null, true).status()).isEqualTo(204);
            assertThat(owner.request("GET", "/work-hours/" + id, null, false).status()).isEqualTo(404);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM work_hours_records WHERE owner_id=?", Integer.class, ownerId)).isZero();
        }
    }

    @Test
    void invalidWorkHoursUploadsNeverPersistPartialResultsAndRecordsPaginateIndependently() throws Exception {
        long ownerId = createAccount("hours-validation@example.com", userRoleId);
        try (Browser owner = new Browser()) {
            owner.login("hours-validation@example.com");
            byte[] workbook = WorkHoursFixtures.simple();
            assertThat(owner.uploadHours(workbook, "旧格式.xls", "", true).status()).isEqualTo(400);
            assertThat(owner.uploadHours(workbook, "考勤.xlsx", "2026-02-30", true).status()).isEqualTo(400);
            assertThat(owner.uploadHours(workbook, "考勤.xlsx", ",,,", true).status()).isEqualTo(400);
            assertThat(owner.uploadHours(workbook, "考勤.xlsx", "0000-08-24", true).status()).isEqualTo(400);
            assertThat(owner.uploadHours(new byte[] {1, 2, 3}, "损坏.xlsx", "", true).status()).isEqualTo(400);
            byte[] invalid = WorkHoursFixtures.workbook(WorkHoursFixtures.HEADER
                    + WorkHoursFixtures.row(4, "正常", "01", "2026-08-01", "2026-08-01 08:00")
                    + WorkHoursFixtures.row(5, "错误", "02", "2026-08-01", "bad-time"), false, "原始记录", null);
            var error = owner.uploadHours(invalid, "错误.xlsx", "", true);
            assertThat(error.status()).isEqualTo(400);
            assertThat(error.body().path("message").asString()).contains("第 5 行");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM work_hours_records", Integer.class)).isZero();
            for (int n = 0; n < 11; n++) assertThat(owner.uploadHours(workbook, "考勤.xlsx", "", true).status()).isEqualTo(201);
            var first = owner.request("GET", "/work-hours", null, false).body();
            var second = owner.request("GET", "/work-hours?page=2", null, false).body();
            assertThat(first.path("items").size()).isEqualTo(10);
            assertThat(first.path("total").asInt()).isEqualTo(11);
            assertThat(second.path("items").size()).isEqualTo(1);
            assertThat(first.path("items").get(0).path("id")).isNotEqualTo(second.path("items").get(0).path("id"));
            jdbc.update("DELETE FROM app_users WHERE id=?", ownerId);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM work_hours_records", Integer.class)).isZero();
        }
    }

    @Test
    void schedulePreviewRequiresBothPermissionsAndNeverPublishes() throws Exception {
        createAccount("plan.owner@example.com", userRoleId);
        createAccount("plan.other@example.com", userRoleId);
        var date = LocalDate.of(2026, 11, 2);
        var employee = new ScheduleModels.Employee(UUID.randomUUID().toString(), "员工甲", "前台", "01");
        var shift = new ScheduleModels.Shift(UUID.randomUUID().toString(), "早班", "08:00", "16:00", 60, "green");
        var content = new ScheduleModels.Content(List.of(employee), List.of(shift), List.of(), "私人备注");
        try (Browser owner = new Browser(); Browser other = new Browser()) {
            owner.login("plan.owner@example.com");
            other.login("plan.other@example.com");
            var created = owner.request("POST", "/schedules", new ScheduleModels.Create("试排", date, date, content), true);
            assertThat(created.status()).as(created.raw()).isEqualTo(201);
            String root = "/schedules/" + created.body().path("record").path("id").asString();
            var request = Map.of("version", 0, "date", date, "explain", false, "restMinutes", 600, "needs", List.of(
                    Map.of("position", "前台", "shiftId", shift.id(), "count", 2, "available", List.of(employee.id()))));
            String path = root + "/ai/plan";
            assertThat(owner.request("POST", path, request, true).status()).isEqualTo(403);
            grantUserPermission("ai:use");
            assertThat(other.request("POST", path, request, true).status()).isEqualTo(404);
            var result = owner.request("POST", path, request, true);
            assertThat(result.status()).as(result.raw()).isEqualTo(200);
            assertThat(result.body().path("draft").path("additions").size()).isOne();
            assertThat(result.raw()).doesNotContain("私人备注", "员工甲");
            var saved = owner.request("GET", root, null, false);
            assertThat(saved.body().path("content").path("cells").size()).isZero();
            assertThat(saved.body().path("record").path("version").asLong()).isZero();
            var save = new ScheduleModels.Save("试排", 0L, "DRAFT", content);
            assertThat(owner.request("PUT", root, save, true).status()).isEqualTo(200);
            assertThat(owner.request("POST", path, request, true).status()).isEqualTo(409);
        }
    }

    @Test
    void schedulesPersistPrivateVersionedPlansAndPublishedPlansMustBeRetractedBeforeEditing() throws Exception {
        long ownerId = createAccount("schedule.owner@example.com", userRoleId);
        createAccount("schedule.stranger@example.com", userRoleId);
        var start = LocalDate.of(2026, 11, 2);
        try (Browser owner = new Browser(); Browser stranger = new Browser(); Browser guest = new Browser()) {
            assertThat(guest.request("GET", "/schedules", null, false).status()).isEqualTo(401);
            owner.login("schedule.owner@example.com"); stranger.login("schedule.stranger@example.com");
            var body = new ScheduleModels.Create("  十一月排班  ", start, start.plusDays(6), null);
            assertThat(owner.request("POST", "/schedules", body, false).status()).isEqualTo(403);
            var created = owner.request("POST", "/schedules", body, true);
            assertThat(created.status()).isEqualTo(201);
            String id = created.body().path("record").path("id").asString();
            assertThat(created.body().path("record").path("name").asString()).isEqualTo("十一月排班");
            assertThat(created.body().path("content").path("shifts").size()).isEqualTo(3);
            var employee = new ScheduleModels.Employee(UUID.randomUUID().toString(), "员工甲", "前台", "01");
            var shift = new ScheduleModels.Shift(UUID.randomUUID().toString(), "早班", "08:00", "16:00", 60, "green");
            var content = new ScheduleModels.Content(List.of(employee), List.of(shift), List.of(new ScheduleModels.Cell(employee.id(), start, List.of(shift.id()), false, "负责开店")), "门店安排");
            var draft = new ScheduleModels.Save("十一月排班", 0L, "DRAFT", content);
            assertThat(stranger.request("GET", "/schedules/" + id, null, false).status()).isEqualTo(404);
            assertThat(stranger.request("PUT", "/schedules/" + id, draft, true).status()).isEqualTo(404);
            assertThat(stranger.request("DELETE", "/schedules/" + id + "?version=0", null, true).status()).isEqualTo(404);
            assertThat(stranger.request("GET", "/schedules", null, false).body().path("total").asInt()).isZero();
            var saved = owner.request("PUT", "/schedules/" + id, draft, true);
            assertThat(saved.status()).isEqualTo(200);
            assertThat(saved.body().path("record").path("plannedMinutes").asInt()).isEqualTo(420);
            assertThat(saved.body().path("record").path("assignedDays").asInt()).isEqualTo(1);
            assertThat(owner.request("GET", "/schedules/" + id, null, false).body().path("content").path("cells").get(0).path("note").asString()).isEqualTo("负责开店");
            assertThat(owner.request("PUT", "/schedules/" + id, draft, true).status()).isEqualTo(409);
            assertThat(owner.request("DELETE", "/schedules/" + id + "?version=0", null, true).status()).isEqualTo(409);
            assertThat(owner.request("PUT", "/schedules/" + id, new ScheduleModels.Save("十一月排班", 1L, "PUBLISHED", content), true).status()).isEqualTo(200);
            assertThat(owner.request("PUT", "/schedules/" + id, new ScheduleModels.Save("修改已发布", 2L, "DRAFT", content), true).status()).isEqualTo(409);
            assertThat(owner.request("PUT", "/schedules/" + id, new ScheduleModels.Save("十一月排班", 2L, "DRAFT", content), true).status()).isEqualTo(200);
            assertThat(owner.request("GET", "/schedules?page=0", null, false).status()).isEqualTo(400);
            var listed = owner.request("GET", "/schedules", null, false);
            assertThat(listed.raw()).doesNotContain("负责开店", "员工甲", "content_json");
            assertThat(owner.request("DELETE", "/schedules/" + id + "?version=3", null, true).status()).isEqualTo(204);
            assertThat(owner.request("GET", "/schedules/" + id, null, false).status()).isEqualTo(404);
            assertThat(owner.request("POST", "/schedules", body, true).status()).isEqualTo(201);
            jdbc.update("DELETE FROM app_users WHERE id=?", ownerId);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM staff_schedules", Integer.class)).isZero();
        }
    }

    @Test
    void schedulesRejectCrossMidnightConflictsAndInvalidReferencesWithoutSavingPartialChanges() throws Exception {
        createAccount("schedule.rules@example.com", userRoleId);
        var start = LocalDate.of(2026, 11, 2);
        try (Browser owner = new Browser()) {
            owner.login("schedule.rules@example.com");
            var created = owner.request("POST", "/schedules", new ScheduleModels.Create("排班校验", start, start.plusDays(6), null), true);
            String id = created.body().path("record").path("id").asString();
            var employee = new ScheduleModels.Employee(UUID.randomUUID().toString(), "员工甲", "", "");
            var night = new ScheduleModels.Shift(UUID.randomUUID().toString(), "夜班", "22:00", "09:00", 60, "purple");
            var day = new ScheduleModels.Shift(UUID.randomUUID().toString(), "早班", "08:00", "16:00", 60, "green");
            var content = new ScheduleModels.Content(List.of(employee), List.of(night, day), List.of(
                    new ScheduleModels.Cell(employee.id(), start, List.of(night.id()), false, ""),
                    new ScheduleModels.Cell(employee.id(), start.plusDays(1), List.of(day.id()), false, "")), "");
            var conflict = owner.request("PUT", "/schedules/" + id, new ScheduleModels.Save("排班校验", 0L, "DRAFT", content), true);
            assertThat(conflict.status()).isEqualTo(400);
            assertThat(conflict.body().path("message").asString()).contains("时间重叠");
            var reopened = owner.request("GET", "/schedules/" + id, null, false);
            assertThat(reopened.body().path("record").path("version").asLong()).isZero();
            assertThat(reopened.body().path("content").path("cells").size()).isZero();
            var empty = JSON.readValue(reopened.body().path("content").toString(), ScheduleModels.Content.class);
            assertThat(owner.request("PUT", "/schedules/" + id, new ScheduleModels.Save("排班校验", 0L, "PUBLISHED", empty), true).status()).isEqualTo(400);
            assertThat(owner.request("PUT", "/schedules/" + id, Map.of("name", "排班校验", "version", -1, "status", "DRAFT", "content", empty), true).status()).isEqualTo(400);
            assertThat(owner.request("POST", "/schedules", new ScheduleModels.Create("周期过长", start, start.plusDays(93), null), true).status()).isEqualTo(400);
        }
    }

    @Test
    void schedulesPersistDraggedPeriodsAndRejectOverlapsWithoutPartialUpdates() throws Exception {
        createAccount("schedule.timeline@example.com", userRoleId);
        var start = LocalDate.of(2026, 11, 2);
        var employee = new ScheduleModels.Employee(UUID.randomUUID().toString(), "时间轴员工", "前台", "T01");
        var first = new ScheduleModels.Segment(UUID.randomUUID().toString(), 480, 720, 15, "开店", "green", "早间准备");
        var second = new ScheduleModels.Segment(UUID.randomUUID().toString(), 840, 1080, 30, "晚高峰", "blue", "");
        var content = new ScheduleModels.Content(List.of(employee), List.of(), List.of(
                new ScheduleModels.Cell(employee.id(), start, List.of(), false, "", List.of(first, second))), "拖动排班");
        try (Browser owner = new Browser()) {
            owner.login("schedule.timeline@example.com");
            var created = owner.request("POST", "/schedules", new ScheduleModels.Create("自由时段", start, start.plusDays(6), content), true);
            assertThat(created.status()).isEqualTo(201);
            String id = created.body().path("record").path("id").asString();
            assertThat(created.body().path("record").path("plannedMinutes").asInt()).isEqualTo(435);
            var reopened = owner.request("GET", "/schedules/" + id, null, false);
            assertThat(reopened.body().path("content").path("cells").get(0).path("segments").size()).isEqualTo(2);
            assertThat(reopened.body().path("content").path("cells").get(0).path("segments").get(0).path("note").asString()).isEqualTo("早间准备");
            var moved = new ScheduleModels.Segment(second.id(), 660, 900, 30, second.label(), second.color(), "");
            var invalid = new ScheduleModels.Content(content.employees(), content.shifts(), List.of(
                    new ScheduleModels.Cell(employee.id(), start, List.of(), false, "", List.of(first, moved))), "");
            var rejected = owner.request("PUT", "/schedules/" + id, new ScheduleModels.Save("自由时段", 0L, "DRAFT", invalid), true);
            assertThat(rejected.status()).isEqualTo(400);
            assertThat(rejected.body().path("message").asString()).contains("时间重叠");
            var unchanged = owner.request("GET", "/schedules/" + id, null, false);
            assertThat(unchanged.body().path("record").path("version").asLong()).isZero();
            assertThat(unchanged.body().path("content").path("cells").get(0).path("segments").get(1).path("startMinute").asInt()).isEqualTo(840);
            assertThat(owner.request("PUT", "/schedules/" + id, new ScheduleModels.Save("自由时段", 0L, "PUBLISHED", content), true).status()).isEqualTo(200);
            assertThat(owner.request("PUT", "/schedules/" + id, new ScheduleModels.Save("自由时段", 1L, "DRAFT", content), true).status()).isEqualTo(200);
        }
    }

    @Test
    void schedulesCanSaveCopiedPeriodsToAnotherCycleWithoutChangingPublishedSource() throws Exception {
        createAccount("schedule.crosscycle@example.com", userRoleId);
        var start = LocalDate.of(2026, 11, 2);
        var employee = new ScheduleModels.Employee(UUID.randomUUID().toString(), "跨周期员工", "前台", "001");
        var first = new ScheduleModels.Segment(UUID.randomUUID().toString(), 480, 720, 15, "开店", "green", "交接备注");
        var last = new ScheduleModels.Segment(UUID.randomUUID().toString(), 1080, 1260, 30, "收尾", "purple", "");
        var source = new ScheduleModels.Content(List.of(employee), List.of(), List.of(
                new ScheduleModels.Cell(employee.id(), start, List.of(), false, "当天说明", List.of(first, last))), "来源周期");
        try (Browser owner = new Browser()) {
            owner.login("schedule.crosscycle@example.com");
            var created = owner.request("POST", "/schedules", new ScheduleModels.Create("来源周", start, start.plusDays(6), source), true);
            assertThat(created.status()).isEqualTo(201);
            String sourceId = created.body().path("record").path("id").asString();
            var published = owner.request("PUT", "/schedules/" + sourceId, new ScheduleModels.Save("来源周", 0L, "PUBLISHED", source), true);
            assertThat(published.status()).isEqualTo(200);
            var targetEmployee = new ScheduleModels.Employee(UUID.randomUUID().toString(), employee.name(), employee.position(), employee.number());
            var blank = new ScheduleModels.Content(List.of(targetEmployee), List.of(), List.of(), "目标周期");
            var target = owner.request("POST", "/schedules", new ScheduleModels.Create("下周", start.plusDays(7), start.plusDays(13), blank), true);
            String targetId = target.body().path("record").path("id").asString();
            var copied = new ScheduleModels.Content(blank.employees(), List.of(), List.of(new ScheduleModels.Cell(targetEmployee.id(), start.plusDays(9), List.of(), false, "当天说明", List.of(
                    new ScheduleModels.Segment(UUID.randomUUID().toString(), first.startMinute(), first.endMinute(), first.breakMinutes(), first.label(), first.color(), first.note()),
                    new ScheduleModels.Segment(UUID.randomUUID().toString(), last.startMinute(), last.endMinute(), last.breakMinutes(), last.label(), last.color(), last.note())))), blank.note());
            var saved = owner.request("PUT", "/schedules/" + targetId, new ScheduleModels.Save("下周", 0L, "DRAFT", copied), true);
            assertThat(saved.status()).isEqualTo(200);
            assertThat(saved.body().path("record").path("plannedMinutes").asInt()).isEqualTo(375);
            assertThat(owner.request("GET", "/schedules/" + sourceId, null, false).body()).isEqualTo(published.body());
            var reopened = owner.request("GET", "/schedules/" + targetId, null, false).body();
            assertThat(reopened.path("content").path("cells").get(0).path("employeeId").asString()).isEqualTo(targetEmployee.id());
            assertThat(reopened.path("content").path("cells").get(0).path("date").asString()).isEqualTo("2026-11-11");
            assertThat(reopened.path("content").path("cells").get(0).path("segments").get(0).path("note").asString()).isEqualTo("交接备注");
            assertThat(owner.request("PUT", "/schedules/" + targetId, new ScheduleModels.Save("下周", 0L, "DRAFT", blank), true).status()).isEqualTo(409);
            assertThat(owner.request("GET", "/schedules/" + targetId, null, false).body()).isEqualTo(reopened);
        }
    }

    private record Response(int status, JsonNode body, String raw, java.net.http.HttpHeaders headers) { }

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

        Response uploadHours(byte[] file, String filename, String tripleDates, boolean csrf) throws Exception {
            String boundary = "work-hours-test-" + UUID.randomUUID();
            var body = new java.io.ByteArrayOutputStream();
            body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"tripleDates\"\r\n\r\n" + tripleDates
                    + "\r\n--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + filename
                    + "\"\r\nContent-Type: application/vnd.openxmlformats-officedocument.spreadsheetml.sheet\r\n\r\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            body.write(file); body.write(("\r\n--" + boundary + "--\r\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            var builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/work-hours"))
                    .timeout(Duration.ofSeconds(30)).header("Content-Type", "multipart/form-data; boundary=" + boundary);
            if (csrf) {
                var token = request("GET", "/auth/csrf", null, false).body();
                builder.header(token.path("headerName").asString(), token.path("token").asString());
            }
            var result = client.send(builder.POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())).build(), HttpResponse.BodyHandlers.ofString());
            return new Response(result.statusCode(), JSON.readTree(result.body().isBlank() ? "null" : result.body()), result.body(), result.headers());
        }

        Response request(String method, String path, Object body, boolean csrf) throws Exception {
            return request(method, path, body, csrf, false);
        }

        java.io.BufferedReader analysisLines(String path) throws Exception {
            return new java.io.BufferedReader(new java.io.InputStreamReader(analysisStream(path).body(),
                    java.nio.charset.StandardCharsets.UTF_8));
        }

        HttpResponse<java.io.InputStream> analysisStream(String path) throws Exception {
            var csrf = request("GET", "/auth/csrf", null, false).body();
            var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                    .timeout(Duration.ofSeconds(10)).header("Accept", "text/event-stream, application/json")
                    .header(csrf.path("headerName").asString(), csrf.path("token").asString())
                    .POST(HttpRequest.BodyPublishers.noBody()).build();
            return client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        }

        HttpResponse<java.io.InputStream> backgroundEvents() throws Exception {
            var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/background-tasks/events"))
                .timeout(Duration.ofSeconds(mysql() ? 40 : 5)).header("Accept", "text/event-stream").build();
            return client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        }

        Response request(String method, String path, Object body, boolean csrf, boolean background) throws Exception {
            // 既有业务用例使用有效的必填地区；地区校验用例显式传入无效值。
            if ((method.equals("POST") || method.equals("PUT")) && path.matches("/manyibao-accounts(?:/[0-9]+)?")
                    && body instanceof Map<?, ?> values && !values.containsKey("provinceCode")) {
                var withRegion = new java.util.HashMap<Object, Object>(values);
                withRegion.put("provinceCode", "13"); withRegion.put("cityCode", "130900");
                body = withRegion;
            }
            var builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                    .timeout(Duration.ofSeconds(30)).header("Accept", "application/json");
            if (background) builder.header("Prefer", "respond-async");
            if (csrf) {
                var token = request("GET", "/auth/csrf", null, false).body();
                builder.header(token.path("headerName").asString(), token.path("token").asString());
            }
            var publisher = body == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body));
            if (body != null) builder.header("Content-Type", "application/json");
            var response = client.send(builder.method(method, publisher).build(), HttpResponse.BodyHandlers.ofString());
            return new Response(response.statusCode(), JSON.readTree(response.body().isBlank() ? "null" : response.body()), response.body(), response.headers());
        }

        @Override public void close() { client.close(); }
    }
}
