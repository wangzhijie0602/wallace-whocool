package com.wallace.whocool;

import com.sun.net.httpserver.HttpServer;
import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.controller.DemandController;
import com.wallace.whocool.entity.DemandDocument;
import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.mapper.DemandMapper;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.security.SessionPrincipal;
import com.wallace.whocool.service.DemandGateway;
import com.wallace.whocool.service.DemandService;
import com.wallace.whocool.service.ManyibaoPasswordCipher;
import com.wallace.whocool.service.ManyibaoClient;
import com.wallace.whocool.service.ManyibaoResponseParser;
import com.wallace.whocool.vo.DemandModels;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class DemandDetailClientTests {
    final JsonMapper json=JsonMapper.builder().build();
    ManyibaoAccount account(){return new ManyibaoAccount(1,1,"fixture","encrypted","",OffsetDateTime.now(),OffsetDateTime.now());}
    @Test
    void sharedCacheIdentityRequiresEachBindingsOwnLoginAndExpectedStore() throws Exception {
        try (var upstream=new Upstream()) {
            var client=upstream.client();
            var first=account();
            var second=new ManyibaoAccount(2,2,"fixture","other-ciphertext","",first.createdAt(),first.updatedAt());
            var invalid=new ManyibaoAccount(3,3,"fixture","invalid-ciphertext","",first.createdAt(),first.updatedAt());
            var identity=client.cacheIdentity(first,"password","101");
            assertThat(identity).isEqualTo(new ManyibaoClient.CacheIdentity("1","101"));
            assertThat(client.cacheIdentity(second,"password","101")).isEqualTo(identity);
            assertThatExceptionOfType(ApiException.class)
                .isThrownBy(()->client.cacheIdentity(second,"password","999"))
                .satisfies(error->assertThat(error.code()).isEqualTo("MANYIBAO_STORE_CHANGED"));
            assertThatExceptionOfType(ApiException.class)
                .isThrownBy(()->client.cacheIdentity(invalid,"invalid-password","101"))
                .satisfies(error->assertThat(error.code()).isEqualTo("MANYIBAO_AUTH_REJECTED"));
            assertThat(upstream.paths).containsExactly(ManyibaoClient.LOGIN,ManyibaoClient.PROFILE,
                ManyibaoClient.LOGIN,ManyibaoClient.PROFILE,ManyibaoClient.LOGIN);
        }
    }

    DemandModels.Delivery requested(boolean single){return requested(single?"":"YH001");}
    DemandModels.Delivery requested(String orderNo){return new DemandModels.Delivery("1001","101","门店","PS1001",orderNo,LocalDate.of(2026,10,27),"9","供应商","YQS");}
    @ParameterizedTest
    @ValueSource(strings = {"YH001", "YS202611050000000000_101"})
    void mergedDetailsUseStringIdAndOriginalHeadersAndDeduplicateExactRows(String orderNo)throws Exception{
        try(var server=new Upstream()){
            server.orderNo=orderNo;
            var result=server.client().demandDetails(account(),"password",requested(orderNo));
            assertThat(result).extracting(detail->detail.info().id()).containsExactly("1001","1002");
            assertThat(result.getFirst().lines()).hasSize(1);
            var sibling=result.get(1);
            assertThat(new ManyibaoResponseParser(json).demand(sibling.rawResponseJson(),sibling.info()))
                    .contains(sibling);
            assertThat(result.getFirst().lines().getFirst().quantity()).isEqualByComparingTo("2");
            assertThat(result.getFirst().lines().getFirst().materialId()).isEqualTo("27471");
            assertThat(result.getFirst().lines().getFirst().supplierName()).isEqualTo("明细供应商");
            assertThat(server.paths).contains(ManyibaoClient.DEMAND_MERGED).doesNotContain(ManyibaoClient.DEMAND_SINGLE);
            assertThat(server.detailBodies).containsExactly("{\"id\":\"1001\"}");
            try(var input=getClass().getResourceAsStream("/manyibao/native-demand-merged-contract.json")) {
                var nativeRequest=json.readTree(Objects.requireNonNull(input).readAllBytes());
                Map<String,String> expectedHeaders=new TreeMap<>();
                nativeRequest.path("headers").properties().forEach(entry->expectedHeaders.put(entry.getKey(),entry.getValue().asString()));
                assertThat(server.detailHeaders.getFirst()).isEqualTo(expectedHeaders);
                assertThat(server.detailBodies.getFirst()).isEqualTo(nativeRequest.path("body").asString());
            }
        }
    }
    @ParameterizedTest
    @ValueSource(strings = {"YH001", "YS202611050000000000_101"})
    void missingHistoricalMergeFallsBackToSingleAndUsesMaterialQty(String orderNo)throws Exception{
        try(var server=new Upstream()){
            server.fallback=true;
            server.orderNo=orderNo;
            var requested=requested(orderNo);
            var detail=server.client().demandDetails(account(),"password",requested).getFirst();
            assertThat(detail.lines().getFirst().quantity()).isEqualByComparingTo("4.5");
            assertThat(new ManyibaoResponseParser(json).demand(detail.rawResponseJson(),requested))
                    .containsExactly(detail);
            assertThat(server.paths).containsSubsequence(ManyibaoClient.DEMAND_MERGED,ManyibaoClient.DEMAND_SINGLE);
            assertThat(server.detailBodies).containsExactly("{\"id\":\"1001\"}","{\"id\":\"1001\"}");
        }
    }
    @Test void directSingleUsesTheSingleEndpointWithoutAMergeRequest()throws Exception{
        try(var server=new Upstream()){
            server.single=true;
            assertThat(server.client().demandDetails(account(),"password",requested(true)).getFirst().lines().getFirst().quantity()).isEqualByComparingTo("4.5");
            assertThat(server.paths).contains(ManyibaoClient.DEMAND_SINGLE).doesNotContain(ManyibaoClient.DEMAND_MERGED);
        }
    }
    @Test void numericJsonDecimalsArePreservedBeforeCachingAndStringSerialization()throws Exception {
        for(String value:List.of("0.0417","0.12345678","999999999999.12345678")) {
            try(var server=new Upstream()) {
                server.single=true;server.numericQuantity=new BigDecimal(value);
                var line=server.client().demandDetails(account(),"password",requested(true)).getFirst().lines().getFirst();
                assertThat(line.quantity().toPlainString()).isEqualTo(value);
                assertThat(line.requireQty().toPlainString()).isEqualTo(value);
                assertThat(line.price().toPlainString()).isEqualTo(value);
                assertThat(line.amount().toPlainString()).isEqualTo(value);
                assertThat(json.writeValueAsString(line)).contains("\"quantity\":\""+value+"\"");
            }
        }
    }
    @Test void historicalCacheWithoutSupplierMetadataRemainsReadable() {
        var line=json.readValue("{\"id\":\"line-id\",\"code\":\"delivery-code\",\"name\":\"货物\",\"quantity\":\"0.3333\"}",DemandModels.Line.class);
        assertThat(line.materialId()).isEmpty();assertThat(line.supplierName()).isEmpty();
        assertThat(line.quantity()).isEqualByComparingTo("0.3333");
    }
    @Test void completeBusinessReplyIncludesUnknownFieldsForFutureFeatures()throws Exception {
        try(var server=new Upstream()) {
            var result=server.client().demandDetails(account(),"password",requested(false));
            assertThat(result).allSatisfy(detail->assertThat(detail.rawResponseJson()).isEqualTo(server.rawBusinessResponse));
            assertThat(server.rawBusinessResponse).contains("123456789.123456789","\"opaque\":null","\"unmapped\"");
            assertThat(json.writeValueAsString(result)).doesNotContain("rawResponseJson","opaque");
        }
    }
    @Test void foreignStoresDatesSuppliersChildrenAndConflictingLinesAreRejected()throws Exception{
        for(String failure:List.of("store","date","supplier","child","conflict","number")){
            try(var server=new Upstream()){
                server.failure=failure;
                assertThatThrownBy(()->server.client().demandDetails(account(),"password",requested(false)))
                    .isInstanceOfSatisfying(ApiException.class,error->assertThat(error.code()).isEqualTo("MANYIBAO_INVALID_DEMAND_DATA"));
            }
        }
    }
    @Test void driverListMatchesNativePaginationRequests() throws Exception {
        try (var server = new Upstream()) {
            var client = server.client();
            var month = YearMonth.of(2026, 10);
            var start = month.atDay(27);
            var end = month.plusMonths(1).atDay(2);
            client.driverPage(account(), "password", 1, null, null);
            client.driverPage(account(), "password", 2, null, null);
            client.driverPage(account(), "password", 1, month.atDay(1), month.atEndOfMonth());
            client.driverPage(account(), "password", 1, start, end);

            assertThat(server.paths).containsExactly(ManyibaoClient.LOGIN, ManyibaoClient.PROFILE,
                    ManyibaoClient.DRIVER_LIST, ManyibaoClient.DRIVER_LIST, ManyibaoClient.DRIVER_LIST, ManyibaoClient.DRIVER_LIST);
            assertThat(server.detailBodies).containsExactly(
                    "{\"page\":{\"pageSize\":30,\"currentPage\":1},\"evaluationStatus\":\"\"}",
                    "{\"page\":{\"pageSize\":30,\"currentPage\":2},\"evaluationStatus\":\"\"}",
                    "{\"page\":{\"pageSize\":30,\"currentPage\":1},\"deliveryDateBegin\":\"2026-10-01\",\"deliveryDateEnd\":\"2026-10-31\",\"evaluationStatus\":\"\"}",
                    "{\"page\":{\"pageSize\":30,\"currentPage\":1},\"deliveryDateBegin\":\"2026-10-27\",\"deliveryDateEnd\":\"2026-11-02\",\"evaluationStatus\":\"\"}");
        }
    }

    @Test
    void downloadsDriverPdfAsBinaryOnEveryRequestAndChecksStore() throws Exception {
        try (var upstream = new Upstream()) {
            var client = upstream.client();
            var requested = new DemandModels.Delivery("driver:2657136", "101", "门店", "YS1001", "YS1001",
                    LocalDate.of(2026, 10, 30), "", "", "delivery_driver_order");
            var foreign = new DemandModels.Delivery(requested.id(), "999", requested.storeName(),
                    requested.billNo(), requested.upBillNo(), requested.deliverDate(), "", "", requested.billType());
            assertThatThrownBy(() -> client.driverPdf(account(), "password", foreign)).isInstanceOf(ApiException.class);
            assertThat(upstream.paths).doesNotContain(ManyibaoClient.DRIVER_PDF);

            upstream.pdfFailure = "expired";
            assertThat(client.driverPdf(account(), "password", requested)).isEqualTo(upstream.pdf);
            assertThat(client.driverPdf(account(), "password", requested)).isEqualTo(upstream.pdf);
            assertThat(upstream.detailBodies).containsExactly("{\"id\":2657136}", "{\"id\":2657136}", "{\"id\":2657136}");
            assertThat(upstream.paths).containsExactly(ManyibaoClient.LOGIN, ManyibaoClient.PROFILE,
                    ManyibaoClient.DRIVER_PDF, ManyibaoClient.LOGIN, ManyibaoClient.PROFILE,
                    ManyibaoClient.DRIVER_PDF, ManyibaoClient.DRIVER_PDF);

            upstream.pdfFailure = "invalid";
            assertThatExceptionOfType(ApiException.class).isThrownBy(() -> client.driverPdf(account(), "password", requested))
                    .satisfies(error -> assertThat(error.code()).isEqualTo("MANYIBAO_INVALID_DRIVER_PDF"));
        }
    }

    @Test
    void downloadRequiresAListedOrderAndReturnsAnUncachedAttachment() {
        var accounts = mock(ManyibaoAccountMapper.class);
        var documents = mock(DemandMapper.class);
        var cipher = mock(ManyibaoPasswordCipher.class);
        var gateway = mock(DemandGateway.class);
        var transactions = mock(TransactionTemplate.class);
        var service = new DemandService(accounts, cipher, gateway, documents, transactions);
        var controller = new DemandController(service, null, null, null, null);
        var account = account();
        var user = new SessionPrincipal(1, "fixture", 1);
        var document = new DemandDocument(1, 1, "driver:101", "101", "门店", "YS101", "YS101",
                LocalDate.of(2026, 10, 30), "", "", "delivery_driver_order", null, null);
        when(accounts.find(1, 1)).thenReturn(account);

        assertThatThrownBy(() -> controller.downloadDriverPdf(user, 1, document.remoteId()))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.downloadDriverPdf(2, 1, document.remoteId()))
                .isInstanceOf(ApiException.class);
        verifyNoInteractions(gateway, cipher);

        byte[] original = "%PDF-1.7".getBytes(StandardCharsets.US_ASCII);
        when(documents.document(1, 1, document.remoteId())).thenReturn(document);
        when(cipher.decrypt(1, account.username(), account.passwordCiphertext())).thenReturn("password");
        when(gateway.driverPdf(account, "password", document.info())).thenReturn(original);
        for (int attempt = 0; attempt < 2; attempt++) {
            var response = controller.downloadDriverPdf(user, 1, document.remoteId());
            assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PDF);
            assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
            assertThat(response.getHeaders().getContentDisposition().getFilename()).isEqualTo("门店送货单_YS101.pdf");
            assertThat(response.getBody()).isEqualTo(original);
        }
        verify(gateway, times(2)).driverPdf(account, "password", document.info());
        verify(documents, times(3)).document(1, 1, document.remoteId());
        verifyNoMoreInteractions(documents);
        verifyNoInteractions(transactions);
    }

    class Upstream implements AutoCloseable{
        final HttpServer server;final List<String> paths=new ArrayList<>(),detailBodies=new ArrayList<>();
        final List<Map<String,String>> detailHeaders=new ArrayList<>();
        String failure="",rawBusinessResponse="",orderNo="YH001";boolean single,fallback;BigDecimal numericQuantity;
        String pdfFailure = "";
        final byte[] pdf = "%PDF-1.7\n%âãÏÓ\n%%EOF\n".getBytes(StandardCharsets.ISO_8859_1);
        Upstream()throws Exception{
            server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
            server.createContext("/",exchange->{
                String path=exchange.getRequestURI().getPath();paths.add(path);
                String body=new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8);
                Object data;
                if(path.equals(ManyibaoClient.LOGIN)){
                    if ("invalid-password".equals(json.readTree(body).path("passWord").asString())) {
                        exchange.sendResponseHeaders(401,-1);
                        exchange.close();
                        return;
                    }
                    data=Map.of("token","synthetic-token");
                }
                else if(path.equals(ManyibaoClient.PROFILE))data=Map.of("loginUser",Map.of("sysUser",Map.of("id",1,"username","fixture","storeId","101")));
                else if (path.equals(ManyibaoClient.DRIVER_PDF)) {
                    assertThat(exchange.getRequestMethod()).isEqualTo("POST");
                    assertThat(exchange.getRequestHeaders().getFirst("Referer")).endsWith("/380/page-frame.html");
                    assertThat(exchange.getRequestHeaders().getFirst("User-Agent")).contains("XWEB/25799");
                    assertThat(exchange.getRequestHeaders().getFirst("x-token")).isEqualTo("synthetic-token");
                    detailBodies.add(body);
                    byte[] response = pdf;
                    String contentType = "application/pdf";
                    if (pdfFailure.equals("expired")) {
                        pdfFailure = "";
                        contentType = "application/json; charset=utf-8";
                        response = "{\"code\":401}".getBytes(StandardCharsets.UTF_8);
                    } else if (pdfFailure.equals("invalid")) {
                        response = "not a PDF".getBytes(StandardCharsets.UTF_8);
                    }
                    exchange.getResponseHeaders().set("Content-Type", contentType);
                    exchange.sendResponseHeaders(200, response.length);
                    try (var output = exchange.getResponseBody()) {
                        output.write(response);
                    }
                    return;
                }
                else if (path.equals(ManyibaoClient.DRIVER_LIST)) {
                    assertThat(exchange.getRequestMethod()).isEqualTo("POST");
                    detailBodies.add(body);
                    int page = json.readTree(body).path("page").path("currentPage").asInt();
                    data = Map.of("total", 0, "size", 30, "current", page, "pages", 0, "records", List.of());
                }
                else{
                    assertThat(exchange.getRequestMethod()).isEqualTo("POST");
                    assertThat(exchange.getRequestHeaders().getFirst("xweb_xhr")).isEqualTo("1");
                    assertThat(exchange.getRequestHeaders().getFirst("Accept-Encoding")).isEqualTo("gzip, deflate, br");
                    assertThat(exchange.getRequestHeaders().getFirst("x-token")).isEqualTo(exchange.getRequestHeaders().getFirst("x-token-mini"));
                    detailBodies.add(body);
                    Map<String,String> headers=new TreeMap<>();
                    exchange.getRequestHeaders().forEach((name,values)->{if(!name.equalsIgnoreCase("Host"))headers.put(name.toLowerCase(Locale.ROOT),String.join(",",values));});
                    detailHeaders.add(headers);
                    var info=new HashMap<String,Object>();
                    info.put("id","1001");info.put("storeId",failure.equals("store")?"999":"101");info.put("storeName","门店");
                    info.put("billNo","PS1001");info.put("upBillNo",single?"":orderNo);info.put("deliverDate",failure.equals("date")?"2026-10-28":"2026-10-27");
                    info.put("supplierId",failure.equals("supplier")?"999":"9");info.put("supplierName","供应商");info.put("billType","YQS");
                    if(path.equals(ManyibaoClient.DEMAND_SINGLE))data=Map.of("info",info,"list",List.of(Map.of("id","L1","billId","1001","billNo","PS1001","materialNum","D1","materialName","鸡肉","unitName","箱","materialQty",numericQuantity==null?"4.5":numericQuantity,"requireQty",numericQuantity==null?"4.5":numericQuantity,"price",numericQuantity==null?"1":numericQuantity,"totalAmount",numericQuantity==null?"1":numericQuantity)));
                    else if(fallback)data=Map.of("info",info,"list",Collections.singletonList(null),"mergeInfoList",List.of());
                    else{
                        var first=new HashMap<String,Object>();first.put("id","L1");first.put("billId",failure.equals("child")?"999":"1001");first.put("billNo","PS1001");
                        first.put("materialNum","D1");first.put("materialName","鸡肉");first.put("unitName","箱");first.put("materialDeliveryQty",failure.equals("number")?"invalid":"2");
                        first.put("materialId",27471);first.put("supplierName","明细供应商");
                        first.put("unmapped",Map.of("futureField","保留原值"));
                        var duplicate=new HashMap<>(first);if(failure.equals("conflict"))duplicate.put("materialDeliveryQty","3");
                        var second=new HashMap<>(first);second.put("id","L2");second.put("billId","1002");second.put("billNo","PS1002");
                        data=Map.of("info",info,"list",List.of(first,duplicate,second),"mergeInfoList",List.of(Map.of("id","1001","originVoucherNo","PS1001"),Map.of("id","1002","originVoucherNo","PS1002")));
                    }
                }
                String raw="{ \"code\":200,\"trace\":{\"opaque\":null,\"precision\":123456789.123456789},\"data\":"+json.writeValueAsString(data)+" }";
                if(path.equals(ManyibaoClient.DEMAND_SINGLE)||path.equals(ManyibaoClient.DEMAND_MERGED))rawBusinessResponse=raw;
                byte[] response=raw.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200,response.length);exchange.getResponseBody().write(response);exchange.close();
            });server.start();
        }
        ManyibaoClient client(){return new ManyibaoClient(json,"http://127.0.0.1:"+server.getAddress().getPort(),"synthetic-key",0);}
        public void close(){server.stop(0);}
    }
}
