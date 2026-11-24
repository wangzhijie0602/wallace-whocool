package com.wallace.whocool;

import com.sun.net.httpserver.HttpServer;
import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.service.ManyibaoClient;
import com.wallace.whocool.vo.ScrapModels;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.*;

class ScrapClientTests {
    final JsonMapper json=JsonMapper.builder().build();
    ManyibaoAccount account() { return new ManyibaoAccount(11,3,"fixture","encrypted","",OffsetDateTime.now(),OffsetDateTime.now()); }
    @Test void nativeContractsMatchAndCompleteRepliesRemainInternal() throws Exception {
        try(var upstream=new Upstream()) {
            var client=upstream.client();
            var page=client.scrapPage(account(), "password", 1, null, null);
            var catalog=client.scrapCatalog(account(),"password");
            var detail=client.scrapDetail(account(),"password",page.items().getFirst());
            var contract=json.readTree(Objects.requireNonNull(getClass().getResourceAsStream("/manyibao/native-scrap-contract.json")).readAllBytes());
            for(var request:contract.path("requests")) {
                String path=request.path("path").asString();
                assertThat(upstream.bodies.get(path)).isEqualTo(request.path("body").asString());
                request.path("headers").properties().forEach(header -> assertThat(upstream.headers.get(path).get(header.getKey())).isEqualTo(header.getValue().asString()));
            }
            assertThat(page.size()).isEqualTo(10);
            assertThat(page.items().getFirst().status()).isEqualTo("督导审批通过");
            assertThat(catalog.items().getFirst().id()).isEqualTo("110");
            assertThat(detail.lines().getFirst().quantity().toPlainString()).isEqualTo("0.12345678");
            assertThat(detail.lines().getFirst().price().toPlainString()).isEqualTo("0.04170000");
            assertThat(detail.rawResponseJson()).contains("opaque", "123456789.123456789");
            assertThat(page.rawResponseJson()).contains("opaque");
            assertThat(catalog.rawResponseJson()).contains("opaque");
            assertThat(json.writeValueAsString(detail)).doesNotContain("rawResponseJson","opaque").contains("\"quantity\":\"0.12345678\"");
        }
    }
    @Test void dateFilterUsesNativeFieldsAndRejectsRecordsOutsideTheRange() throws Exception {
        try (var upstream = new Upstream()) {
            var client = upstream.client();
            LocalDate day = LocalDate.of(2026, 10, 29);
            var page = client.scrapPage(account(), "password", 1, day, day);
            assertThat(page.items()).extracting(ScrapModels.Bill::billDate).containsExactly(day);
            assertThat(upstream.bodies.get(ManyibaoClient.SCRAP_LIST)).isEqualTo(
                    "{\"page\":{\"pageSize\":10,\"currentPage\":1},\"auditStatusName\":\"单据状态\",\"scrapType\":1,"
                            + "\"billDate\":\"2026-10-29\",\"billDate2\":\"2026-10-29\"}");
            assertThatThrownBy(() -> client.scrapPage(account(), "password", 1, day.plusDays(1), day.plusDays(2)))
                    .isInstanceOfSatisfying(ApiException.class,
                            error -> assertThat(error.code()).isEqualTo("MANYIBAO_INVALID_SCRAP_DATA"));
        }
    }

    @Test void invalidPagesAndForeignOrDuplicateBillsAreRejected() throws Exception {
        for(String failure:List.of("foreign-store","duplicate-bill","wrong-page","invalid-date","wrong-type","missing-total")) {
            try(var upstream=new Upstream()) {
                upstream.failure=failure;
                assertThatThrownBy(()->upstream.client().scrapPage(account(), "password", 1, null, null)).isInstanceOf(ApiException.class)
                    .satisfies(error->assertThat(((ApiException)error).code()).isEqualTo("MANYIBAO_INVALID_SCRAP_DATA"));
            }
        }
    }
    @Test void mismatchedOrIncompleteDetailsAreRejected() throws Exception {
        for(String failure:List.of("foreign-store","wrong-id","wrong-number","invalid-date","foreign-line","duplicate-line","missing-quantity","invalid-money","empty-lines")) {
            try(var upstream=new Upstream()) {
                var client=upstream.client();
                var bill=client.scrapPage(account(), "password", 1, null, null).items().getFirst();
                upstream.failure=failure;
                assertThatThrownBy(()->client.scrapDetail(account(),"password",bill)).isInstanceOf(ApiException.class)
                    .satisfies(error->assertThat(((ApiException)error).code()).isEqualTo("MANYIBAO_INVALID_SCRAP_DATA"));
            }
        }
    }
    @Test void invalidCatalogIdsAndDuplicatesAreRejected() throws Exception {
        for(String failure:List.of("invalid-material","duplicate-material")) {
            try(var upstream=new Upstream()) {
                upstream.failure=failure;
                assertThatThrownBy(()->upstream.client().scrapCatalog(account(),"password")).isInstanceOf(ApiException.class);
            }
        }
    }
    @Test void emptyAccountReturnsAnEmptyPageWithoutReadingDetailsOrCatalog() throws Exception {
        try(var upstream=new Upstream()) {
            upstream.failure="empty";
            assertThat(upstream.client().scrapPage(account(), "password", 1, null, null).items()).isEmpty();
            assertThat(upstream.bodies).doesNotContainKeys(ManyibaoClient.SCRAP_DETAIL,ManyibaoClient.SCRAP_CATALOG);
        }
    }
    @Test void approvingBillsExposeNoPlaceholderMoneyEvenWithApprovalText() throws Exception {
        try(var upstream=new Upstream()) {
            upstream.failure="pending";
            var client=upstream.client();
            var bill=client.scrapPage(account(), "password", 1, null, null).items().getFirst();
            assertThat(bill.status()).isEqualTo("审核中");
            assertThat(bill.amount()).isNull();
            var detail=client.scrapDetail(account(),"password",bill);
            assertThat(detail.lines().getFirst().price()).isNull();
            assertThat(detail.lines().getFirst().amount()).isNull();
            assertThat(detail.lines().getFirst().quantity()).isEqualByComparingTo("0.12345678");
        }
    }
    class Upstream implements AutoCloseable {
        final HttpServer server;
        final Map<String,String> bodies=new HashMap<>();
        final Map<String,Map<String,String>> headers=new HashMap<>();
        String failure="";
        Upstream() throws Exception {
            server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
            server.createContext("/",exchange->{
                String path=exchange.getRequestURI().getPath();
                bodies.put(path,new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8));
                Map<String,String> requestHeaders=new HashMap<>();
                exchange.getRequestHeaders().forEach((key,value)->requestHeaders.put(key.toLowerCase(Locale.ROOT),value.getFirst()));
                headers.put(path,requestHeaders);
                Object data;
                if(path.equals(ManyibaoClient.LOGIN)) data=Map.of("token","synthetic-token");
                else if(path.equals(ManyibaoClient.PROFILE)) data=Map.of("loginUser",Map.of("sysUser",Map.of("id",1,"storeId","101","username","fixture")));
                else if(path.equals(ManyibaoClient.SCRAP_LIST)) {
                    var paging=new HashMap<String,Object>();
                    paging.put("records",failure.equals("empty")?List.of():failure.equals("duplicate-bill")?List.of(info(),info()):List.of(info()));
                    paging.put("size",10);paging.put("current",failure.equals("wrong-page")?2:1);
                    paging.put("pages",failure.equals("empty")?0:1);
                    if(!failure.equals("missing-total"))paging.put("total",failure.equals("empty")?0:failure.equals("duplicate-bill")?2:1);
                    data=paging;
                } else if(path.equals(ManyibaoClient.SCRAP_CATALOG)) {
                    var material=Map.of("id",failure.equals("invalid-material")?"invalid":"110","materialNo","21003","materialName","鸡米花","unitName","份");
                    data=failure.equals("duplicate-material")?List.of(material,material):List.of(material);
                } else {
                    var line=new HashMap<String,Object>();
                    line.put("id","99");line.put("materialId","110");line.put("materialNum","21003");line.put("materialName","鸡米花");line.put("unitName","份");
                    line.put("billId",failure.equals("foreign-line")?"2001":"1001");line.put("billNo","BF1001");
                    if(!failure.equals("missing-quantity"))line.put("scrapQuantity",new BigDecimal("0.12345678"));
                    line.put("materialPrice",new BigDecimal("0.04170000"));line.put("scrapAmount",failure.equals("invalid-money")?"invalid":new BigDecimal("0.00514815"));
                    data=Map.of("info",info(),"list",failure.equals("empty-lines")?List.of():failure.equals("duplicate-line")?List.of(line,line):List.of(line));
                }
                String raw="{\"code\":200,\"opaque\":{\"value\":123456789.123456789},\"data\":"+json.writeValueAsString(data)+"}";
                byte[] bytes=raw.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200,bytes.length);exchange.getResponseBody().write(bytes);exchange.close();
            });server.start();
        }
        Map<String,Object> info() {
            return Map.of("id",failure.equals("wrong-id")?"2001":"1001","storeId",failure.equals("foreign-store")?"999":"101","storeName","门店",
                "billNo",failure.equals("wrong-number")?"BF2001":"BF1001","billDate",failure.equals("invalid-date")?"invalid":"2026-10-29",
                "scrapType",failure.equals("wrong-type")?"2":"1","approvalStatus",failure.equals("pending")?"提交审核":"区域经理通过",
                "auditStatus",failure.equals("pending")?"approving":"approved","scrapAmount","1.005");
        }
        ManyibaoClient client() { return new ManyibaoClient(json,"http://127.0.0.1:"+server.getAddress().getPort(),"synthetic-key",0); }
        public void close() { server.stop(0); }
    }
}
