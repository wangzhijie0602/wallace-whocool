package com.wallace.whocool;

import com.sun.net.httpserver.HttpServer;
import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.service.ManyibaoClient;
import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Expected requests are extracted directly from native Manyibao mini-program flow.json/request.bin captures. */
class ManyibaoRequestContractTests {
    private final JsonMapper json = JsonMapper.builder().build();
    private JsonNode fixture() throws Exception {
        try (var input = getClass().getResourceAsStream("/manyibao/native-request-contract.json")) {
            return json.readTree(Objects.requireNonNull(input).readAllBytes());
        }
    }
    private record Captured(String method, String path, String query, String version, Map<String,String> headers, String body) { }

    @Test void allFiveRequestsMatchTheOriginalClientIncludingUtf8BytesAndCompleteHeaderSet() throws Exception {
        var reference = fixture();
        try (var receiver = new Receiver(reference)) {
            var client = receiver.client();
            var account = new ManyibaoAccount(11, 1, reference.path("username").asString(), "synthetic-ciphertext", "",
                OffsetDateTime.now(), OffsetDateTime.now());
            String password = reference.path("password").asString();
            client.recent(account, password);
            client.detail(account, password, "9000001");
            client.demandPage(account, password, 1);
            assertThat(receiver.captured).hasSize(5);
            for (int index = 0; index < 5; index++) {
                var expected = reference.path("requests").get(index);
                var actual = receiver.captured.get(index);
                assertThat(actual.method()).as("request %s method", index).isEqualTo(expected.path("method").asString());
                assertThat(actual.path()).as("request %s path", index).isEqualTo(expected.path("path").asString());
                                // The loopback receiver is HTTP/1.1. Production rejects anything but negotiated HTTP/2.
                assertThat(expected.path("version").asString()).isEqualTo("HTTP/2.0");
                assertThat(actual.version()).isEqualTo("HTTP/1.1");
                assertThat(actual.query()).matches("method=uu&reqtime=[0-9]{10}&sign=[a-f0-9]{40}");
                long timestamp = Long.parseLong(actual.query().split("&")[1].substring("reqtime=".length()));
                assertThat(Math.abs(timestamp - java.time.Instant.now().getEpochSecond())).isLessThan(10);
                assertThat(actual.query()).isEqualTo(client.signedQuery(timestamp));
                Map<String,String> expectedHeaders = new TreeMap<>();
                expected.path("headers").properties().forEach(entry -> expectedHeaders.put(entry.getKey(), entry.getValue().asString()));
                assertThat(actual.headers()).as("request %s full HTTP headers", index).isEqualTo(expectedHeaders);
                String body = actual.body();
                if (index == 0) {
                    String code = json.readTree(body).path("code").asString();
                    assertThat(code).matches("0[a-zA-Z0-9]{31}").matches(".*[a-z].*").matches(".*[A-Z].*");
                    body = body.replace(code, reference.path("fixedCode").asString());
                }
                assertThat(body.getBytes(StandardCharsets.UTF_8)).as("request %s UTF-8 body bytes", index)
                    .isEqualTo(expected.path("body").asString().getBytes(StandardCharsets.UTF_8));
            }
            assertThat(client.signedQuery(reference.path("fixedTime").asLong()))
                .isEqualTo(reference.path("requests").get(0).path("query").asString());
        }
    }

    @Test void retryAfterSecondsUseTheSameSixtyToThreeHundredSecondBounds() throws Exception {
        var reference = fixture();
        for (String retryAfter : List.of("120", "1", "999999999999999999999999", "invalid")) {
            try (var receiver = new Receiver(reference)) {
                receiver.retryAfter = retryAfter;
                var account = new ManyibaoAccount(11,1,reference.path("username").asString(),"enc","",OffsetDateTime.now(),OffsetDateTime.now());
                int expected = retryAfter.equals("120") ? 120 : retryAfter.startsWith("999") ? 300 : 60;
                assertThatThrownBy(() -> receiver.client().recent(account,reference.path("password").asString()))
                    .isInstanceOfSatisfying(ApiException.class, error -> {
                        assertThat(error.code()).isEqualTo("MANYIBAO_RATE_LIMITED");
                        assertThat(error.getMessage()).contains(expected + "秒");
                    });
            }
        }
    }

    @Test
    @Timeout(10)
    void rejectsRequestsDuringCooldownWithoutSendingAnotherRequest() throws Exception {
        var reference = fixture();
        try (var receiver = new Receiver(reference)) {
            receiver.retryAfter = "120";
            var client = receiver.client();
            var now = OffsetDateTime.now();
            var account = new ManyibaoAccount(11, 1, reference.path("username").asString(), "enc", "", now, now);
            String password = reference.path("password").asString();

            for (int attempt = 0; attempt < 2; attempt++) {
                assertThatThrownBy(() -> client.recent(account, password))
                        .isInstanceOfSatisfying(ApiException.class, error -> {
                            assertThat(error.status()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                            assertThat(error.code()).isEqualTo("MANYIBAO_RATE_LIMITED");
                        });
            }
            assertThat(receiver.captured).hasSize(1);
        }
    }

    @Test void advertisedGzipDeflateAndBrotliResponsesAreActuallyDecoded() throws Exception {
        var reference = fixture();
        for (String encoding : List.of("gzip", "deflate", "br", "identity")) {
            try (var receiver = new Receiver(reference)) {
                receiver.loginEncoding = encoding;
                var account = new ManyibaoAccount(11,1,reference.path("username").asString(),"enc","",OffsetDateTime.now(),OffsetDateTime.now());
                assertThat(receiver.client().recent(account, reference.path("password").asString())).hasSize(1);
            }
        }
    }

    @Test void compressionCannotBypassTheDecodedLoginResponseLimit() throws Exception {
        var reference = fixture();
        try (var receiver = new Receiver(reference)) {
            receiver.oversized = true;
            var account = new ManyibaoAccount(11,1,reference.path("username").asString(),"enc","",OffsetDateTime.now(),OffsetDateTime.now());
            assertThatThrownBy(() -> receiver.client().recent(account, reference.path("password").asString()))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo("MANYIBAO_RESPONSE_TOO_LARGE"));
        }
    }
    @Test void randomizedQuietIntervalStaysWithinOnePointTwoToTwoPointFourSeconds() throws Exception {
        var quiet = ManyibaoClient.class.getDeclaredMethod("quietIntervalMillis");
        quiet.setAccessible(true);
        var client = new ManyibaoClient(json,"http://127.0.0.1:1","synthetic-key",1200);
        Set<Long> intervals = new HashSet<>();
        for (int index = 0; index < 100; index++) {
            long interval = (long)quiet.invoke(client);
            assertThat(interval).isBetween(1200L,2400L);
            intervals.add(interval);
        }
        assertThat(intervals.size()).isGreaterThan(1);
        assertThat((long)quiet.invoke(new ManyibaoClient(json,"http://127.0.0.1:1","synthetic-key",0))).isZero();
    }
    private class Receiver implements AutoCloseable {
        final HttpServer server;
        final JsonNode reference;
        final List<Captured> captured = new ArrayList<>();
        String retryAfter, loginEncoding;
        boolean oversized;
        Receiver(JsonNode reference) throws Exception {
            this.reference = reference;
            server = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
            server.createContext("/", exchange -> {
                String path = exchange.getRequestURI().getPath();
                Map<String,String> headers = new TreeMap<>();
                exchange.getRequestHeaders().forEach((key, values) -> headers.put(key.toLowerCase(Locale.ROOT),
                    String.join(",", values)));
                headers.remove("host");
                captured.add(new Captured(exchange.getRequestMethod(), path, exchange.getRequestURI().getRawQuery(),
                    exchange.getProtocol(), headers, new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
                Object data;
                var info = Map.of("id","9000001","storeId","101","storeName","对照门店","orgCode","D001","busiDate","2026-09-30","billNo","INV900");
                if (path.equals(ManyibaoClient.LOGIN)) data = Map.of("token","synthetic-token");
                else if (path.equals(ManyibaoClient.PROFILE)) data = Map.of("loginUser",Map.of("sysUser",Map.of("id",1,"username",reference.path("username").asString(),"storeId","101")));
                else if (path.equals(ManyibaoClient.LIST)) data = Map.of("records",List.of(info),"total",1,"size",10,"current",1,"pages",1);
                else if (path.equals(ManyibaoClient.DETAIL)) data = Map.of("info",info,"list",List.of(Map.of("materialName","鸡肉","materialNum","M1","unitName","千克","factQty","1")));
                else data = Map.of("records",List.of(),"total",0,"size",30,"current",1,"pages",0);
                byte[] response = json.writeValueAsBytes(Map.of("code",200,"data",data));
                String encoding = "";
                for (var request : reference.path("requests")) {
                    if (path.equals(request.path("path").asString())) encoding = request.path("responseEncoding").asString();
                }
                if (path.equals(ManyibaoClient.LOGIN) && loginEncoding != null) encoding = loginEncoding;
                if (oversized && path.equals(ManyibaoClient.LOGIN)) {
                    response = new byte[2 * 1024 * 1024 + 1];
                    encoding = "gzip";
                }
                if (encoding.equals("br")) {
                    // Synthetic JSON: {"code":200,"data":{"token":"synthetic-token"}}
                    response = Base64.getDecoder().decode("Gy4AiIzTFfMjhHUP4mypX2YzsZqNorzyUzp9LckoshAkO5cWR4WbCRLH7YP3Zyu3Q8E=");
                } else if (encoding.equals("gzip") || encoding.equals("deflate")) {
                    var buffer = new ByteArrayOutputStream();
                    try (var output = encoding.equals("gzip") ? new GZIPOutputStream(buffer) : new DeflaterOutputStream(buffer)) {
                        output.write(response);
                    }
                    response = buffer.toByteArray();
                }
                if (!encoding.isEmpty()) exchange.getResponseHeaders().set("Content-Encoding",encoding);
                if (retryAfter != null) exchange.getResponseHeaders().set("Retry-After",retryAfter);
                exchange.sendResponseHeaders(retryAfter == null ? 200 : 429,response.length);
                exchange.getResponseBody().write(response); exchange.close();
            });
            server.start();
        }
        ManyibaoClient client() { return new ManyibaoClient(json,"http://127.0.0.1:"+server.getAddress().getPort(),reference.path("passportKey").asString(),0); }
        public void close() { server.stop(0); }
    }
}
