package com.wallace.whocool;

import com.sun.net.httpserver.HttpServer;
import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.service.*;
import com.wallace.whocool.vo.PageView;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.*;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class DemandModuleTests {
    private final JsonMapper json = JsonMapper.builder().build();
    private ManyibaoAccount account(long owner, long id, String name, String ciphertext) {
        return new ManyibaoAccount(id, owner, name, ciphertext, "", OffsetDateTime.now(), OffsetDateTime.now());
    }
    @Test void transportUsesOriginalDemandProtocolAndIsolatesAccounts() throws Exception {
        try (var upstream = new Upstream()) {
            var client = upstream.client();
            var a = account(1, 11, "a", "enc-a");
            var first = client.demandPage(a, "password-a", 1);
            var second = client.demandPage(a, "password-a", 2);
            assertThat(first.items()).hasSize(30);
            assertThat(first.items().getFirst().id()).isEqualTo("90071992547409930");
            assertThat(second.items()).hasSize(1);
            assertThat(second.items().getFirst().billType()).isEqualTo("DQS");
            assertThat(client.demandPage(account(2, 22, "b", "enc-b"), "password-b", 1).items().getFirst().storeId()).isEqualTo("202");
            assertThat(upstream.loginCount).isEqualTo(2);
            assertThat(upstream.bodies).allSatisfy(body -> {
                var node = json.readTree(body);
                assertThat(node.path("billType").asString()).isEqualTo("YQS,DQS");
                assertThat(node.path("page").path("pageSize").asInt()).isEqualTo(30);
            });
            assertThat(json.readTree(upstream.bodies.get(1)).path("page").path("currentPage").asInt()).isEqualTo(2);
            assertThat(upstream.queries).allMatch(value -> value.matches("method=uu&reqtime=[0-9]+&sign=[a-f0-9]{40}"));
            client.demandPage(account(1, 11, "a", "changed"), "new-password", 1);
            assertThat(upstream.loginCount).isEqualTo(3);
        }
    }
    @Test void malformedPagesWrongStoresDuplicatesAndMissingFieldsAreRejected() throws Exception {
        for (String failure : List.of("store", "duplicate", "date", "number", "pagination", "incomplete")) {
            try (var upstream = new Upstream()) {
                upstream.failure = failure;
                assertThatThrownBy(() -> upstream.client().demandPage(account(1,11,"a","enc"),"private",1))
                    .isInstanceOfSatisfying(ApiException.class, error -> {
                        assertThat(error.code()).isEqualTo("MANYIBAO_INVALID_DEMAND_DATA");
                        assertThat(error.getMessage()).doesNotContain("private");
                    });
            }
        }
    }
    @Test void missingOrForeignAccountNeverReachesTheGateway() {
        var accounts = mock(ManyibaoAccountMapper.class);
        var cipher = mock(ManyibaoPasswordCipher.class);
        var gateway = mock(DemandGateway.class);
        var service = new DemandService(accounts,cipher,gateway,mock(com.wallace.whocool.mapper.DemandMapper.class),mock(org.springframework.transaction.support.TransactionTemplate.class));
        assertThatThrownBy(() -> service.query(8, 11, 1)).isInstanceOfSatisfying(ApiException.class,
            error -> assertThat(error.status().value()).isEqualTo(404));
        verify(accounts).find(8,11);
        verifyNoInteractions(cipher, gateway);
    }
    @Test void credentialsChangedOrDeletedDuringQueryDiscardTheResult() {
        for (boolean deleted : List.of(false,true)) {
            var accounts = mock(ManyibaoAccountMapper.class);
            var cipher = mock(ManyibaoPasswordCipher.class);
            var gateway = mock(DemandGateway.class);
            var before = account(1,11,"a","enc");
            when(accounts.find(1,11)).thenReturn(before, deleted ? null : account(1,11,"a","new-enc"));
            when(cipher.decrypt(1,"a","enc")).thenReturn("password");
            when(gateway.demandPage(before,"password",1)).thenReturn(new PageView<>(List.of(),0,1,30));
            assertThatThrownBy(() -> new DemandService(accounts,cipher,gateway,mock(com.wallace.whocool.mapper.DemandMapper.class),mock(org.springframework.transaction.support.TransactionTemplate.class)).query(1,11,1))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status().value()).isEqualTo(deleted ? 404 : 409));
        }
    }
    private class Upstream implements AutoCloseable {
        final HttpServer server;
        final List<String> bodies = new ArrayList<>(), queries = new ArrayList<>();
        int loginCount = 0;
        String failure = "";
        Upstream() throws Exception {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
            server.createContext("/", exchange -> {
                String path = exchange.getRequestURI().getPath();
                queries.add(exchange.getRequestURI().getQuery());
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                String token = exchange.getRequestHeaders().getFirst("x-token");
                String store = "b".equals(token) ? "202" : "101";
                Object data;
                if (path.equals(ManyibaoClient.LOGIN)) {
                    loginCount++;
                    data = Map.of("token",json.readTree(body).path("userName").asString());
                } else if (path.equals(ManyibaoClient.PROFILE)) {
                    data = Map.of("loginUser",Map.of("sysUser",Map.of("id",1,"username",token,"storeId",store)));
                } else {
                    assertThat(path).isEqualTo(ManyibaoClient.DEMAND_LIST);
                    assertThat(exchange.getRequestHeaders().getFirst("x-token-mini")).isEqualTo(token);
                    bodies.add(body);
                    int current = json.readTree(body).path("page").path("currentPage").asInt();
                    var records = new ArrayList<Map<String,Object>>();
                    for (int index=(current-1)*30; index<Math.min(current*30,31); index++) {
                        var row = new HashMap<String,Object>();
                        row.put("id",Long.toString(90071992547409930L + (failure.equals("duplicate") ? 0 : index)));
                        row.put("storeId",failure.equals("store") ? "999" : store); row.put("storeName","测试店");
                        row.put("billNo",failure.equals("number") ? "" : "PS"+index);
                        row.put("upBillNo",failure.equals("number") ? "" : "YH001");
                        row.put("deliverDate",failure.equals("date") ? "invalid" : "2026-10-28 00:00:00");
                        row.put("supplierId","9");row.put("supplierName","供应商");row.put("billType",index<30 ? "YQS" : "DQS");
                        records.add(row);
                    }
                    if (failure.equals("incomplete")) records.removeLast();
                    data = Map.of("records",records,"total",31,"size",30,"current",failure.equals("pagination") ? 2 : current,"pages",2);
                }
                byte[] response = json.writeValueAsBytes(Map.of("code",200,"data",data));
                exchange.sendResponseHeaders(200,response.length);exchange.getResponseBody().write(response);exchange.close();
            });
            server.start();
        }
        ManyibaoClient client() { return new ManyibaoClient(json,"http://127.0.0.1:"+server.getAddress().getPort(),"test-key",0); }
        public void close() { server.stop(0); }
    }
}
