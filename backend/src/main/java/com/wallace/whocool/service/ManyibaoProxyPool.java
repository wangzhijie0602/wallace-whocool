package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.entity.ManyibaoProxyAddress;
import com.wallace.whocool.entity.ManyibaoProxyBinding;
import com.wallace.whocool.mapper.ManyibaoProxyMapper;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Set;
import java.util.List;
import java.util.Base64;
import java.nio.charset.StandardCharsets;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import javax.net.ssl.SSLContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** 每账号固定代理；业务请求只允许 HTTPS CONNECT，任何故障均不会回退直连。 */
@Component
@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class ManyibaoProxyPool {
    public static final String FAILED = "MANYIBAO_PROXY_FAILED";
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private final ManyibaoProxyMapper bindings;
    private final Function<String,ManyibaoProxyAddress> provider;
    private final Function<Long,String> accountAreas;
    private final Function<ManyibaoProxyAddress, HttpClient> clients;
    private final Predicate<ManyibaoProxyAddress> validAddress;
    private final ManyibaoPasswordCipher cipher;
    private final String providerKey;
    private io.micrometer.core.instrument.Timer preparation;

    @Autowired
    void bindMetrics(io.micrometer.core.instrument.MeterRegistry registry) {
        preparation = registry.timer("manyibao.request.duration", "phase", "proxy");
    }

    private final ManyibaoAccountCache<Route> routes = new ManyibaoAccountCache<>(128, Route::new, Route::discard);

    private static final class Route {
        private Connection cached;

        void discard() {
            if (cached != null) cached.client().shutdown();
            cached = null;
        }
    }

    private record Connection(ManyibaoProxyBinding binding,HttpClient client,String proxyAuthorization) {
        @Override public String toString() {return "ManyibaoProxyConnection[redacted]";}
    }

    @Autowired
    public ManyibaoProxyPool(ManyibaoProxyMapper bindings, ManyibaoProxyProvider provider,ManyibaoPasswordCipher cipher,ChinaRegions regions) {
        this(bindings,provider::fetch,clientFactory(ManyibaoTls.publicRoots()),ManyibaoProxyProvider::isPublic,cipher,provider.providerKey(),accountId -> {
            var region = bindings.region(accountId);
            if (region == null) throw new ApiException(HttpStatus.BAD_REQUEST,"INVALID_ACCOUNT_REGION","请先选择满意堡账号地区");
            return regions.name(region.provinceCode(), region.cityCode());
        });
    }

    private static Function<ManyibaoProxyAddress,HttpClient> clientFactory(SSLContext tls) {return address->client(address,tls);}

    // 仅供本地测试注入代理及信任库；生产没有信任任意证书或直连的配置入口。
    ManyibaoProxyPool(ManyibaoProxyMapper bindings, Supplier<ManyibaoProxyAddress> provider,
            Function<ManyibaoProxyAddress, HttpClient> clients, Predicate<ManyibaoProxyAddress> validAddress,
            ManyibaoPasswordCipher cipher,String providerKey) {
        this(bindings,ignored -> provider.get(),clients,validAddress,cipher,providerKey,ignored -> "");
    }

    ManyibaoProxyPool(ManyibaoProxyMapper bindings, Function<String,ManyibaoProxyAddress> provider,
            Function<ManyibaoProxyAddress,HttpClient> clients, Predicate<ManyibaoProxyAddress> validAddress,
            ManyibaoPasswordCipher cipher,String providerKey,Function<Long,String> accountAreas) {
        this.bindings = bindings;
        this.provider = provider;
        this.clients = clients;
        this.validAddress = validAddress;
        this.cipher=cipher;
        this.providerKey=providerKey;
        this.accountAreas=accountAreas;
    }

    static HttpClient client(ManyibaoProxyAddress address, SSLContext tls) {
        return HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8))
                .version(HttpClient.Version.HTTP_2).followRedirects(HttpClient.Redirect.NEVER)
                .sslContext(tls).sslParameters(ManyibaoTls.parameters())
                .proxy(ProxySelector.of(address.socketAddress())).build();
    }

    @FunctionalInterface
    interface Dispatch<T> {
        HttpResponse<T> execute(ManyibaoRequestScheduler.Transport<T> transport) throws IOException, InterruptedException;
    }

    // 代理协议测试直接验证隧道，不需要业务层的签名与调度。
    <T> HttpResponse<T> send(long accountId, HttpRequest request, HttpResponse.BodyHandler<T> handler)
            throws InterruptedException {
        validate(accountId, request);
        return exchange(accountId, handler, transport -> transport.send(request));
    }

    private void validate(long accountId, HttpRequest request) {
        if (accountId < 1 || !allowed(request.uri()) || request.headers().firstValue("Proxy-Authorization").isPresent())
            throw new IllegalArgumentException("HTTPS 代理的目标地址或代理凭据不符合要求");
    }

    /** 在发送排队前独立准备账号代理，直到交换结束才允许该账号换绑或释放连接。 */
    public <T> HttpResponse<T> exchange(long accountId, HttpResponse.BodyHandler<T> handler, Dispatch<T> dispatch)
            throws InterruptedException {
        try (var ignored = routes.acquire(accountId)) {
            Route route = routes.current(accountId);
            long start = System.nanoTime();
            Connection connection;
            try {
                connection = connection(accountId, route);
            } finally {
                if (preparation != null) preparation.record(System.nanoTime() - start, java.util.concurrent.TimeUnit.NANOSECONDS);
            }
            try {
                return dispatch.execute(request -> {
                    validate(accountId, request);
                    return transmit(connection, request, handler);
                });
            } catch (IOException error) {
                for (Throwable cause=error; cause!=null; cause=cause.getCause()) {
                    if (cause instanceof LimitedHttpBody.LimitExceeded)
                        throw new ApiException(HttpStatus.BAD_GATEWAY,"MANYIBAO_RESPONSE_TOO_LARGE","满意堡响应超过大小限制，请稍后重试");
                }
                bindings.removeFailed(accountId, connection.binding());
                route.discard();
                throw new ApiException(HttpStatus.BAD_GATEWAY, FAILED, "代理无法安全连接满意堡，请稍后重试");
            }
        }
    }

    private <T> HttpResponse<T> transmit(Connection connection, HttpRequest request,
            HttpResponse.BodyHandler<T> handler) throws IOException, InterruptedException {
        // JDK 将 Proxy-* 头限定在 CONNECT 握手，HTTP/1.1 和 HTTP/2 的源站请求均过滤它们。
        // 不设置 Authenticator，避免源站的 401 挑战触发代理认证或被误判为代理网络故障。
        var outgoing=connection.proxyAuthorization().isEmpty()?request:HttpRequest.newBuilder(request,(name,value)->true)
                .header("Proxy-Authorization",connection.proxyAuthorization()).build();
        var response = ManyibaoHttpExchange.send(connection.client(),outgoing, handler);
        if ("mobile.whocool.cn".equals(request.uri().getHost()) && response.version() != HttpClient.Version.HTTP_2)
            throw new IOException("连接未能协商到所需的 HTTP/2 协议");
        return response;
    }

    private Connection connection(long accountId, Route route) {
        if(providerKey.isBlank()) throw new ApiException(HttpStatus.BAD_GATEWAY,"MANYIBAO_PROXY_ACQUIRE_FAILED","请先配置快代理提取接口");
        String area = accountAreas.apply(accountId);
        String bindingKey = bindingKey(area);
        ManyibaoProxyBinding binding=bindings.find(accountId);
        if(binding!=null && !bindingKey.equals(binding.providerKey())) {
            bindings.removeFailed(accountId,binding);
            route.discard();
            binding=bindings.find(accountId);
        }
        if (binding == null) {
            var candidate = provider.apply(area);
            if (!validAddress.test(candidate)) throw new IllegalStateException("代理地址无效");
            String encrypted=candidate.authenticated()?cipher.encrypt(accountId,context(candidate.host(),candidate.port()),
                    JSON.writeValueAsString(List.of(candidate.username(),candidate.password()))):"";
            bindings.bindIfAbsent(accountId,new ManyibaoProxyBinding(candidate.host(),candidate.port(),encrypted,bindingKey));
            binding=bindings.find(accountId);
        }
        if(binding==null || !bindingKey.equals(binding.providerKey()))
            throw new ApiException(HttpStatus.BAD_GATEWAY,"MANYIBAO_PROXY_ACQUIRE_FAILED","账号代理来源已更改，请重试");
        ManyibaoProxyAddress address=address(accountId,binding);
        if (!validAddress.test(address))
            throw new ApiException(HttpStatus.BAD_GATEWAY, "MANYIBAO_PROXY_ACQUIRE_FAILED", "账号代理配置无效，请检查代理绑定");
        Connection cached = route.cached;
        if (cached != null && cached.binding().equals(binding)) return cached;
        route.discard();
        String authorization=address.authenticated()?"Basic "+Base64.getEncoder()
                .encodeToString((address.username()+":"+address.password()).getBytes(StandardCharsets.ISO_8859_1)):"";
        var created = new Connection(binding, clients.apply(address),authorization);
        route.cached = created;
        return created;
    }

    private String context(String host,int port) {return "proxy:"+providerKey+":"+host+":"+port;}

    private String bindingKey(String area) {
        if (area.isEmpty()) return providerKey; // 旧的测试注入不依赖账号地区。
        try {
            return "kdl:" + java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest((providerKey + ":area:" + area).getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException error) {
            throw new IllegalStateException("无法初始化代理来源标识的摘要算法", error);
        }
    }

    private ManyibaoProxyAddress address(long accountId,ManyibaoProxyBinding binding) {
        if(binding.authCiphertext().isEmpty()) return new ManyibaoProxyAddress(binding.host(),binding.port());
        try {
            var auth=JSON.readTree(cipher.decrypt(accountId,context(binding.host(),binding.port()),binding.authCiphertext()));
            if(!auth.isArray() || auth.size()!=2 || !auth.get(0).isString() || !auth.get(1).isString()
                    || !ManyibaoProxyProvider.validCredentials(auth.get(0).asString(),auth.get(1).asString())) throw new IllegalArgumentException();
            return new ManyibaoProxyAddress(binding.host(),binding.port(),auth.get(0).asString(),auth.get(1).asString());
        } catch(Exception error) {
            throw new ApiException(HttpStatus.BAD_GATEWAY,"MANYIBAO_PROXY_ACQUIRE_FAILED","代理认证无法解密，请检查密钥配置");
        }
    }

    private static boolean allowed(URI uri) {
        return "https".equals(uri.getScheme()) && Set.of("mobile.whocool.cn", "hkbi2.whocool.cn").contains(uri.getHost())
                && (uri.getPort() == -1 || uri.getPort() == 443) && uri.getUserInfo() == null && uri.getFragment() == null;
    }

    /** 停止接受新请求，已借出的连接在最后一个使用者归还后关闭。 */
    @PreDestroy
    public void shutdown() {
        routes.shutdown();
    }
}
