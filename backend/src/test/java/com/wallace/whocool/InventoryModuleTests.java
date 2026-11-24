package com.wallace.whocool;

import com.sun.net.httpserver.HttpServer;
import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.service.InventoryCalculator;
import com.wallace.whocool.service.ManyibaoInventoryClient;
import com.wallace.whocool.vo.InventoryModels;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.*;

class InventoryModuleTests {
    private final InventoryCalculator calculator = new InventoryCalculator();
    private final JsonMapper json = JsonMapper.builder().build();
    private InventoryModels.Material material(String opening) {
        return new InventoryModels.Material(0,"M1","测试物料","个",opening == null ? null : new BigDecimal(opening),null,null,null);
    }
    private Map<String, BigDecimal> numbers(String... pairs) {
        var values = new HashMap<String, BigDecimal>();
        for (int i=0;i<pairs.length;i+=2) values.put(pairs[i],new BigDecimal(pairs[i+1]));
        return values;
    }
    @Test void blankInputsAndExplicitZerosRemainDifferent() {
        var blank = calculator.row(material("10"), Map.of()).calculated();
        assertThat(blank.get("D")).isEqualByComparingTo("10");
        assertThat(blank.get("F")).isNull();
        assertThat(blank.get("M")).isNull();
        var zero = calculator.row(material("10"),numbers("C","0","E","0","G","0","O","0")).calculated();
        assertThat(zero.get("F")).isEqualByComparingTo("10");
        assertThat(zero.get("N")).isEqualByComparingTo("-10");
        assertThat(zero.get("P")).isEqualByComparingTo("0");
        assertThat(calculator.row(material(null),numbers("C","0","E","0")).calculated().get("F")).isNull();
    }
    @Test void absoluteAdjustmentOverridesExistingStockThenAddsRelativeAdjustment() {
        var result=calculator.row(material("100"),numbers("C","10","E","20","G","100","I","5","K","0","L","-1","O","2.25")).calculated();
        assertThat(result.get("F")).isEqualByComparingTo("90");
        assertThat(result.get("M")).isEqualByComparingTo("-1");
        assertThat(result.get("N")).isEqualByComparingTo("-86");
        assertThat(result.get("P")).isEqualByComparingTo("-193.50");
    }
    @Test void decimalCalculationsAndSmallQuantitiesAreExactWithoutInventingMissingPrices() {
        var result=calculator.row(material("0.1"),numbers("C","0.2","E","0","G","0.1")).calculated();
        assertThat(result.get("D")).isEqualByComparingTo("0.3");
        assertThat(result.get("P")).isNull();
        String encoded=json.writeValueAsString(material("0.00000001"));
        assertThat(encoded).contains("\"factQty\":\"0.00000001\"");
        assertThat(json.readValue(encoded, InventoryModels.Material.class).factQty()).isEqualByComparingTo("0.00000001");
    }
    @Test void savingCannotAlterCalculatedColumnsOrReferToForeignRows() {
        assertThatThrownBy(() -> calculator.validate(Map.of("0",numbers("B","99")),1)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> calculator.validate(Map.of("1",numbers("C","2")),1)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> calculator.validate(Map.of("0",numbers("C","0.000000001")),1)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> calculator.validate(Map.of("0",numbers("C","1000000000001")),1)).isInstanceOf(ApiException.class);
        calculator.validate(Map.of("0",numbers("C","0.00000001","K","0")),1);
    }

    @Test void transfersChangeExpectedStockDifferencesAndMoneyExactly() {
        var inputs=numbers("C","10","E","20","G","80","transferIn","2.1","transferOut","0.2","I","1","L","-0.1","O","2.5");
        calculator.validate(Map.of("0",inputs),1);
        var row=calculator.row(material("100"),inputs);
        assertThat(row.inputs().get("G")).isEqualByComparingTo("80");
        assertThat(row.calculated().get("F")).isEqualByComparingTo("91.9");
        assertThat(row.calculated().get("H")).isEqualByComparingTo("-11.9");
        assertThat(row.calculated().get("J")).isEqualByComparingTo("-10.9");
        assertThat(row.calculated().get("M")).isEqualByComparingTo("79.9");
        assertThat(row.calculated().get("N")).isEqualByComparingTo("-11");
        assertThat(row.calculated().get("P")).isEqualByComparingTo("-27.5");
        inputs.put("K",BigDecimal.ZERO);
        assertThat(calculator.row(material("100"),inputs).calculated().get("M")).isEqualByComparingTo("-0.1");
        var blank=calculator.row(material("100"),numbers("C","0","E","0","transferIn","2")).calculated();
        assertThat(blank.get("F")).isEqualByComparingTo("102");
        assertThat(blank.get("H")).isNull();
        assertThat(blank.get("M")).isNull();
        assertThatThrownBy(()->calculator.validate(Map.of("0",numbers("transferIn","0.000000001")),1)).isInstanceOf(ApiException.class);
        assertThatThrownBy(()->calculator.validate(Map.of("0",numbers("transferOut","1000000000001")),1)).isInstanceOf(ApiException.class);
    }

    @Test void javaTransportSignsRequestsAndKeepsAccountSessionsSeparate() throws Exception {
        try (var upstream = new FakeUpstream()) {
            var client=upstream.client();
            var a=account(11,"store-a","encrypted-a");
            var b=account(12,"store-b","encrypted-b");
            assertThat(client.recent(a,"private-a").getFirst().storeId()).isEqualTo("101");
            assertThat(client.detail(a,"private-a","900").rows().getFirst().factQty()).isEqualByComparingTo("12.5");
            assertThat(client.recent(b,"private-b").getFirst().storeId()).isEqualTo("202");
            assertThat(upstream.logins.get()).isEqualTo(2);
            assertThat(upstream.tokens).containsExactly("token-store-a","token-store-a","token-store-a","token-store-b","token-store-b");
            assertThat(upstream.queries).allMatch(query -> query.matches("method=uu&reqtime=[0-9]+&sign=[a-f0-9]{40}"));
            assertThat(upstream.listBodies.getFirst()).contains("month_inventory", "pageSize", "10");
            client.recent(account(11,"store-a","changed-ciphertext"),"new-password");
            assertThat(upstream.logins.get()).isEqualTo(3);
        }
    }
    @Test void inventoryListAndDetailKeepTheEntireReplyForCaching() throws Exception {
        try(var upstream=new FakeUpstream()) {
            var client=upstream.client();var account=account(11,"store-a","enc");
            var page=client.page(account,"secret",1);var detail=client.detail(account,"secret","900");
            assertThat(page.rawResponseJson()).contains("\"records\"","\"code\":200","sensitive-upstream-message");
            assertThat(page.items().getFirst().rawResponseJson()).isEqualTo(page.rawResponseJson());
            assertThat(detail.rawResponseJson()).contains("\"info\"","\"list\"","\"factQty\":\"12.5\"");
            assertThat(json.writeValueAsString(page)).doesNotContain("rawResponseJson");
        }
    }
    @Test void transportRejectsWrongStoresBadBusinessResponsesAndRedirects() throws Exception {
        try (var upstream = new FakeUpstream()) {
            upstream.wrongStore=true;
            assertThatThrownBy(() -> upstream.client().recent(account(11,"store-a","enc"),"password"))
                    .isInstanceOfSatisfying(ApiException.class,e -> assertThat(e.code()).isEqualTo("MANYIBAO_INVALID_DATA"));
            upstream.wrongStore=false; upstream.status=401;
            assertThatThrownBy(() -> upstream.client().recent(account(11,"store-a","enc"),"password"))
                    .isInstanceOfSatisfying(ApiException.class,e -> assertThat(e.status().value()).isEqualTo(422));
            upstream.status=302;
            assertThatThrownBy(() -> upstream.client().recent(account(11,"store-a","enc"),"password"))
                    .isInstanceOfSatisfying(ApiException.class,e -> assertThat(e.code()).isEqualTo("MANYIBAO_UNAVAILABLE"));
            upstream.status=200; upstream.reject=true;
            assertThatThrownBy(() -> upstream.client().recent(account(11,"store-a","enc"),"password"))
                    .isInstanceOfSatisfying(ApiException.class,e -> assertThat(e.getMessage()).doesNotContain("sensitive-upstream-message"));
        }
    }
    @Test void transportRequestsTheSelectedPageUsingTheOriginalTenItemPageSize() throws Exception {
        try (var upstream = new FakeUpstream()) {
            upstream.total = 11;
            var client = upstream.client();
            var account = account(11,"store-a","enc");
            var first = client.page(account,"password",1);
            var second = client.page(account,"password",2);
            assertThat(first.items()).hasSize(10);
            assertThat(first.total()).isEqualTo(11);
            assertThat(first.size()).isEqualTo(10);
            assertThat(second.items()).hasSize(1);
            assertThat(second.items().getFirst().remoteId()).isEqualTo("910");
            assertThat(json.readTree(upstream.listBodies.get(1)).path("page").path("currentPage").asInt()).isEqualTo(2);
            assertThat(json.readTree(upstream.listBodies.get(1)).path("page").path("pageSize").asInt()).isEqualTo(10);
        }
    }
    private ManyibaoAccount account(long id,String name,String encrypted) {
        return new ManyibaoAccount(id,1,name,encrypted,"", OffsetDateTime.now(),OffsetDateTime.now());
    }
    private class FakeUpstream implements AutoCloseable {
        final HttpServer server;
        final AtomicInteger logins=new AtomicInteger();
        final List<String> tokens=new ArrayList<>(), queries=new ArrayList<>(), listBodies=new ArrayList<>();
        volatile int status=200;
        volatile int total=1;
        volatile boolean wrongStore=false,reject=false;
        FakeUpstream() throws Exception {
            server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
            server.createContext("/", exchange -> {
                String path=exchange.getRequestURI().getPath();
                queries.add(exchange.getRequestURI().getQuery());
                String body=new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8);
                String token=exchange.getRequestHeaders().getFirst("x-token");
                if (token != null) { tokens.add(token); assertThat(exchange.getRequestHeaders().getFirst("x-token-mini")).isEqualTo(token); }
                String store="token-store-b".equals(token)?"202":"101";
                Object data;
                if(path.equals(ManyibaoInventoryClient.LOGIN)) {
                    logins.incrementAndGet(); assertThat(token).isNull();
                    data=Map.of("token","token-"+json.readTree(body).path("userName").asString());
                } else if(path.equals(ManyibaoInventoryClient.PROFILE)) {
                    data=Map.of("loginUser",Map.of("sysUser",Map.of("id",1,"username",token.substring(6),"storeId",store)));
                } else {
                    var summary=new HashMap<String,Object>();
                    summary.put("id","900");summary.put("storeId",wrongStore?"999":store);summary.put("storeName","测试店");
                    summary.put("orgCode","D001");summary.put("busiDate","2026-09-30");summary.put("billNo","INV900");
                    if(path.equals(ManyibaoInventoryClient.LIST)) {
                        listBodies.add(body);
                        int current=json.readTree(body).path("page").path("currentPage").asInt();
                        var selected=new ArrayList<Map<String,Object>>();
                        for(int index=(current-1)*10;index<Math.min(current*10,total);index++) {
                            var row=new HashMap<String,Object>(summary);row.put("id",String.valueOf(900+index));row.put("billNo","INV"+(900+index));selected.add(row);
                        }
                        data=Map.of("records",selected,"total",total,"size",10,"current",current,"pages",(total+9)/10);
                    }
                    else { assertThat(json.readTree(body).path("operationType").asString()).isEqualTo("查看");
                        data=Map.of("info",summary,"list",List.of(Map.of("materialName","鸡肉","materialNum","M1","unitName","千克","factQty","12.5"))); }
                }
                byte[] response=json.writeValueAsBytes(Map.of("code",reject?500:200,"msg","sensitive-upstream-message","data",data));
                if(status==302) exchange.getResponseHeaders().add("Location","http://127.0.0.1:1/must-not-follow");
                exchange.sendResponseHeaders(status,response.length);exchange.getResponseBody().write(response);exchange.close();
            });
            server.start();
        }
        ManyibaoInventoryClient client() { return new ManyibaoInventoryClient(json,"http://127.0.0.1:"+server.getAddress().getPort(),"test-passport",0); }
        @Override public void close() { server.stop(0); }
    }
}
