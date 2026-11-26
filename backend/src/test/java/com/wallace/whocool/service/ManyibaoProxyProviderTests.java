package com.wallace.whocool.service;

import com.sun.net.httpserver.HttpServer;
import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.entity.ManyibaoProxyAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.*;

class ManyibaoProxyProviderTests {
    static final JsonMapper JSON=JsonMapper.builder().build();
    static String success(String... proxies) {
        return JSON.writeValueAsString(Map.of("code",0,"msg","","data",Map.of("count",proxies.length,"proxy_list",List.of(proxies))));
    }

    @Test void parsesTheAuthenticatedAndLocatedKdlJsonResponseWithoutExposingCredentials() {
        var address=ManyibaoProxyProvider.parse(success("8.8.8.8:8080,proxy-user:proxy-pass,中国 河北 石家庄"));
        assertThat(address).isEqualTo(new ManyibaoProxyAddress("8.8.8.8",8080,"proxy-user","proxy-pass"));
        assertThat(address.toString()).doesNotContain("proxy-user","proxy-pass");
        assertThat(ManyibaoProxyProvider.parse(success("8.8.8.8:443")))
                .isEqualTo(new ManyibaoProxyAddress("8.8.8.8",443));
    }

    @Test void refusesErrorsWrongCountsAndMalformedAuthenticationInsteadOfScanningArbitraryText() {
        for(String body:List.of("8.8.8.8:80","<html>8.8.8.8:80</html>","{}",
                "{\"code\":-1,\"msg\":\"sensitive-signature\",\"data\":\"\"}",
                success(),success("8.8.8.8:80","1.1.1.1:80"),
                success("8.8.8.8:80").replace("\"count\":1","\"count\":2"),
                success("8.8.8.8:80").replace("\"code\":0","\"code\":4294967296"),
                success("8.8.8.8:80").replace("\"count\":1","\"count\":4294967297"),
                success("8.8.8.8:80,user:password"),
                success("8.8.8.8:80,user:,河北"),
                success("8.8.8.8:80,user:password,"),
                success("8.8.8.8:80,user:pass\r\nword,河北"))) {
            assertThatThrownBy(()->ManyibaoProxyProvider.parse(body)).isInstanceOfSatisfying(ApiException.class,error->{
                assertThat(error.code()).isEqualTo("MANYIBAO_PROXY_ACQUIRE_FAILED");
                assertThat(error.getMessage()).doesNotContain("sensitive-signature","password");
                assertThat(error.getCause()).isNull();
            });
        }
    }

    @Test void refusesMalformedAndNonPublicEndpoints() {
        for(String endpoint:List.of("localhost:80","http://8.8.8.8:80","8.8.8.8:0","8.8.8.8:65536",
                "8.8.8.8:808080","999.8.8.8:80","08.8.8.8:80","1.8.8.8.8:80","127.0.0.1:80",
                "10.0.0.1:80","172.16.0.1:80","192.168.1.1:80","169.254.169.254:80","100.64.0.1:80",
                "0.0.0.0:80","192.0.2.1:80","198.18.0.1:80","198.51.100.1:80","203.0.113.1:80","224.0.0.1:80")) {
            assertThatThrownBy(()->ManyibaoProxyProvider.parse(success(endpoint))).as(endpoint).isInstanceOf(ApiException.class);
        }
    }

    @Test void apiIsHttpsAndChangingOnlyTheApiTokenPreservesTheOrderIdentity() throws Exception {
        try(var http=HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build()) {
            String base="https://dps.kdlapi.com/api/getdps/?num=1&format=json&secret_id=";
            var first=new ManyibaoProxyProvider(URI.create(base+"order-one&signature=first"),http);
            var renewed=new ManyibaoProxyProvider(URI.create(base+"order-one&signature=renewed"),http);
            var other=new ManyibaoProxyProvider(URI.create(base+"order-two&signature=first"),http);
            assertThat(first.providerKey()).matches("kdl:[a-f0-9]{64}").isEqualTo(renewed.providerKey()).isNotEqualTo(other.providerKey());
            assertThatThrownBy(()->new ManyibaoProxyProvider(URI.create(base.replace("https:","http:")+"order-one&signature=private"),http))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageNotContaining("private");
        }
        assertThatThrownBy(() -> new ManyibaoProxyProvider(""))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("MANYIBAO_PROXY_API_URL");
    }

    @Test void fetchIsAnIndependentJsonGetWithoutBusinessCredentials() throws Exception {
        var captured=new AtomicReference<com.sun.net.httpserver.Headers>();
        var query=new AtomicReference<String>();
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/api/getdps/",exchange->{
            captured.set(exchange.getRequestHeaders());query.set(exchange.getRequestURI().getRawQuery());
            assertThat(exchange.getRequestMethod()).isEqualTo("GET");
            assertThat(exchange.getRequestBody().readAllBytes()).isEmpty();
            byte[] body=success("8.8.8.8:8080,proxy-user:proxy-pass,河北").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200,body.length);exchange.getResponseBody().write(body);exchange.close();
        });
        server.start();
        try {
            assertThat(provider(server).fetch("河北省")).isEqualTo(new ManyibaoProxyAddress("8.8.8.8",8080,"proxy-user","proxy-pass"));
            assertThat(query.get()).contains("num=1","format=json","f_auth=1","f_loc=1","area=%E6%B2%B3%E5%8C%97%E7%9C%81");
            assertThat(captured.get().getFirst("Accept")).isEqualTo("application/json");
            for(String header:List.of("Cookie","Authorization","Proxy-Authorization","x-token","x-token-mini","Referer"))
                assertThat(captured.get().getFirst(header)).as(header).isNull();
        } finally {server.stop(0);}
    }

    @Test void rejectsRedirectsErrorsAndOversizedResponses() throws Exception {
        for(int status:List.of(302,429,500,200)) {
            var followed=new AtomicInteger();
            var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
            server.createContext("/api/getdps/",exchange->{
                exchange.getResponseHeaders().set("Location","/redirected");
                byte[] body=status==200?new byte[16*1024+1]:success("8.8.8.8:80").getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(status,body.length);exchange.getResponseBody().write(body);exchange.close();
            });
            server.createContext("/redirected",exchange->{followed.incrementAndGet();exchange.sendResponseHeaders(200,-1);exchange.close();});
            server.start();
            try {
                assertThatThrownBy(()->provider(server).fetch("河北省")).isInstanceOf(ApiException.class);
                assertThat(followed).hasValue(0);
            } finally {server.stop(0);}
        }
    }

    @Test void accountAreaReplacesOrAppendsOnlyAreaWhilePreservingEveryOtherRawParameter() {
        String parameters="secret_id=fixture-order&signature=a%2Fb%3D%26c&num=1&format=json&f_auth=1&f_loc=1&sep=1";
        try(var http=HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build()) {
            for(String suffix:List.of("", "&area=old", "&area=", "&%61rea=%E6%B2%B3%E5%8C%97")) {
                var provider=new ManyibaoProxyProvider(URI.create("https://dps.kdlapi.com/api/getdps/?"+parameters+suffix),http);
                assertThat(provider.apiForArea("河北省").getRawQuery()).isEqualTo(parameters+"&area=%E6%B2%B3%E5%8C%97%E7%9C%81");
                assertThat(provider.apiForArea("沧州市").getRawQuery()).isEqualTo(parameters+"&area=%E6%B2%A7%E5%B7%9E%E5%B8%82");
                assertThat(provider.apiForArea("name&num=2").getRawQuery()).isEqualTo(parameters+"&area=name%26num%3D2");
            }
            var middle=new ManyibaoProxyProvider(URI.create("https://dps.kdlapi.com/api/getdps/?area=old&"+parameters),http);
            assertThat(middle.apiForArea("河北省").getRawQuery()).isEqualTo("area=%E6%B2%B3%E5%8C%97%E7%9C%81&"+parameters);
            assertThatThrownBy(()->middle.apiForArea("")).isInstanceOf(ApiException.class);
        }
    }

    private ManyibaoProxyProvider provider(HttpServer server) {
        String query="?secret_id=fixture-order&signature=fixture-token&num=1&format=json&f_auth=1&f_loc=1&area=%E6%B2%B3%E5%8C%97";
        return new ManyibaoProxyProvider(URI.create("http://127.0.0.1:"+server.getAddress().getPort()+"/api/getdps/"+query),
                HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).proxy(HttpClient.Builder.NO_PROXY).build());
    }
}
