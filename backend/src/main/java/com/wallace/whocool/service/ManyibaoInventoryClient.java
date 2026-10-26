package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.vo.InventoryModels;
import com.wallace.whocool.vo.PageView;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Java 原生 HTTP 客户端；目标地址和只读接口固定，认证会话按业务账号独立保存。 */
@Component
public class ManyibaoInventoryClient implements InventoryGateway {
    public static final String LOGIN = "/upcp/user/applets/login";
    public static final String PROFILE = "/upcp/user/info";
    public static final String LIST = "/pss/applets/business/inventory/store/inventory/get_list";
    public static final String DETAIL = "/pss/applets/business/inventory/store/inventory/get_one";
    private static final Set<String> ALLOWED = Set.of(LOGIN, PROFILE, LIST, DETAIL);
    private final HttpClient http;
    private final JsonMapper json;
    private final String baseUrl;
    private final String passportKey;
    private final long intervalMillis;
    private final Map<Long, Session> sessions = new HashMap<>();
    private long nextRequestAt;

    private record Session(long owner, String username, String ciphertext, String token, String storeId, Instant expires) {
        @Override public String toString() { return "ManyibaoSession[redacted]"; }
    }

    public ManyibaoInventoryClient(JsonMapper json,
            @Value("${app.manyibao.base-url:https://mobile.whocool.cn}") String baseUrl,
            @Value("${app.manyibao.passport-key}") String passportKey,
            @Value("${app.manyibao.request-interval-ms:600}") long intervalMillis) {
        URI target = URI.create(baseUrl);
        boolean production = "https".equals(target.getScheme()) && "mobile.whocool.cn".equals(target.getHost()) && target.getPort() == -1;
        boolean test = "http".equals(target.getScheme()) && "127.0.0.1".equals(target.getHost());
        if ((!production && !test) || target.getRawQuery() != null || target.getUserInfo() != null
                || !(target.getPath().isEmpty() || target.getPath().equals("/"))) throw new IllegalArgumentException("Invalid inventory API origin");
        this.json = json;
        this.baseUrl = baseUrl.replaceAll("/$", "");
        this.passportKey = passportKey;
        this.intervalMillis = Math.max(0, intervalMillis);
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER).build();
    }

    @Override
    public synchronized List<InventoryModels.Summary> recent(ManyibaoAccount account, String password) {
        return page(account, password, 1).items();
    }

    @Override
    public synchronized PageView<InventoryModels.Summary> page(ManyibaoAccount account, String password, int page) {
        if (page < 1) throw new IllegalArgumentException("Invalid inventory page");
        Session session = session(account, password);
        JsonNode result = authenticated(account, session, LIST, Map.of("stockType", "month_inventory",
                "page", Map.of("pageSize", 10, "currentPage", page), "desc", "id"));
        JsonNode data = result.path("data"), records = data.path("records");
        if (!records.isArray() || records.size() > 10) throw malformed();
        long total = data.path("total").asLong(-1);
        if (total < 0 || data.path("size").asInt(-1) != 10 || data.path("current").asInt(-1) != page
                || data.path("pages").asLong(-1) != (total + 9) / 10
                || records.size() != Math.min(10L, Math.max(0L, total - ((long)page - 1) * 10))) throw malformed();
        List<InventoryModels.Summary> summaries = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (JsonNode record : records) {
            var summary = summary(record, session.storeId(), false);
            if (!ids.add(summary.remoteId())) throw malformed();
            summaries.add(summary);
        }
        return new PageView<>(summaries, total, page, 10);
    }

    @Override
    public synchronized InventoryModels.Snapshot detail(ManyibaoAccount account, String password, String remoteId) {
        if (!remoteId.matches("[0-9]{1,32}")) throw malformed();
        Session session = session(account, password);
        JsonNode result = authenticated(account, session, DETAIL, Map.of("id", remoteId, "operationType", "查看"));
        JsonNode data = result.path("data"), info = data.path("info"), rows = data.path("list");
        if (!info.isObject() || !rows.isArray() || rows.isEmpty() || rows.size() > 2000) throw malformed();
        var summary = summary(info, session.storeId(), true);
        if (!remoteId.equals(summary.remoteId())) throw malformed();
        List<InventoryModels.Material> materials = new ArrayList<>();
        int index = 0;
        for (JsonNode row : rows) {
            if (!row.isObject() || !row.has("factQty")) throw malformed();
            String unit = text(row, "unitName", 128, false);
            if (unit.isEmpty()) unit = text(row, "minUnitName", 128, false);
            materials.add(new InventoryModels.Material(index++, text(row, "materialNum", 128, false),
                    text(row, "materialName", 256, true), unit, number(row.get("factQty")),
                    number(row.get("theryQty")), number(row.get("adjustedQty")), number(row.get("accQty"))));
        }
        return new InventoryModels.Snapshot(summary, materials);
    }

    private Session session(ManyibaoAccount account, String password) {
        Session current = sessions.get(account.id());
        if (current != null && current.owner() == account.ownerId() && current.username().equals(account.username())
                && current.ciphertext().equals(account.passwordCiphertext()) && Instant.now().isBefore(current.expires())) return current;
        sessions.remove(account.id());
        JsonNode login = request(LOGIN, Map.of("userName", account.username(), "passWord", password,
                "code", UUID.randomUUID().toString().replace("-", "")), null);
        String token = text(login.path("data"), "token", 16384, true);
        JsonNode profile = request(PROFILE, null, token).path("data").path("loginUser").path("sysUser");
        if (!profile.isObject() || !identifier(profile.path("id"))) throw malformed();
        String username = text(profile, "username", 256, false);
        if (!username.isEmpty() && !username.equals(account.username())) throw malformed();
        String storeId = profile.path("storeId").asString("");
        if (!storeId.matches("[0-9]{1,32}") || new BigDecimal(storeId).signum() <= 0) throw malformed();
        current = new Session(account.ownerId(), account.username(), account.passwordCiphertext(), token, storeId, Instant.now().plus(Duration.ofHours(12)));
        if (sessions.size() >= 512) sessions.clear();
        sessions.put(account.id(), current);
        return current;
    }

    private JsonNode authenticated(ManyibaoAccount account, Session session, String path, Object body) {
        try { return request(path, body, session.token()); }
        catch (ApiException error) {
            if (!error.code().equals("MANYIBAO_RATE_LIMITED") && !error.code().equals("MANYIBAO_NETWORK_ERROR")) sessions.remove(account.id());
            throw error;
        }
    }

    private JsonNode request(String path, Object body, String token) {
        if (!ALLOWED.contains(path)) throw new IllegalArgumentException("Unsupported inventory endpoint");
        long wait = nextRequestAt - System.currentTimeMillis();
        if (wait > 2000) throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "MANYIBAO_RATE_LIMITED", "满意堡请求过于频繁，请稍后重试");
        try {
            if (wait > 0) Thread.sleep(wait);
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path + "?" + signedQuery(Instant.now().getEpochSecond())))
                    .timeout(Duration.ofSeconds(20)).header("Accept", "application/json").header("language", "zh");
            if (token != null) builder.header("x-token", token).header("x-token-mini", token);
            if (body == null) builder.GET();
            else builder.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body), StandardCharsets.UTF_8));
            HttpResponse<byte[]> response = http.send(builder.build(), ignored -> new LimitedBody());
            {
                int status = response.statusCode();
                if (status == 429) {
                    nextRequestAt = System.currentTimeMillis() + 60000;
                    throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "MANYIBAO_RATE_LIMITED", "满意堡要求暂停请求，请至少一分钟后重试");
                }
                if (status == 401 || status == 403) throw rejected(path);
                if (status != 200) throw new ApiException(HttpStatus.BAD_GATEWAY, "MANYIBAO_UNAVAILABLE", "满意堡服务暂不可用，请稍后重试");
                byte[] bytes = response.body();
                JsonNode decoded = json.readTree(bytes);
                if (!decoded.isObject()) throw malformed();
                if (!"200".equals(decoded.path("code").asString(""))) throw rejected(path);
                return decoded;
            }
        } catch (ApiException error) { throw error; }
        catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "INVENTORY_CANCELLED", "盘点请求已中断，请重试");
        } catch (Exception error) {
            // 不附带底层异常，防止签名地址、密码和令牌进入错误响应或日志。
            throw new ApiException(HttpStatus.BAD_GATEWAY, "MANYIBAO_NETWORK_ERROR", "满意堡请求未完成，请稍后重试");
        } finally { nextRequestAt = Math.max(nextRequestAt, System.currentTimeMillis() + intervalMillis); }
    }

    public String signedQuery(long epochSecond) {
        try {
            String time = Long.toString(epochSecond);
            Mac hmac = Mac.getInstance("HmacSHA1");
            hmac.init(new SecretKeySpec(passportKey.getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
            String sign = HexFormat.of().formatHex(hmac.doFinal((passportKey + "methoduu" + "reqtime" + time).getBytes(StandardCharsets.UTF_8)));
            return "method=uu&reqtime=" + time + "&sign=" + sign;
        } catch (Exception error) { throw new IllegalStateException("满意堡签名初始化失败"); }
    }

    private InventoryModels.Summary summary(JsonNode node, String storeId, boolean detail) {
        if (!identifier(node.path("id"))) throw malformed();
        String stockType = node.path("stockType").asString("");
        if (!stockType.isEmpty() && !stockType.equals("month_inventory")) throw malformed();
        String returnedStore = node.path("storeId").asString("");
        if ((!returnedStore.isEmpty() && !returnedStore.equals(storeId)) || (!detail && returnedStore.isEmpty())) throw malformed();
        String date = text(node, "busiDate", 64, true);
        LocalDate day;
        try { day = LocalDate.parse(date.substring(0, 10)); } catch (RuntimeException error) { throw malformed(); }
        return new InventoryModels.Summary(node.path("id").asString(), storeId, text(node, "storeName", 256, true),
                text(node, "orgCode", 128, detail), day, text(node, "billNo", 128, true), text(node, "auditStatus", 128, false));
    }

    private boolean identifier(JsonNode node) { return node != null && node.asString("").matches("[0-9]{1,32}"); }
    private String text(JsonNode parent, String field, int max, boolean required) {
        JsonNode node = parent.path(field);
        String value = node.isNull() || node.isMissingNode() ? "" : node.asString("").strip();
        if (value.length() > max || value.indexOf('\0') >= 0 || (required && value.isEmpty())) throw malformed();
        return value;
    }
    private BigDecimal number(JsonNode node) {
        if (node == null || node.isNull() || node.asString("").isEmpty()) return null;
        try {
            if (!node.isNumber() && !node.isString()) throw malformed();
            BigDecimal value = new BigDecimal(node.asString());
            if (value.precision() > 24 || value.scale() > 8 || value.abs().compareTo(new BigDecimal("1000000000000")) > 0) throw malformed();
            return value;
        } catch (RuntimeException error) { throw malformed(); }
    }
    private ApiException rejected(String path) {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "MANYIBAO_AUTH_REJECTED", path.equals(LOGIN)
                ? "满意堡登录失败，请检查该账号和密码" : "满意堡登录或业务校验已失效，请重新获取");
    }
    private ApiException malformed() { return new ApiException(HttpStatus.BAD_GATEWAY, "MANYIBAO_INVALID_DATA", "满意堡返回的盘点数据不完整或门店不匹配，未保存本次数据"); }

    private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final CompletableFuture<byte[]> body = new CompletableFuture<>();
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private Flow.Subscription subscription;
        @Override public CompletionStage<byte[]> getBody() { return body; }
        @Override public void onSubscribe(Flow.Subscription subscription) { this.subscription = subscription; subscription.request(1); }
        @Override public void onNext(List<ByteBuffer> buffers) {
            for (ByteBuffer buffer : buffers) {
                if ((long)bytes.size() + buffer.remaining() > 32 * 1024 * 1024) {
                    subscription.cancel(); body.completeExceptionally(new IllegalStateException("Response limit exceeded")); return;
                }
                byte[] chunk = new byte[buffer.remaining()]; buffer.get(chunk); bytes.writeBytes(chunk);
            }
            subscription.request(1);
        }
        @Override public void onError(Throwable error) { body.completeExceptionally(error); }
        @Override public void onComplete() { body.complete(bytes.toByteArray()); }
    }
}
