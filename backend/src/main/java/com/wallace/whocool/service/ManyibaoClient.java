package com.wallace.whocool.service;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;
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
    public static final String SALES_MODULES = "/report/module/load_modules";
    public static final String LOGIN = "/upcp/user/applets/login";
    public static final String PROFILE = "/upcp/user/info";
    public static final String LIST = "/pss/applets/business/inventory/store/inventory/get_list";
    public static final String DETAIL = "/pss/applets/business/inventory/store/inventory/get_one";
    public static final String DEMAND_LIST = "/pss/applets/business/deliver/get_list";
    public static final String DEMAND_MERGED = "/pss/applets/business/deliver/getMergeOne";
    public static final String DEMAND_SINGLE = "/pss/applets/business/deliver/get_one";
    public static final String DRIVER_LIST = "/pss/applets/business/deliverOrder/getList";
    public static final String DRIVER_DETAIL = "/pss/applets/business/deliverOrder/getOne";
    public static final String DRIVER_PDF = "/pss/applets/business/deliverOrder/exportPdf";
    public static final String SCRAP_LIST = "/pss/applets/business/inventory/store/scrap/get_list";
    public static final String SCRAP_DETAIL = "/pss/applets/business/inventory/store/scrap/get_one";
    public static final String SCRAP_CATALOG = "/pss/applets/business/inventory/store/scrap/get_scrap_material";
    private static final Set<String> ALLOWED = Set.of(SALES_MODULES, LOGIN, PROFILE, LIST, DETAIL, DEMAND_LIST, DEMAND_MERGED, DEMAND_SINGLE,
            DRIVER_LIST, DRIVER_DETAIL, DRIVER_PDF, SCRAP_LIST, SCRAP_DETAIL, SCRAP_CATALOG);
    private final HttpClient testHttp;
    private final ManyibaoProxyPool proxies;
    private final SecureRandom random = new SecureRandom();
    private final JsonMapper json;
    private final ManyibaoResponseParser parser;
    private final String baseUrl;
    private final String salesOrigin;
    private final String passportKey;
    private final long intervalMillis;
    private final java.time.Clock clock;
    private static final Duration MOBILE_SESSION_IDLE = Duration.ofHours(12);
    private static final Duration SALES_SESSION_IDLE = Duration.ofHours(2);
    private final Map<Long, Instant> sessionAccess = new HashMap<>();
    private final Map<Long, Session> sessions = new HashMap<>();
    private final Map<Long, SalesSession> salesSessions = new HashMap<>();
    private record SalesSession(Session mobile, Map<String,String> context, java.net.CookieManager cookies,
            String csrf, Set<String> cookieNames, Instant expires) {
        @Override public String toString() { return "SalesSession[redacted]"; }
    }
    // 访问这些时间戳的业务入口使用同一把锁，普通间隔和 429 冷却分别管理。
    private long nextRequestAt;
    private long rateLimitUntilNanos;

    /** 把已解析数据和同一次请求的原始正文一起传给缓存。 */
    private record Reply(JsonNode node, String rawJson) {
        @Override
        public String toString() {
            return "ManyibaoReply[redacted]";
        }
    }

    private record Session(long owner, String username, String ciphertext, String token, String userId, String storeId) {
        @Override public String toString() { return "ManyibaoSession[redacted]"; }
    }

    @org.springframework.beans.factory.annotation.Autowired
    public ManyibaoClient(JsonMapper json,
            @Value("${app.manyibao.base-url:https://mobile.whocool.cn}") String baseUrl,
            @Value("${app.manyibao.passport-key}") String passportKey,
            @Value("${app.manyibao.request-interval-ms:1200}") long intervalMillis, ManyibaoProxyPool proxies) {
        this(json,baseUrl,passportKey,intervalMillis,"https://hkbi2.whocool.cn",java.time.Clock.systemUTC(),proxies);
    }

    /** 只允许本机协议测试直连；生产构造必须注入代理池。 */
    public ManyibaoClient(JsonMapper json,String baseUrl,String passportKey,long intervalMillis) {
        this(json,baseUrl,passportKey,intervalMillis,"https://hkbi2.whocool.cn");
    }

    ManyibaoClient(JsonMapper json,String baseUrl,String passportKey,long intervalMillis,String salesOrigin) {
        this(json,baseUrl,passportKey,intervalMillis,salesOrigin,java.time.Clock.systemUTC());
    }
    ManyibaoClient(JsonMapper json,String baseUrl,String passportKey,long intervalMillis,String salesOrigin,java.time.Clock clock) {
        this(json,baseUrl,passportKey,intervalMillis,salesOrigin,clock,null);
    }
    ManyibaoClient(JsonMapper json,String baseUrl,String passportKey,long intervalMillis,String salesOrigin,
            java.time.Clock clock,ManyibaoProxyPool proxies) {
        this.clock=clock;
        URI bi=URI.create(salesOrigin);
        if (!(salesOrigin.equals("https://hkbi2.whocool.cn") || ("http".equals(bi.getScheme()) && "127.0.0.1".equals(bi.getHost())
                && bi.getUserInfo()==null && bi.getRawQuery()==null && bi.getFragment()==null && bi.getPath().isEmpty())))
            throw new IllegalArgumentException("销售接口的源地址无效");
        this.salesOrigin=salesOrigin;
        URI target = URI.create(baseUrl);
        boolean production = "https".equals(target.getScheme()) && "mobile.whocool.cn".equals(target.getHost()) && target.getPort() == -1;
        boolean test = "http".equals(target.getScheme()) && "127.0.0.1".equals(target.getHost());
        if ((!production && !test) || target.getRawQuery() != null || target.getUserInfo() != null
                || !(target.getPath().isEmpty() || target.getPath().equals("/"))) throw new IllegalArgumentException("盘点接口的源地址无效");
        // 上游JSON小数直接构建DecimalNode，避免先经double舍入再转BigDecimal。
        this.json = json.rebuild()
                .enable(tools.jackson.databind.cfg.JsonNodeFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .disable(tools.jackson.databind.cfg.JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
                .build();
        this.parser=new ManyibaoResponseParser(this.json);
        this.baseUrl = baseUrl.replaceAll("/$", "");
        this.passportKey = passportKey;
        this.intervalMillis = Math.max(0, intervalMillis);
        if (production && proxies == null) throw new IllegalArgumentException("满意堡 HTTPS 请求需要配置代理池");
        this.proxies = proxies;
        this.testHttp = proxies == null ? HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15))
                .version(HttpClient.Version.HTTP_1_1).followRedirects(HttpClient.Redirect.NEVER)
                .proxy(HttpClient.Builder.NO_PROXY).build() : null;
    }

    public synchronized List<InventoryModels.Summary> recent(ManyibaoAccount account, String password) {
        return page(account, password, 1).items();
    }

    public synchronized PageView<InventoryModels.Summary> page(ManyibaoAccount account, String password, int page) {
        return withProxy(account, () -> inventoryPage(account,password,page));
    }
    private PageView<InventoryModels.Summary> inventoryPage(ManyibaoAccount account,String password,int page) {
        if (page < 1) throw new IllegalArgumentException("盘点查询页码无效");
        Session session = session(account, password);
        Reply result = authenticatedReply(account, session, password, LIST, ordered("stockType", "month_inventory",
                "page", ordered("pageSize", 10, "currentPage", page), "desc", "id"));
        JsonNode data = result.node().path("data");
        JsonNode records = data.path("records");
        if (!records.isArray() || records.size() > 10) throw malformed();
        long total = data.path("total").asLong(-1);
        if (total < 0 || data.path("size").asInt(-1) != 10 || data.path("current").asInt(-1) != page
                || data.path("pages").asLong(-1) != (total + 9) / 10
                || records.size() != Math.min(10L, Math.max(0L, total - ((long)page - 1) * 10))) throw malformed();
        List<InventoryModels.Summary> summaries = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (JsonNode record : records) {
            var summary = parser.inventorySummary(record, session.storeId(), false, result.rawJson());
            if (!ids.add(summary.remoteId())) throw malformed();
            summaries.add(summary);
        }
        return new PageView<>(summaries, total, page, 10, result.rawJson());
    }

    public synchronized InventoryModels.Snapshot detail(ManyibaoAccount account, String password, String remoteId) {
        return withProxy(account, () -> inventoryDetail(account,password,remoteId));
    }
    private InventoryModels.Snapshot inventoryDetail(ManyibaoAccount account,String password,String remoteId) {
        if (!remoteId.matches("[0-9]{1,32}")) throw malformed();
        Session session = session(account, password);
        Reply reply = authenticatedReply(account, session, password, DETAIL,
                ordered("id", remoteId, "operationType", "查看"));
        return parser.inventory(reply.rawJson(), session.storeId(), remoteId);
    }

    public synchronized PageView<DemandModels.Delivery> demandPage(ManyibaoAccount account, String password, int page) {
        return withProxy(account, () -> fetchDemandPage(account,password,page));
    }
    private PageView<DemandModels.Delivery> fetchDemandPage(ManyibaoAccount account,String password,int page) {
        if (page < 1 || page > 500) throw new IllegalArgumentException("需求查询页码无效");
        Session session = session(account, password);
        Reply reply = authenticatedReply(account, session, password, DEMAND_LIST, ordered("billType", "YQS,DQS",
                "page", ordered("pageSize", 30, "currentPage", page)));
        JsonNode data = reply.node().path("data");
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
        return new PageView<>(items, total, page, 30, reply.rawJson());
    }

    public synchronized PageView<DemandModels.Delivery> driverPage(ManyibaoAccount account,String password,int page,
            LocalDate startDate,LocalDate endDate) {
        return withProxy(account,() -> {
            if (page < 1 || page > 500) throw new IllegalArgumentException("驾驶舱查询页码无效");
            Session session = session(account,password);
            var body = ordered("page",ordered("pageSize",30,"currentPage",page));
            if (startDate != null) {
                body.put("deliveryDateBegin",startDate.toString());
                body.put("deliveryDateEnd",endDate.toString());
            }
            body.put("evaluationStatus","");
            Reply reply = authenticatedReply(account, session, password, DRIVER_LIST, body);
            return parser.driverPage(reply.rawJson(), session.storeId(), page, startDate, endDate);
        });
    }

    /** 实时获取单张司机货单的原件，登录门店须与已查询的货单一致。 */
    public synchronized byte[] driverPdf(ManyibaoAccount account, String password, DemandModels.Delivery requested) {
        if (!requested.id().matches(DemandModels.DRIVER_PREFIX + "[0-9]{1,32}")) throw malformedDemand();
        var id = new BigInteger(requested.id().substring(DemandModels.DRIVER_PREFIX.length()));
        // 原生 PDF 接口要求 JSON 数字 ID，与明细接口的字符串 ID 不同。
        var body = ordered("id", id);
        return withProxy(account, () -> {
            Session original = session(account, password);
            if (!original.storeId().equals(requested.storeId())) throw malformedDemand();
            return authenticatedRequest(account, original, password,
                    token -> requestNative(account.id(), DRIVER_PDF, body, token, SALES_USER_AGENT, this::readDriverPdf));
        });
    }

    private List<DemandModels.Detail> fetchDriverDetails(ManyibaoAccount account,String password,DemandModels.Delivery requested) {
        String id = requested.id().substring(DemandModels.DRIVER_PREFIX.length());
        if (!id.matches("[0-9]{1,32}")) throw malformedDemand();
        Session session = session(account,password);
        if (!session.storeId().equals(requested.storeId())) throw malformedDemand();
        Reply reply = authenticatedReply(account, session, password, DRIVER_DETAIL, ordered("id", id));
        return List.of(parser.driverDetail(reply.rawJson(), requested));
    }

    public synchronized List<DemandModels.Detail> demandDetails(ManyibaoAccount account, String password, DemandModels.Delivery requested) {
        return withProxy(account, () -> requested.usesDriverDetails()
            ? fetchDriverDetails(account,password,requested) : fetchDemandDetails(account,password,requested));
    }
    private List<DemandModels.Detail> fetchDemandDetails(ManyibaoAccount account,String password,DemandModels.Delivery requested) {
        if (!requested.id().matches("[0-9]{1,32}")) throw malformedDemand();
        Session session = session(account,password);
        if (!session.storeId().equals(requested.storeId())) throw malformedDemand();
        boolean single = !requested.usesMergedDetails();
        var body = ordered("id", requested.id());
        Reply reply = authenticatedReply(account, session, password, single ? DEMAND_SINGLE : DEMAND_MERGED, body);
        JsonNode data = reply.node().path("data");
        JsonNode initialRows = data.path("list");
        if (!single && data.path("mergeInfoList").isEmpty() && initialRows.isArray()
                && (initialRows.isEmpty() || (initialRows.size()==1 && initialRows.get(0).isNull()))) {
            // 合并接口没有明细时，缓存单单接口实际返回的正文。
            reply = authenticatedReply(account, session, password, DEMAND_SINGLE, body);
            single = true;
        }
        return parser.demand(reply.rawJson(), requested, single);
    }

    private ApiException malformedDemand() {
        return new ApiException(HttpStatus.BAD_GATEWAY, "MANYIBAO_INVALID_DEMAND_DATA", "满意堡返回的要货数据不完整或门店不匹配，请刷新后重试");
    }
    /** 起止日均包含在查询范围内，两个参数均为 {@code null} 时沿用无日期的请求正文。 */
    public synchronized PageView<ScrapModels.Bill> scrapPage(ManyibaoAccount account, String password, int page,
            LocalDate startDate, LocalDate endDate) {
        if (page < 1 || page > 1500) throw new IllegalArgumentException("报废查询页码无效");
        if ((startDate == null) != (endDate == null) || (startDate != null && startDate.isAfter(endDate))) {
            throw new IllegalArgumentException("报废查询日期范围无效");
        }
        return withProxy(account, () -> fetchScrapPage(account, password, page, startDate, endDate));
    }

    private PageView<ScrapModels.Bill> fetchScrapPage(ManyibaoAccount account, String password, int page,
            LocalDate startDate, LocalDate endDate) {
        Session session = session(account, password);
        var body = ordered("page", ordered("pageSize", 10, "currentPage", page),
                "auditStatusName", "单据状态", "scrapType", 1);
        // 小程序仅在选定日期时加入这两个字段，并按原生顺序生成签名。
        if (startDate != null) {
            body.put("billDate", startDate.toString());
            body.put("billDate2", endDate.toString());
        }
        Reply reply = authenticatedReply(account, session, password, SCRAP_LIST, body);
        JsonNode data = reply.node().path("data");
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
                if (!ids.add(bill.id()) || (startDate != null
                        && (bill.billDate().isBefore(startDate) || bill.billDate().isAfter(endDate)))) {
                    throw malformedScrap();
                }
                items.add(bill);
            }
            return new PageView<>(items, total, page, 10, reply.rawJson());
        } catch (RuntimeException error) { throw malformedScrap(); }
    }

    public synchronized ScrapModels.Catalog scrapCatalog(ManyibaoAccount account,String password) {
        return withProxy(account, () -> fetchScrapCatalog(account,password));
    }
    private ScrapModels.Catalog fetchScrapCatalog(ManyibaoAccount account,String password) {
        Session session=session(account,password);
        Reply reply = authenticatedReply(account, session, password, SCRAP_CATALOG, ordered());
        return parser.scrapCatalog(reply.rawJson());
    }

    public synchronized ScrapModels.Detail scrapDetail(ManyibaoAccount account,String password,ScrapModels.Bill requested) {
        return withProxy(account, () -> fetchScrapDetail(account,password,requested));
    }
    private ScrapModels.Detail fetchScrapDetail(ManyibaoAccount account,String password,ScrapModels.Bill requested) {
        if(!requested.id().matches("[0-9]{1,32}")) throw malformedScrap();
        Session session=session(account,password);
        if(!session.storeId().equals(requested.storeId())) throw malformedScrap();
        Reply reply = authenticatedReply(account, session, password, SCRAP_DETAIL, ordered("id", requested.id()));
        return parser.scrap(reply.rawJson(), requested);
    }

    private ApiException malformedScrap() { return new ApiException(HttpStatus.BAD_GATEWAY,"MANYIBAO_INVALID_SCRAP_DATA","满意堡返回的报废数据不完整或门店不匹配，请刷新后重试"); }

    /** 按账号复用BI会话；每次点击重新确认门店、权限并请求销售报表，不缓存结果。 */
    public synchronized com.wallace.whocool.vo.SalesModels.Report sales(ManyibaoAccount account, String password,
            LocalDate start, LocalDate end) {
        return salesWithScope(account,password,start,end).report();
    }
    public record SalesCacheScope(CacheIdentity identity, Map<String,String> reportContext) { }
    public record ScopedSales(com.wallace.whocool.vo.SalesModels.Report report, SalesCacheScope scope) { }

    public synchronized SalesCacheScope salesCacheScope(ManyibaoAccount account, String password) {
        return withProxy(account, () -> salesScope(authorizeSales(account,password)));
    }

    public synchronized ScopedSales salesWithScope(ManyibaoAccount account, String password, LocalDate start, LocalDate end) {
        return withProxy(account, () -> fetchSales(account,password,start,end));
    }

    private static SalesCacheScope salesScope(Map<String,String> context) {
        return new SalesCacheScope(new CacheIdentity(context.get("userId"),context.get("organId")),Map.copyOf(context));
    }

    private Map<String,String> authorizeSales(ManyibaoAccount account, String password) {
        Session current=session(account,password);
        // 不经过原始响应缓存通道，BI仅接收当前用户的必要查询字段。
        JsonNode profile=salesMobileRequest(account,current,password,PROFILE,null).path("data").path("loginUser").path("sysUser");
        current=session(account,password);
        var context=SalesReportProtocol.context(profile,current.storeId(),account.username());
        if (!SalesReportProtocol.authorized(salesMobileRequest(account,current,password,SALES_MODULES,ordered("language","zh")).path("data"))) {
            salesSessions.remove(account.id());
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,"SALES_NOT_AUTHORIZED","当前账号没有可用的菜品销售报表，请确认报表权限");
        }
        return context;
    }

    private ScopedSales fetchSales(ManyibaoAccount account,String password,LocalDate start,LocalDate end) {
        if (start==null || end==null || start.getYear()<2000 || end.getYear()>2099 || start.isAfter(end))
            throw new ApiException(HttpStatus.BAD_REQUEST,"INVALID_SALES_RANGE","请选择有效的日期范围");
        var context=authorizeSales(account,password);
        var current=session(account,password);
        String query=context.entrySet().stream().map(e->java.net.URLEncoder.encode(e.getKey(),StandardCharsets.UTF_8)
                +"="+java.net.URLEncoder.encode(e.getValue(),StandardCharsets.UTF_8).replace("+","%20")).collect(java.util.stream.Collectors.joining("&"));
        String referer=salesOrigin+SalesReportProtocol.DASHBOARD+"?"+query;
        var cached=salesSessions.get(account.id());
        boolean reused=cached!=null && cached.mobile()==current && cached.context().equals(context)
                && clock.instant().isBefore(cached.expires()) && salesCookiesValid(cached);
        if (!reused) salesSessions.remove(account.id());
        var bi=reused ? cached : openSalesSession(account.id(),current,context,referer);
        try {
            return new ScopedSales(fetchSalesReport(account.id(),bi,referer,start,end),salesScope(context));
        } catch(ApiException error) {
            // 仅已复用会话明确认证或CSRF失效时重建一次；限流、网络及业务错误不自动重试。
            if(reused && (error.code().equals("SALES_AUTH_REJECTED") || error.code().equals("SALES_CSRF_REJECTED")))
                return new ScopedSales(fetchSalesReport(account.id(),openSalesSession(account.id(),current,context,referer),referer,start,end),salesScope(context));
            throw error;
        }
    }

    private SalesSession openSalesSession(long accountId,Session mobile,Map<String,String> context,String referer) {
        var cookies=new java.net.CookieManager(null,java.net.CookiePolicy.ACCEPT_ORIGINAL_SERVER);
        String csrf=SalesReportProtocol.csrf(biRequest(accountId,SalesReportProtocol.DASHBOARD,referer,null,null,cookies));
        return new SalesSession(mobile,java.util.Collections.unmodifiableMap(new LinkedHashMap<>(context)),cookies,csrf,salesCookieNames(cookies),clock.instant().plus(SALES_SESSION_IDLE));
    }

    private com.wallace.whocool.vo.SalesModels.Report fetchSalesReport(long accountId,SalesSession bi,String referer,
            LocalDate start,LocalDate end) {
        try {
            String chartReferer=referer+"&conditions="+java.net.URLEncoder.encode(json.writeValueAsString(
                    SalesReportProtocol.refererConditions(start,end)),StandardCharsets.UTF_8).replace("+","%20");
            String raw=biRequest(accountId,SalesReportProtocol.CHART,chartReferer,SalesReportProtocol.payload(bi.context(),start,end),bi.csrf(),bi.cookies());
            var report=SalesReportProtocol.parse(json.readTree(raw),start,end);
            salesSessions.entrySet().removeIf(entry->!clock.instant().isBefore(entry.getValue().expires()));
            if(salesSessions.size()>=512 && !salesSessions.containsKey(accountId)) salesSessions.clear();
            // 本地2小时无操作清理；Cookie本身的服务器有效期由CookieManager单独遵守。
            salesSessions.put(accountId,new SalesSession(bi.mobile(),bi.context(),bi.cookies(),bi.csrf(),bi.cookieNames(),clock.instant().plus(SALES_SESSION_IDLE)));
            return new com.wallace.whocool.vo.SalesModels.Report(report.startDate(),report.endDate(),report.fetchedAt(),report.rows(),raw);
        } catch(ApiException error) {
            if(Set.of("SALES_AUTH_REJECTED","SALES_CSRF_REJECTED").contains(error.code())) salesSessions.remove(accountId);
            throw error;
        } catch(Exception error) {
            throw SalesReportProtocol.invalid();
        }
    }

    private static Set<String> salesCookieNames(java.net.CookieManager cookies) {
        return cookies.getCookieStore().getCookies().stream().filter(cookie->!cookie.hasExpired())
                .map(java.net.HttpCookie::getName).collect(java.util.stream.Collectors.toSet());
    }
    private static boolean salesCookiesValid(SalesSession session) {
        return salesCookieNames(session.cookies()).containsAll(session.cookieNames());
    }
    private JsonNode salesMobileRequest(ManyibaoAccount account,Session session,String password,String path,Object body) {
        return authenticatedReply(account,session,password,path,body,SALES_USER_AGENT).node();
    }

    private String biRequest(long accountId,String path,String referer,Object payload,String csrf,java.net.CookieManager cookies) {
        if (!path.equals(SalesReportProtocol.DASHBOARD) && !path.equals(SalesReportProtocol.CHART))
            throw new IllegalArgumentException("不支持该销售接口");
        rejectDuringCooldown("销售报表");
        URI uri=URI.create(payload==null ? referer : salesOrigin+path);
        try {
            long wait=nextRequestAt-System.currentTimeMillis();
            if(wait>0) Thread.sleep(wait);
            // 原始BI抓包使用HTTP/1.1；与移动端HTTP/2分别设置。
            var builder=HttpRequest.newBuilder(uri).version(HttpClient.Version.HTTP_1_1).timeout(Duration.ofSeconds(30))
                    .header("User-Agent",SALES_USER_AGENT+" miniProgram/wxa143c11ac11ddcf1")
                    .header("Accept-Encoding","gzip, deflate, br").header("Accept-Language","zh-CN,zh;q=0.9");
            cookies.get(uri,Map.of()).forEach((key,values)->values.forEach(value->builder.header(key,value)));
            if(payload==null) builder.header("Upgrade-Insecure-Requests","1")
                    .header("Accept","text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/wxpic,image/webp,image/apng,*/*;q=0.8,application/signed-exchange;v=b3;q=0.7")
                    .header("Sec-Fetch-Site","none").header("Sec-Fetch-Mode","navigate")
                    .header("Sec-Fetch-User","?1").header("Sec-Fetch-Dest","document").GET();
            else builder.header("Content-Type","application/json;charset=UTF-8").header("csrf-token",csrf)
                    .header("Accept","application/json, text/plain, */*").header("Origin",salesOrigin).header("Referer",referer)
                    .header("Sec-Fetch-Site","same-origin").header("Sec-Fetch-Mode","cors").header("Sec-Fetch-Dest","empty")
                    .header("sugar-company", "").header("share-lang", "")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload),StandardCharsets.UTF_8));
            var response=send(accountId,builder.build(),ignored->new LimitedHttpBody(32 * 1024 * 1024));
            cookies.put(uri,response.headers().map());
            if (response.statusCode() == 429) {
                throw startCooldown("销售报表", response);
            }
            if(response.statusCode()==401)
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,"SALES_AUTH_REJECTED","销售报表会话已失效，请重新获取");
            if(response.statusCode()==403) {
                // 普通403是权限不足，不能一律当作CSRF过期。
                String code="";
                try { code=json.readTree(decode(response.body(),response.headers().firstValue("Content-Encoding").orElse(""),32*1024*1024)).path("code").asString(""); }
                catch(Exception ignored) { }
                if(Set.of("EBADCSRFTOKEN","INVALID_CSRF_TOKEN").contains(code))
                    throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,"SALES_CSRF_REJECTED","销售报表校验已失效，请重新获取");
                throw new ApiException(HttpStatus.FORBIDDEN,"SALES_FORBIDDEN","当前账号无权访问销售报表，请确认权限");
            }
            if(response.statusCode()!=200) throw SalesReportProtocol.invalid();
            return new String(decode(response.body(),response.headers().firstValue("Content-Encoding").orElse(""),32*1024*1024),StandardCharsets.UTF_8);
        } catch(ApiException error) { throw error; }
        catch(InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,"MANYIBAO_CANCELLED","销售查询已中断，请重试");
        } catch(Exception error) {
            throw new ApiException(HttpStatus.BAD_GATEWAY,"SALES_NETWORK_ERROR","销售报表请求未完成，请稍后重试");
        } finally { nextRequestAt=Math.max(nextRequestAt,System.currentTimeMillis()+quietIntervalMillis()); }
    }

    public record CacheIdentity(String userId, String storeId) { }

    public synchronized CacheIdentity cacheIdentity(ManyibaoAccount account, String password, String expectedStore) {
        return withProxy(account, () -> {
            var active = session(account,password);
            if (!expectedStore.equals(active.storeId()))
                throw new ApiException(HttpStatus.CONFLICT,"MANYIBAO_STORE_CHANGED","满意堡账号所属门店已变化，请重新获取");
            return new CacheIdentity(active.userId(),active.storeId());
        });
    }

    public synchronized void confirmCacheIdentity(ManyibaoAccount account, String password, CacheIdentity expected) {
        if (!expected.equals(cacheIdentity(account,password,expected.storeId())))
            throw new ApiException(HttpStatus.CONFLICT,"MANYIBAO_ACCOUNT_CHANGED","满意堡账号身份已变化，请重新获取");
    }

    private Session session(ManyibaoAccount account, String password) {
        Instant now=clock.instant();
        var stale=sessionAccess.entrySet().stream().filter(entry->!now.isBefore(entry.getValue().plus(MOBILE_SESSION_IDLE)))
                .map(Map.Entry::getKey).toList();
        stale.forEach(this::forgetSession);
        salesSessions.entrySet().removeIf(entry->!now.isBefore(entry.getValue().expires()));
        Session current = sessions.get(account.id());
        if (current != null && current.owner() == account.ownerId() && current.username().equals(account.username())
                && current.ciphertext().equals(account.passwordCiphertext())) {
            sessionAccess.put(account.id(),now);
            return current;
        }
        forgetSession(account.id());
        JsonNode login = request(account.id(),LOGIN, ordered("passWord", password, "userName", account.username(),
                "code", placeholderCode()), null);
        String token = text(login.path("data"), "token", 16384, true);
        JsonNode profile = request(account.id(),PROFILE, null, token).path("data").path("loginUser").path("sysUser");
        if (!profile.isObject() || !identifier(profile.path("id"))) throw malformed();
        String username = text(profile, "username", 256, false);
        if (!username.isEmpty() && !username.equals(account.username())) throw malformed();
        String storeId = profile.path("storeId").asString("");
        if (!storeId.matches("[0-9]{1,32}") || new BigDecimal(storeId).signum() <= 0) throw malformed();
        current = new Session(account.ownerId(), account.username(), account.passwordCiphertext(), token, profile.path("id").asString(), storeId);
        if (sessions.size() >= 512) { sessions.clear(); sessionAccess.clear(); salesSessions.clear(); }
        sessions.put(account.id(), current);
        sessionAccess.put(account.id(),clock.instant());
        return current;
    }

    private void forgetSession(long accountId) {
        sessions.remove(accountId); sessionAccess.remove(accountId); salesSessions.remove(accountId);
    }

    /** 所有远端操作均为只读查询；换代理时重建整个登录及 BI 会话，最多尝试三个代理。 */
    private <T> T withProxy(ManyibaoAccount account,java.util.function.Supplier<T> operation) {
        for (int attempt = 0; ; attempt++) {
            try { return operation.get(); }
            catch (ApiException error) {
                if (!ManyibaoProxyPool.FAILED.equals(error.code())) throw error;
                forgetSession(account.id());
                if (attempt >= 2) throw error;
            }
        }
    }

    private <T> HttpResponse<T> send(long accountId,HttpRequest request,HttpResponse.BodyHandler<T> handler)
            throws IOException,InterruptedException {
        if (proxies != null) return proxies.send(accountId,request,handler);
        URI uri=request.uri();
        if (!"http".equals(uri.getScheme()) || !"127.0.0.1".equals(uri.getHost()))
            throw new IllegalArgumentException("直连请求仅支持通过回环地址进行协议测试");
        return testHttp.send(request,handler);
    }
    private Reply authenticatedReply(ManyibaoAccount account, Session original, String password,
            String path, Object body) {
        return authenticatedReply(account, original, password, path, body,
                driverPath(path) ? SALES_USER_AGENT : USER_AGENT);
    }
    private Reply authenticatedReply(ManyibaoAccount account,Session original,String password,String path,Object body,String userAgent) {
        return authenticatedRequest(account, original, password,
                token -> requestReply(account.id(), path, body, token, userAgent));
    }

    private <T> T authenticatedRequest(ManyibaoAccount account, Session original, String password, Function<String, T> request) {
        Session active=session(account,password);
        for(int attempt=0; ;attempt++) {
            if(!original.storeId().equals(active.storeId()) || !original.userId().equals(active.userId())) {
                forgetSession(account.id());
                throw new ApiException(HttpStatus.CONFLICT,"MANYIBAO_STORE_CHANGED","满意堡账号所属门店已变化，请重新获取");
            }
            try { return request.apply(active.token()); }
            catch(ApiException error) {
                if(!error.code().equals("MANYIBAO_SESSION_EXPIRED")) throw error;
                forgetSession(account.id());
                if(attempt!=0) throw error;
                active=session(account,password);
            }
        }
    }

    // Profile taken from the successful native mini-program captures in out/ (version 376).
    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/144.0.0.0 Safari/537.36 MicroMessenger/7.0.20.1781(0x6700143B) NetType/WIFI MiniProgramEnv/Windows WindowsWechat/WMPF WindowsWechat(0x63090a13) UnifiedPCWindowsWechat(0xf2541d41) XWEB/25560";
    // 最新销售原始抓包：out/20261030-022129-ca6fa544；仅更新销售链路，其他模块保留自身原始契约。
    private static final String SALES_USER_AGENT = USER_AGENT.replace("0xf2541d41","0xf2541f38").replace("XWEB/25560","XWEB/25799");
    private static final String REFERER = "https://servicewechat.com/wxa143c11ac11ddcf1/376/page-frame.html";
    private static final String DRIVER_REFERER = "https://servicewechat.com/wxa143c11ac11ddcf1/380/page-frame.html";
    private static boolean driverPath(String path) { return path.equals(DRIVER_LIST) || path.equals(DRIVER_DETAIL) || path.equals(DRIVER_PDF); }

    private JsonNode request(long accountId,String path,Object body,String token) {return requestReply(accountId,path,body,token).node();}
    private Reply requestReply(long accountId,String path, Object body, String token) {
        return requestReply(accountId,path,body,token,USER_AGENT);
    }
    private Reply requestReply(long accountId,String path, Object body, String token,String userAgent) {
        return requestNative(accountId, path, body, token, userAgent, (mediaType, bytes) -> readReply(path, bytes));
    }

    private <T> T requestNative(long accountId, String path, Object body, String token, String userAgent,
            BiFunction<String, byte[], T> read) {
        if (!ALLOWED.contains(path)) throw new IllegalArgumentException("不支持该满意堡接口");
        rejectDuringCooldown("满意堡");
        try {
            long wait = nextRequestAt - System.currentTimeMillis();
            if (wait > 0) Thread.sleep(wait);
            var builder = HttpRequest.newBuilder(URI.create(baseUrl + path + "?" + signedQuery(Instant.now().getEpochSecond())))
                    .timeout(Duration.ofSeconds(15)).header("language", "zh").header("User-Agent", userAgent)
                    .header("xweb_xhr", "1").header("Content-Type", "application/json").header("Accept", "*/*")
                    .header("Sec-Fetch-Site", "cross-site").header("Sec-Fetch-Mode", "cors").header("Sec-Fetch-Dest", "empty")
                    .header("Referer", driverPath(path)?DRIVER_REFERER:REFERER).header("Accept-Encoding", "gzip, deflate, br")
                    .header("Accept-Language", "zh-CN,zh;q=0.9").header("Priority", "u=1, i");
            if (token != null) builder.header("x-token-mini", token).header("x-token", token);
            if (body == null) builder.GET();
            else builder.POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body), StandardCharsets.UTF_8));
            var response = send(accountId,builder.build(), ignored -> new LimitedHttpBody(32 * 1024 * 1024));
            if (baseUrl.startsWith("https:") && response.version() != HttpClient.Version.HTTP_2)
                throw new ApiException(HttpStatus.BAD_GATEWAY, "MANYIBAO_PROTOCOL_MISMATCH", "满意堡未协商到小程序使用的HTTP/2协议，请稍后重试");
            int status = response.statusCode();
            if (status == 429) {
                throw startCooldown("满意堡", response);
            }
            if (status == 401) throw expired(path);
            if (status == 403) throw new ApiException(HttpStatus.FORBIDDEN,"MANYIBAO_FORBIDDEN","当前账号无权访问该满意堡功能，请确认权限");
            if (status != 200) throw new ApiException(HttpStatus.BAD_GATEWAY, "MANYIBAO_UNAVAILABLE", "满意堡服务暂不可用，请稍后重试");
            int limit = path.equals(LOGIN) ? 2 * 1024 * 1024 : 32 * 1024 * 1024;
            byte[] bytes = decode(response.body(), response.headers().firstValue("Content-Encoding").orElse(""), limit);
            String contentType = response.headers().firstValue("Content-Type").orElse("");
            String mediaType = contentType.split(";", 2)[0].strip();
            return read.apply(mediaType, bytes);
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

    private Reply readReply(String path, byte[] bytes) {
        JsonNode decoded = json.readTree(bytes);
        if (!decoded.isObject()) throw malformed();
        String code = decoded.path("code").asString("");
        if (code.equals("401")) throw expired(path);
        if (code.equals("403")) throw new ApiException(HttpStatus.FORBIDDEN, "MANYIBAO_FORBIDDEN", "当前账号无权访问该满意堡功能，请确认权限");
        if (!code.equals("200")) {
            if (path.equals(LOGIN)) throw rejected(path);
            throw new ApiException(HttpStatus.BAD_GATEWAY, "MANYIBAO_BUSINESS_REJECTED", "满意堡业务请求未通过，请检查权限或稍后重试");
        }
        return new Reply(decoded, new String(bytes, StandardCharsets.UTF_8));
    }

    private byte[] readDriverPdf(String mediaType, byte[] bytes) {
        // PDF 接口也可能返回 JSON 业务错误，沿用普通请求的鉴权与重试语义。
        if ("application/json".equalsIgnoreCase(mediaType)) readReply(DRIVER_PDF, bytes);
        String signature = new String(bytes, 0, Math.min(5, bytes.length), StandardCharsets.US_ASCII);
        if (!"application/pdf".equalsIgnoreCase(mediaType) || !"%PDF-".equals(signature)) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "MANYIBAO_INVALID_DRIVER_PDF", "满意堡未返回有效的货单 PDF，请稍后重试");
        }
        return bytes;
    }

    private ApiException startCooldown(String service, HttpResponse<?> response) {
        String retryAfter = response.headers().firstValue("Retry-After").orElse("");
        int seconds = 60;
        if (retryAfter.matches("[0-9]+")) {
            seconds = retryAfter.length() > 8 ? 300 : Math.clamp(Integer.parseInt(retryAfter), 60, 300);
        }
        rateLimitUntilNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        return rateLimitError(service, seconds);
    }

    private void rejectDuringCooldown(String service) {
        if (rateLimitUntilNanos == 0) {
            return;
        }

        // 冷却期用单调时钟计算，并立即拒绝，避免持锁睡眠阻塞其他调用。
        long remaining = rateLimitUntilNanos - System.nanoTime();
        if (remaining > 0) {
            long seconds = TimeUnit.NANOSECONDS.toSeconds(remaining - 1) + 1;
            throw rateLimitError(service, seconds);
        }
        rateLimitUntilNanos = 0;
    }

    private ApiException rateLimitError(String service, long seconds) {
        return new ApiException(HttpStatus.TOO_MANY_REQUESTS, "MANYIBAO_RATE_LIMITED",
                service + "要求暂停请求，请至少" + seconds + "秒后重试");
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
                    default -> throw new IOException("不支持该响应编码");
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
    private ApiException expired(String path) {
        return path.equals(LOGIN) ? rejected(path) : new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,
                "MANYIBAO_SESSION_EXPIRED","满意堡登录已失效，请重新获取");
    }
    private ApiException rejected(String path) {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "MANYIBAO_AUTH_REJECTED", path.equals(LOGIN)
                ? "满意堡登录失败，请检查该账号和密码" : "满意堡登录或业务校验已失效，请重新获取");
    }
    private ApiException malformed() { return new ApiException(HttpStatus.BAD_GATEWAY, "MANYIBAO_INVALID_DATA", "满意堡返回的盘点数据不完整或门店不匹配，未保存本次数据"); }
}
