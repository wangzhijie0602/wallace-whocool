package com.wallace.whocool.migration;

import static com.wallace.whocool.migration.MysqlDevCheck.require;

import com.wallace.whocool.entity.ManyibaoProxyBinding;
import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.mapper.ManyibaoProxyMapper;
import com.wallace.whocool.mapper.UserMapper;
import java.net.CookieManager;
import java.net.HttpCookie;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.apache.ibatis.session.SqlSessionFactory;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.session.SessionRepository;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 真实回环 HTTP 联调。只提交本次随机用户、角色和所属样本，不清空开发库。 */
public final class MysqlHttpCheck {
    private final ConfigurableApplicationContext context;
    private final HttpClient client;
    private final String base;
    private final JsonMapper json;
    private final UserMapper users;
    private final AccessMapper access;
    private final TransactionTemplate transactions;
    private final String key = "web-" + UUID.randomUUID();
    private final Set<String> sessionIds = new HashSet<>();
    private JsonNode csrf;
    private int requests;

    private MysqlHttpCheck(ConfigurableApplicationContext context, HttpClient client) {
        this.context = context;
        this.client = client;
        base = "http://127.0.0.1:" + context.getEnvironment().getRequiredProperty("local.server.port");
        json = context.getBean(JsonMapper.class);
        users = context.getBean(UserMapper.class);
        access = context.getBean(AccessMapper.class);
        transactions = context.getBean(TransactionTemplate.class);
    }

    /** 在随机本机端口运行，使用一次性加密密钥，禁止模型、定时清理和管理员初始化。 */
    public static void main(String[] args) throws Exception {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        Map<String, Object> options = Map.of(
                "server.port", 0, "server.servlet.session.cookie.name", "WALLACE_SESSION", "server.servlet.session.cookie.secure", false,
                "spring.session.jdbc.cleanup-cron", "-", "app.analysis.enabled", false,
                "MANYIBAO_ENCRYPTION_KEY", Base64.getEncoder().encodeToString(bytes),
                "app.manyibao.proxy.api-url", "https://dps.kdlapi.com/api/getdps/?secret_id=fixture&signature=unused&num=1&format=json");
        try (var context = MysqlDevApplication.start(true, options);
                var client = HttpClient.newBuilder().proxy(ProxySelector.of(null))
                        .cookieHandler(new CookieManager()).build()) {
            new MysqlHttpCheck(context, client).verify();
        }
    }

    private record Sample(long owner, long role) { }

    private void verify() throws Exception {
        var source = context.getBean(DataSource.class);
        try (var a = source.getConnection(); var b = source.getConnection()) {
            for (var connection : List.of(a, b)) {
                try (var statement = connection.createStatement();
                        var row = statement.executeQuery("""
                                SELECT DATABASE(), @@session.transaction_isolation, @@session.group_concat_max_len,
                                       TIMESTAMPDIFF(SECOND, UTC_TIMESTAMP(), CURRENT_TIMESTAMP())
                                """)) {
                    require(row.next() && "wallace-whocool-dev".equals(row.getString(1))
                            && "READ-COMMITTED".equals(row.getString(2)) && row.getLong(3) == 16777216
                            && row.getLong(4) == 0, "开发库、隔离级别、配方长度及 UTC");
                }
            }
        }
        var config = context.getBean(SqlSessionFactory.class).getConfiguration();
        require("mysql".equals(config.getDatabaseId()), "MyBatis 使用 MySQL 方言");
        require("UP".equals(get("/actuator/health").path("status").asString()), "健康检查");
        String password = UUID.randomUUID().toString();
        String hash = context.getBean(PasswordEncoder.class).encode(password);
        System.out.println("HTTP 临时账号与角色 " + key);
        var sample = transactions.execute(status -> {
            access.lockAccessChanges();
            long owner = users.create(key, hash, null).id();
            long role = access.createRole(key, key).id();
            access.grantPermission(role, access.findPermissions().stream().filter(p -> "ai:use".equals(p.code()))
                    .findFirst().orElseThrow().id());
            access.assignRole(owner, role);
            access.assignRole(owner, access.findRoleByCode("USER").id());
            return new Sample(owner, role);
        });
        try {
            exercise(password, sample.owner());
        } finally {
            transactions.executeWithoutResult(status -> {
                access.lockAccessChanges();
                require(users.findByUsername(key).id() == sample.owner()
                        && access.findRoleByCode(key).id() == sample.role(), "核对临时用户和角色归属");
                users.deleteSessions(key);
                users.delete(sample.owner());
                access.deleteRole(sample.role());
            });
            // 退出后的 401 可能创建匿名 SavedRequest，按本次客户端实际收到的会话标识清理。
            var sessions = context.getBean(SessionRepository.class);
            require(!sessionIds.isEmpty(), "客户端获得了数据库会话");
            for (String id : sessionIds) {
                sessions.deleteById(id);
                require(sessions.findById(id) == null, "测试会话已清理");
            }
            require(users.findByUsername(key) == null && access.findRoleByCode(key) == null, "临时账号和角色已清理");
        }
        System.out.println("MySQL 开发库 HTTP 联调通过，请求数 " + requests + "，样本已清理");
    }

    private void exercise(String password, long owner) throws Exception {
        send("GET", "/auth/me", null, 401);
        send("POST", "/auth/login", Map.of(), 403);
        csrf = get("/auth/csrf");
        send("POST", "/auth/login", Map.of("account", key, "password", password), 200);
        csrf = get("/auth/csrf");
        require(get("/auth/me").path("id").asLong() == owner, "会话身份");
        send("GET", "/admin/ai-settings", null, 403);
        for (String path : List.of("/work-hours", "/schedules", "/background-tasks", "/manyibao-accounts")) {
            get(path);
        }
        var schedule = send("POST", "/schedules",
                Map.of("name", "联调", "startDate", "2026-12-30", "endDate", "2026-12-31"), 201);
        String schedulePath = "/schedules/" + schedule.path("record").path("id").asString();
        var draft = Map.of("name", "联调修改", "version", 0, "status", "DRAFT", "content", schedule.path("content"));
        send("PUT", schedulePath, draft, 200);
        send("PUT", schedulePath, draft, 409);
        require(get(schedulePath).path("record").path("version").asLong() == 1, "排班版本");
        send("DELETE", schedulePath + "?version=1", null, 204);
        var body = Map.of("username", "test", "password", password, "provinceCode", "13", "cityCode", "130900");
        long store = send("POST", "/manyibao-accounts", body, 201).path("id").asLong();
        send("POST", "/manyibao-accounts", body, 409);
        String path = "/manyibao-accounts/" + store;
        require(password.equals(send("POST", path + "/password", null, 200).path("password").asString()), "密文往返");
        verifyProxy(store);
        for (String suffix : List.of("", "/inventory", "/inventory/ledgers", "/sales", "/sales/marinade",
                "/scrap/records", "/demand/records", "/ai/sales/conversations")) {
            get(path + suffix);
        }
        String docs = path + "/ai/knowledge";
        send("POST", docs, Map.of("title", "交接", "source", "联调", "content", "复核库存"), 201);
        var document = get(docs).get(0);
        String doc = docs + "/" + document.path("id").asString();
        var edit = Map.of("title", "交接", "source", "联调", "content", "已复核", "version", 1);
        send("PUT", doc, edit, 204);
        send("PUT", doc, edit, 409);
        send("DELETE", doc + "?version=2", null, 204);
        send("DELETE", path, null, 204);
        send("GET", path, null, 404);
        send("POST", "/auth/logout", null, 204);
        send("GET", "/auth/me", null, 401);
    }

    private void verifyProxy(long store) {
        var mapper = context.getBean(ManyibaoProxyMapper.class);
        var original = new ManyibaoProxyBinding("192.0.2.1", 8080, "", "a");
        mapper.bindIfAbsent(store, original);
        mapper.bindIfAbsent(store, new ManyibaoProxyBinding("192.0.2.2", 8081, "", "b"));
        require(original.equals(mapper.find(store)) && mapper.removeFailed(store, original) == 1, "代理冲突保留先写入值");
    }

    private JsonNode get(String path) throws Exception {
        return send("GET", path, null, 200);
    }

    private JsonNode send(String method, String path, Object body, int expected) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(45))
                .header("Accept", "application/json").header("Content-Type", "application/json");
        if (csrf != null && !"GET".equals(method)) {
            request.header(csrf.path("headerName").asString(), csrf.path("token").asString());
        }
        var payload = body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body));
        var response = client.send(request.method(method, payload).build(), HttpResponse.BodyHandlers.ofString());
        for (var header : response.headers().allValues("Set-Cookie")) {
            for (var cookie : HttpCookie.parse(header)) {
                if (cookie.getName().equals("WALLACE_SESSION") && !cookie.getValue().isEmpty()) {
                    byte[] decoded = Base64.getDecoder().decode(cookie.getValue());
                    sessionIds.add(UUID.fromString(new String(decoded, StandardCharsets.UTF_8)).toString());
                }
            }
        }
        require(response.statusCode() == expected, method + " " + path + " 期望 " + expected + " 实际 " + response.statusCode());
        requests++;
        return response.body().isBlank() ? null : json.readTree(response.body());
    }
}
