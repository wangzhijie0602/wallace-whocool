package com.wallace.whocool.service;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;
import java.util.concurrent.ThreadLocalRandom;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.vo.DemandModels;
import com.wallace.whocool.vo.InventoryModels;
import com.wallace.whocool.vo.PageView;
import com.wallace.whocool.vo.ScrapModels;
import org.brotli.dec.BrotliInputStream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.JsonNode;

/** Java 原生 HTTP 客户端；目标地址和只读接口固定，认证会话按业务账号独立保存。 */
@Component
public class ManyibaoClient {
    public static final String LOGIN = "/upcp/user/applets/login";
    public static final String PROFILE = "/upcp/user/info";
    public static final String LIST = "/pss/applets/business/inventory/store/inventory/get_list";
    public static final String DETAIL = "/pss/applets/business/inventory/store/inventory/get_one";
    public static final String DEMAND_LIST = "/pss/applets/business/deliver/get_list";
    public static final String DEMAND_MERGED = "/pss/applets/business/deliver/getMergeOne";
    public static final String DEMAND_SINGLE = "/pss/applets/business/deliver/get_one";
    public static final String SCRAP_LIST = "/pss/applets/business/inventory/store/scrap/get_list";
    public static final String SCRAP_DETAIL = "/pss/applets/business/inventory/store/scrap/get_one";
    public static final String SCRAP_CATALOG = "/pss/applets/business/inventory/store/scrap/get_scrap_material";
    private static final Set<String> ALLOWED = Set.of(LOGIN, PROFILE, LIST, DETAIL, DEMAND_LIST, DEMAND_MERGED, DEMAND_SINGLE,
            SCRAP_LIST, SCRAP_DETAIL, SCRAP_CATALOG);
    private final HttpClient http;
    private final SecureRandom random = new SecureRandom();
    private final JsonMapper json;
    private final ManyibaoResponseParser parser;
    private final String baseUrl;
    private final String passportKey;
    private final long intervalMillis;
    private final Map<Long, Session> sessions = new HashMap<>();
    private long nextRequestAt;
    private String lastRawResponseJson;
    private record Reply(JsonNode node,String rawJson) {}

    private record Session(long owner, String username, String ciphertext, String token, String storeId, Instant expires) {
        @Override public String toString() { return "ManyibaoSession[redacted]"; }
    }

    public ManyibaoClient(JsonMapper json,
            @Value("${app.manyibao.base-url:https://mobile.whocool.cn}") String baseUrl,
            @Value("${app.manyibao.passport-key}") String passportKey,
            @Value("${app.manyibao.request-interval-ms:1200}") long intervalMillis) {
        URI target = URI.create(baseUrl);
        boolean production = "https".equals(target.getScheme()) && "mobile.whocool.cn".equals(target.getHost()) && target.getPort() == -1;
        boolean test = "http".equals(target.getScheme()) && "127.0.0.1".equals(target.getHost());
        if ((!production && !test) || target.getRawQuery() != null || target.getUserInfo() != null
                || !(target.getPath().isEmpty() || target.getPath().equals("/"))) throw new IllegalArgumentException("Invalid inventory API origin");
        // 上游JSON小数直接构建DecimalNode，避免先经double舍入再转BigDecimal。
        this.json = json.rebuild()
                .enable(tools.jackson.databind.cfg.JsonNodeFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .disable(tools.jackson.databind.cfg.JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
                .build();
        this.parser=new ManyibaoResponseParser(this.json);
        this.baseUrl = baseUrl.replaceAll("/$", "");
        this.passportKey = passportKey;
        this.intervalMillis = Math.max(0, intervalMillis);
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15))
                .version(production ? HttpClient.Version.HTTP_2 : HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER).proxy(new ProxySelector() {
                    @Override public List<Proxy> select(URI uri) { return List.of(Proxy.NO_PROXY); }
                    @Override public void connectFailed(URI uri, SocketAddress address, IOException error) { }
                }).build();

    }

    public synchronized List<InventoryModels.Summary> recent(ManyibaoAccount account, String password) {
        return page(account, password, 1).items();
    }

    public synchronized PageView<InventoryModels.Summary> page(ManyibaoAccount account, String password, int page) {
        if (page < 1) throw new IllegalArgumentException("Invalid inventory page");
        Session session = session(account, password);
        JsonNode result = authenticated(account, session, LIST, ordered("stockType", "month_inventory",
                "page", ordered("pageSize", 10, "currentPage", page), "desc", "id"));
        JsonNode data = result.path("data"), records = data.path("records");
        if (!records.isArray() || records.size() > 10) throw malformed();
        long total = data.path("total").asLong(-1);
        if (total < 0 || data.path("size").asInt(-1) != 10 || data.path("current").asInt(-1) != page
                || data.path("pages").asLong(-1) != (total + 9) / 10
                || records.size() != Math.min(10L, Math.max(0L, total - ((long)page - 1) * 10))) throw malformed();
        List<InventoryModels.Summary> summaries = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (JsonNode record : records) {
            var summary = parser.inventorySummary(record, session.storeId(), false,lastRawResponseJson);
            if (!ids.add(summary.remoteId())) throw malformed();
            summaries.add(summary);
        }
        return new PageView<>(summaries, total, page, 10,lastRawResponseJson);
    }

    public synchronized InventoryModels.Snapshot detail(ManyibaoAccount account, String password, String remoteId) {
        if (!remoteId.matches("[0-9]{1,32}")) throw malformed();
        Session session = session(account, password);
        authenticated(account, session, DETAIL, ordered("id", remoteId, "operationType", "查看"));
        return parser.inventory(lastRawResponseJson,session.storeId(),remoteId);
    }

    public synchronized PageView<DemandModels.Delivery> demandPage(ManyibaoAccount account, String password, int page) {
        if (page < 1 || page > 500) throw new IllegalArgumentException("Invalid demand page");
        Session session = session(account, password);
        JsonNode data = authenticated(account, session, DEMAND_LIST, ordered("billType", "YQS,DQS",
                "page", ordered("pageSize", 30, "currentPage", page))).path("data");
        JsonNode records = data.path("records");
        long total = data.path("total").asLong(-1);
        if (!records.isArray() || total < 0 || total > 15000 || data.path("size").asInt(-1) != 30
                || data.path("current").asInt(-1) != page || data.path("pages").asLong(-1) != (total + 29) / 30
                || records.size() != Math.min(30L, Math.max(0L, total - ((long)page - 1) * 30))) throw malformedDemand();
        var items = new ArrayList<DemandModels.Delivery>();
        var ids = new HashSet<String>();
        for (JsonNode row : records) {
            try {
                String id = text(row, "id", 32, true), storeId = text(row, "storeId", 32, true);
                if (!id.matches("[0-9]{1,32}") || !ids.add(id) || !storeId.equals(session.storeId())) throw malformedDemand();
                String billNo = text(row, "billNo", 128, false), upBillNo = text(row, "upBillNo", 128, false);
                if (billNo.isEmpty() && upBillNo.isEmpty()) throw malformedDemand();
                String date = text(row, "deliverDate", 64, true);
                LocalDate day = LocalDate.parse(date.substring(0, 10));
                items.add(new DemandModels.Delivery(id, storeId, text(row, "storeName", 256, true), billNo, upBillNo,
                        day, text(row, "supplierId", 128, false), text(row, "supplierName", 256, false),
                        text(row, "billType", 128, false)));
            } catch (RuntimeException error) { throw malformedDemand(); }
        }
        return new PageView<>(items, total, page, 30,lastRawResponseJson);
    }

    public synchronized List<DemandModels.Detail> demandDetails(ManyibaoAccount account, String password, DemandModels.Delivery requested) {
        if (!requested.id().matches("[0-9]{1,32}")) throw malformedDemand();
        Session session = session(account,password);
        if (!session.storeId().equals(requested.storeId())) throw malformedDemand();
        boolean single = !requested.upBillNo().startsWith("YH");
        JsonNode data = authenticated(account,session,single ? DEMAND_SINGLE : DEMAND_MERGED,ordered("id",requested.id())).path("data");
        JsonNode initialRows = data.path("list");
        if (!single && data.path("mergeInfoList").isEmpty() && initialRows.isArray()
                && (initialRows.isEmpty() || (initialRows.size()==1 && initialRows.get(0).isNull()))) {
            data = authenticated(account,session,DEMAND_SINGLE,ordered("id",requested.id())).path("data");
            single = true;
        }
        return parser.demand(lastRawResponseJson,requested,single);
    }

    private ApiException malformedDemand() {
        return new ApiException(HttpStatus.BAD_GATEWAY, "MANYIBAO_INVALID_DEMAND_DATA", "满意堡返回的要货数据不完整或门店不匹配，请刷新后重试");
    }
    public synchronized PageView<ScrapModels.Bill> scrapPage(ManyibaoAccount account, String password, int page) {
        if (page < 1 || page > 1500) throw new IllegalArgumentException("Invalid scrap page");
        Session session = session(account,password);
        JsonNode data = authenticated(account,session,SCRAP_LIST,ordered("page",ordered("pageSize",10,"currentPage",page),
                "auditStatusName","单据状态","scrapType",1)).path("data");
        try {
            JsonNode records=data.path("records");
            long total=data.path("total").asLong(-1);
            if (!records.isArray() || total<0 || total>15000 || data.path("size").asInt(-1)!=10
                    || data.path("current").asInt(-1)!=page || data.path("pages").asLong(-1)!=(total+9)/10
                    || records.size()!=Math.min(10L,Math.max(0L,total-((long)page-1)*10))) throw malformedScrap();
            var items=new ArrayList<ScrapModels.Bill>();
            var ids=new HashSet<String>();
            for (JsonNode row:records) {
                var bill=parser.scrapBill(row,session.storeId());
                if (!ids.add(bill.id())) throw malformedScrap();
                items.add(bill);
            }
            return new PageView<>(items,total,page,10,lastRawResponseJson);
        } catch (RuntimeException error) { throw malformedScrap(); }
    }

    public synchronized ScrapModels.Catalog scrapCatalog(ManyibaoAccount account,String password) {
        Session session=session(account,password);
        authenticated(account,session,SCRAP_CATALOG,ordered());
        return parser.scrapCatalog(lastRawResponseJson);
    }

    public synchronized ScrapModels.Detail scrapDetail(ManyibaoAccount account,String password,ScrapModels.Bill requested) {
        if(!requested.id().matches("[0-9]{1,32}")) throw malformedScrap();
        Session session=session(account,password);
        if(!session.storeId().equals(requested.storeId())) throw malformedScrap();
        authenticated(account,session,SCRAP_DETAIL,ordered("id",requested.id()));
        return parser.scrap(lastRawResponseJson,requested);
    }

    private ApiException malformedScrap() { return new ApiException(HttpStatus.BAD_GATEWAY,"MANYIBAO_INVALID_SCRAP_DATA","满意堡返回的报废数据不完整或门店不匹配，请刷新后重试"); }

    private Session session(ManyibaoAccount account, String password) {
        Session current = sessions.get(account.id());
        if (current != null && current.owner() == account.ownerId() && current.username().equals(account.username())
                && current.ciphertext().equals(account.passwordCiphertext()) && Instant.now().isBefore(current.expires())) return current;
        sessions.remove(account.id());
        JsonNode login = request(LOGIN, ordered("passWord", password, "userName", account.username(),
                "code", placeholderCode()), null);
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
        try {
            var reply=requestReply(path,body,session.token());
            lastRawResponseJson=reply.rawJson();
            return reply.node();
        }
        catch (ApiException error) {
            if (!error.code().equals("MANYIBAO_RATE_LIMITED") && !error.code().equals("MANYIBAO_NETWORK_ERROR")) sessions.remove(account.id());
            throw error;
        }
    }

    // Profile taken from the successful native mini-program captures in out/ (version 376).
    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/144.0.0.0 Safari/537.36 MicroMessenger/7.0.20.1781(0x6700143B) NetType/WIFI MiniProgramEnv/Windows WindowsWechat/WMPF WindowsWechat(0x63090a13) UnifiedPCWindowsWechat(0xf2541d41) XWEB/25560";
    private static final String REFERER = "https://servicewechat.com/wxa143c11ac11ddcf1/376/page-frame.html";

    private JsonNode request(String path,Object body,String token) {return requestReply(path,body,token).node();}
    private Reply requestReply(String path, Object body, String token) {
        if (!ALLOWED.contains(path)) throw new IllegalArgumentException("Unsupported Manyibao endpoint");
        try {
            long wait = nextRequestAt - System.currentTimeMillis();
            if (wait > 0) Thread.sleep(wait);
            var builder = HttpRequest.newBuilder(URI.create(baseUrl + path + "?" + signedQuery(Instant.now().getEpochSecond())))
                    .timeout(Duration.ofSeconds(15)).header("language", "zh").header("User-Agent", USER_AGENT)
                    .header("xweb_xhr", "1").header("Content-Type", "application/json").header("Accept", "*/*")
                    .header("Sec-Fetch-Site", "cross-site").header("Sec-Fetch-Mode", "cors").header("Sec-Fetch-Dest", "empty")
                    .header("Referer", REFERER).header("Accept-Encoding", "gzip, deflate, br")
                    .header("Accept-Language", "zh-CN,zh;q=0.9").header("Priority", "u=1, i");
            if (token != null) builder.header("x-token-mini", token).header("x-token", token);
            if (body == null) builder.GET();
            else builder.POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body), StandardCharsets.UTF_8));
            var response = http.send(builder.build(), ignored -> new LimitedBody());
            if (baseUrl.startsWith("https:") && response.version() != HttpClient.Version.HTTP_2)
                throw new ApiException(HttpStatus.BAD_GATEWAY, "MANYIBAO_PROTOCOL_MISMATCH", "满意堡未协商到小程序使用的HTTP/2协议，请稍后重试");
            int status = response.statusCode();
            if (status == 429) {
                String retryAfter = response.headers().firstValue("Retry-After").orElse("");
                int seconds = retryAfter.matches("[0-9]+")
                    ? (retryAfter.length() > 8 ? 300 : Math.min(300, Math.max(60, Integer.parseInt(retryAfter)))) : 60;
                nextRequestAt = System.currentTimeMillis() + seconds * 1000L;
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "MANYIBAO_RATE_LIMITED", "满意堡要求暂停请求，请至少" + seconds + "秒后重试");
            }
            if (status == 401 || status == 403) throw rejected(path);
            if (status != 200) throw new ApiException(HttpStatus.BAD_GATEWAY, "MANYIBAO_UNAVAILABLE", "满意堡服务暂不可用，请稍后重试");
            int limit = path.equals(LOGIN) ? 2 * 1024 * 1024 : 32 * 1024 * 1024;
            byte[] bytes = decode(response.body(), response.headers().firstValue("Content-Encoding").orElse(""), limit);
            JsonNode decoded = json.readTree(bytes);
            if (!decoded.isObject()) throw malformed();
            if (!"200".equals(decoded.path("code").asString(""))) throw rejected(path);
            return new Reply(decoded,new String(bytes,StandardCharsets.UTF_8));
        } catch (ApiException error) { throw error; }
        catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "MANYIBAO_CANCELLED", "满意堡请求已中断，请重试");
        } catch (Exception error) {
            // 不附带底层异常，防止签名地址、密码和令牌进入错误响应或日志。
            throw new ApiException(HttpStatus.BAD_GATEWAY, "MANYIBAO_NETWORK_ERROR", "满意堡请求未完成，请稍后重试");
        } finally {
            long quietMillis = quietIntervalMillis();
            nextRequestAt = Math.max(nextRequestAt, System.currentTimeMillis() + quietMillis);
        }
    }

    /** 每次响应后的随机静默间隔；传0仅供本地协议测试关闭等待。 */
    private long quietIntervalMillis() {
        return intervalMillis == 0 ? 0 : Math.round(intervalMillis * (1 + ThreadLocalRandom.current().nextDouble()));
    }

    private byte[] decode(byte[] bytes, String encoding, int limit) throws IOException {
        InputStream input = new ByteArrayInputStream(bytes);
        try {
            String[] encodings = encoding.toLowerCase(java.util.Locale.ROOT).split(",");
            for (int index = encodings.length - 1; index >= 0; index--) {
                input = switch (encodings[index].strip()) {
                    case "", "identity" -> input;
                    case "gzip" -> new GZIPInputStream(input);
                    case "deflate" -> new InflaterInputStream(input);
                    case "br" -> new BrotliInputStream(input);
                    default -> throw new IOException("Unsupported response encoding");
                };
            }
            byte[] decoded = input.readNBytes(limit + 1);
            if (decoded.length > limit) throw new ApiException(HttpStatus.BAD_GATEWAY, "MANYIBAO_RESPONSE_TOO_LARGE", "满意堡响应超过大小限制，请稍后重试");
            return decoded;
        } finally { input.close(); }
    }
    private String placeholderCode() {
        String alphabet = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
        // All four native login captures contain 32 alphanumeric characters,
        // start with 0, and contain both uppercase and lowercase letters.
        // This is a compatibility value as authorized by the user, not a replayed wx code.
        while (true) {
            StringBuilder code = new StringBuilder("0");
            boolean lower = false, upper = false;
            for (int index = 1; index < 32; index++) {
                char value = alphabet.charAt(random.nextInt(alphabet.length()));
                code.append(value);
                lower |= value >= 'a' && value <= 'z';
                upper |= value >= 'A' && value <= 'Z';
            }
            if (lower && upper) return code.toString();
        }
    }

    private static Map<String, Object> ordered(Object... pairs) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int index = 0; index < pairs.length; index += 2) result.put((String)pairs[index], pairs[index + 1]);
        return result;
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

    private boolean identifier(JsonNode node) { return node != null && node.asString("").matches("[0-9]{1,32}"); }
    private String text(JsonNode parent, String field, int max, boolean required) {
        JsonNode node = parent.path(field);
        String value = node.isNull() || node.isMissingNode() ? "" : node.asString("").strip();
        if (value.length() > max || value.indexOf('\0') >= 0 || (required && value.isEmpty())) throw malformed();
        return value;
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
