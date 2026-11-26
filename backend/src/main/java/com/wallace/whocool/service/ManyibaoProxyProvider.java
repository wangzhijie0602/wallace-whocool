package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.entity.ManyibaoProxyAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HashMap;
import java.util.HexFormat;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import jakarta.annotation.PreDestroy;

/** 快代理提取接口始终 HTTPS 直连，只接收代理资料，不发送满意堡业务信息。 */
@Component
public class ManyibaoProxyProvider {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private static final int MAX_BODY=16*1024;
    private final URI api;
    private final HttpClient http;
    private final String providerKey;

    /**
     * 从启动配置读取快代理提取地址。
     *
     * @param api 快代理提取接口的完整 HTTPS URL
     * @throws IllegalArgumentException 地址缺失或不符合快代理接口要求
     */
    @Autowired
    public ManyibaoProxyProvider(@Value("${app.manyibao.proxy.api-url:}") String api) {
        this(configuredApi(api),HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .sslContext(ManyibaoTls.publicRoots()).sslParameters(ManyibaoTls.parameters())
                .followRedirects(HttpClient.Redirect.NEVER).proxy(HttpClient.Builder.NO_PROXY).build(),false);
    }

    ManyibaoProxyProvider(URI api,HttpClient http) { this(api,http,true); }

    private ManyibaoProxyProvider(URI api,HttpClient http,boolean loopbackTest) {
        this.api=api;
        this.http=http;
        boolean test=loopbackTest && "http".equals(api.getScheme()) && "127.0.0.1".equals(api.getHost());
        boolean production="https".equals(api.getScheme()) && "dps.kdlapi.com".equals(api.getHost())
                && (api.getPort()==-1 || api.getPort()==443)
                && ("/api/getdps/".equals(api.getPath()) || "/api/getdps".equals(api.getPath()));
        if((!test && !production) || api.getUserInfo()!=null || api.getFragment()!=null)
            throw new IllegalArgumentException("快代理提取接口必须使用官方 HTTPS 地址");
        try {
            var query=new HashMap<String,String>();
            if(api.getRawQuery()!=null) for(String pair:api.getRawQuery().split("&")) {
                var parts=pair.split("=",2);
                String name=URLDecoder.decode(parts[0],StandardCharsets.UTF_8);
                String value=parts.length==2?URLDecoder.decode(parts[1],StandardCharsets.UTF_8):"";
                if(query.putIfAbsent(name,value)!=null) throw new IllegalArgumentException();
            }
            if(!test && (query.getOrDefault("secret_id","").isBlank() || query.getOrDefault("signature","").isBlank()
                    || !"1".equals(query.get("num")) || !"json".equals(query.get("format"))))
                throw new IllegalArgumentException();
            providerKey="kdl:"+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(query.getOrDefault("secret_id","loopback-test").getBytes(StandardCharsets.UTF_8)));
        } catch(Exception error) {throw new IllegalArgumentException("快代理提取接口参数无效");}
    }

    private static URI configuredApi(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("请配置 MANYIBAO_PROXY_API_URL");
        }
        try {return URI.create(value);}
        catch(Exception error) {throw new IllegalArgumentException("快代理提取接口配置无效");}
    }

    public String providerKey() {return providerKey;}

    @PreDestroy
    public void shutdown() {http.shutdown();}

    URI apiForArea(String area) {
        if (area == null || area.isBlank())
            throw new ApiException(HttpStatus.BAD_REQUEST,"INVALID_ACCOUNT_REGION","请先选择满意堡账号地区");
        // 保留其余参数的原始编码和顺序，只替换area；没有则追加，避免重新编码签名。
        var query = new java.util.ArrayList<String>();
        boolean replaced = false;
        if (api.getRawQuery() != null && !api.getRawQuery().isEmpty()) {
            for (String pair : api.getRawQuery().split("&", -1)) {
                String name = URLDecoder.decode(pair.split("=", 2)[0], StandardCharsets.UTF_8);
                if (name.equals("area")) {
                    if (!replaced) query.add("area=" + URLEncoder.encode(area, StandardCharsets.UTF_8));
                    replaced = true;
                } else query.add(pair);
            }
        }
        if (!replaced) query.add("area=" + URLEncoder.encode(area, StandardCharsets.UTF_8));
        String base = api.toString().split("\\?", 2)[0];
        return URI.create(base + "?" + String.join("&", query));
    }

    public ManyibaoProxyAddress fetch(String area) {
        try {
            var request=HttpRequest.newBuilder(apiForArea(area)).timeout(Duration.ofSeconds(8)).header("Accept","application/json").GET().build();
            var response=ManyibaoHttpExchange.send(http,request,ignored->new LimitedHttpBody(MAX_BODY));
            if(response.statusCode()!=200) throw unavailable();
            return parse(new String(response.body(),StandardCharsets.UTF_8));
        } catch(InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,"MANYIBAO_CANCELLED","代理提取已中断，请重试");
        } catch(Exception error) {
            if(error instanceof ApiException apiError) throw apiError;
            throw unavailable();
        }
    }

    static ManyibaoProxyAddress parse(String body) {
        try {
            var root=JSON.readTree(body);
            var data=root.path("data");
            var list=data.path("proxy_list");
            if(!root.isObject() || !root.path("code").isIntegralNumber() || !"0".equals(root.path("code").asString())
                    || !data.isObject() || !data.path("count").isIntegralNumber() || !"1".equals(data.path("count").asString())
                    || !list.isArray() || list.size()!=1 || !list.get(0).isString()) throw unavailable();
            String[] fields=list.get(0).asString().split(",",-1);
            if(fields.length!=1 && fields.length!=3) throw unavailable();
            String[] endpoint=fields[0].split(":",-1);
            if(endpoint.length!=2 || !endpoint[1].matches("[1-9][0-9]{0,4}")) throw unavailable();
            String username="",password="";
            if(fields.length==3) {
                int colon=fields[1].indexOf(':');
                if(colon<1 || fields[2].isBlank()) throw unavailable();
                username=fields[1].substring(0,colon);password=fields[1].substring(colon+1);
                if(!validCredentials(username,password)) throw unavailable();
            }
            var address=new ManyibaoProxyAddress(endpoint[0],Integer.parseInt(endpoint[1]),username,password);
            if(!isPublic(address)) throw unavailable();
            return address;
        } catch(Exception error) {throw unavailable();}
    }

    static boolean validCredentials(String username,String password) {
        return username!=null && password!=null && username.matches("[!-9;-~]{1,256}") && password.matches("[!-~]{1,256}");
    }

    static boolean isPublic(ManyibaoProxyAddress address) {
        if(address==null || address.host()==null || address.port()<1 || address.port()>65535) return false;
        String[] parts=address.host().split("\\.",-1);
        if(parts.length!=4) return false;
        int[] ip=new int[4];
        for(int i=0;i<parts.length;i++) {
            if(!parts[i].matches("0|[1-9][0-9]{0,2}")) return false;
            ip[i]=Integer.parseInt(parts[i]);if(ip[i]>255) return false;
        }
        int a=ip[0],b=ip[1],c=ip[2];
        return !(a==0 || a==10 || a==127 || a>=224 || (a==100 && b>=64 && b<=127) || (a==169 && b==254)
                || (a==172 && b>=16 && b<=31)
                || (a==192 && (b==168 || (b==0 && (c==0 || c==2)) || (b==88 && c==99)))
                || (a==198 && (b==18 || b==19 || (b==51 && c==100))) || (a==203 && b==0 && c==113));
    }

    private static ApiException unavailable() {
        return new ApiException(HttpStatus.BAD_GATEWAY,"MANYIBAO_PROXY_ACQUIRE_FAILED","快代理未返回可用代理，请检查接口授权、余额或筛选条件");
    }
}
