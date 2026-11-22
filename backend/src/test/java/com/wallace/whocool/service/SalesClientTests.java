package com.wallace.whocool.service;

import com.sun.net.httpserver.HttpServer;
import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class SalesClientTests {
    final JsonMapper json=JsonMapper.builder().build();
    final LocalDate start=LocalDate.parse("2026-10-01"), end=LocalDate.parse("2026-10-19");
    ManyibaoAccount account(String ciphertext) { return new ManyibaoAccount(11,3,"fixture",ciphertext,"",OffsetDateTime.now(),OffsetDateTime.now()); }
    @Test void freshRangeQueriesUseIsolatedCookiesAndExactProtocol() throws Exception {
        try(var upstream=new Upstream()) {
            var client=upstream.client();
            var first=client.sales(account("enc"),"private-password",start,end);
            var second=client.sales(account("enc"),"private-password",end,end);
            assertThat(first.rows()).hasSize(1);
            assertThat(first.rows().getFirst().code()).isEqualTo("001");
            assertThat(first.rows().getFirst().quantity().toPlainString()).isEqualTo("0.123456789123456789");
            assertThat(second.startDate()).isEqualTo(end);
            assertThat(upstream.chartCount).isEqualTo(2);
            assertThat(upstream.dashboardCookies).containsExactly("");
            assertThat(upstream.chartCookies).allMatch(value->value.contains("bi_session=fresh"));
            assertThat(upstream.privateHeader).isFalse();
            var payload=json.readTree(upstream.bodies.getFirst());
            assertThat(payload.path("querys").path("organId").asString()).isEqualTo("90");
            assertThat(payload.path("querys").path("ifWholeStore").asString()).isEqualTo("false");
            assertThat(payload.path("resourceHash").asString()).isEqualTo(SalesReportProtocol.RESOURCE);
            var dates=new HashMap<String,String>();
            payload.path("conditions").forEach(row->dates.put(row.path("k").asString(),row.path("v").asString()));
            assertThat(dates).containsEntry("date1",start.toString()).containsEntry("date2",end.toString()).containsEntry("select","3");
            assertThat(json.writeValueAsString(first)).doesNotContain("csrf","private","bi_session");
        }
    }
    @Test void credentialChangesOrDifferentAccountsNeverReuseBiSessions() throws Exception {
        try(var upstream=new Upstream()) {
            var client=upstream.client();
            client.sales(account("enc"),"private",start,end);
            client.sales(account("changed"),"private-new",start,end);
            var other=new ManyibaoAccount(22,4,"fixture","enc-other","",OffsetDateTime.now(),OffsetDateTime.now());
            client.sales(other,"private-other",start,end);
            assertThat(upstream.dashboardCookies).containsExactly("","","");
            assertThat(upstream.chartCount).isEqualTo(3);
        }
    }
    @Test void rejectedReusedSessionRebuildsOnceButRateLimitsAreNeverRetried() throws Exception {
        try(var upstream=new Upstream()) {
            var client=upstream.client();
            client.sales(account("enc"),"private",start,end);
            upstream.rejectNextChart=true;
            client.sales(account("enc"),"private",end,end);
            assertThat(upstream.chartCount).isEqualTo(3);
            assertThat(upstream.dashboardCookies).hasSize(2);
            upstream.chartStatus=429;
            assertThatThrownBy(()->client.sales(account("enc"),"private",start,end)).isInstanceOf(ApiException.class);
            assertThat(upstream.chartCount).isEqualTo(4);
            assertThat(upstream.dashboardCookies).hasSize(2);
        }
    }
    @Test void malformedReportKeepsSessionAndRevokedPermissionCannotUseCachedSession() throws Exception {
        try(var upstream=new Upstream()) {
            var client=upstream.client();
            client.sales(account("enc"),"private",start,end);
            upstream.response="{}";
            assertThatThrownBy(()->client.sales(account("enc"),"private",start,end)).isInstanceOf(ApiException.class);
            upstream.response=report("2");
            client.sales(account("enc"),"private",start,end);
            assertThat(upstream.dashboardCookies).hasSize(1);
            upstream.failure="permission";
            assertThatThrownBy(()->client.sales(account("enc"),"private",start,end)).isInstanceOf(ApiException.class);
            assertThat(upstream.chartCount).isEqualTo(3);
        }
    }

    static class TestClock extends java.time.Clock {
        java.time.Instant now=java.time.Instant.parse("2026-10-30T00:00:00Z");
        void advance(java.time.Duration duration) { now=now.plus(duration); }
        public java.time.ZoneId getZone() { return java.time.ZoneOffset.UTC; }
        public java.time.Clock withZone(java.time.ZoneId zone) { return this; }
        public java.time.Instant instant() { return now; }
    }
    @Test void activeTokenUsesTwelveHourIdleLimitWhileBiUsesTwoHours() throws Exception {
        try(var upstream=new Upstream()) {
            var client=upstream.client();
            client.sales(account("enc"),"private",start,end);
            upstream.clock.advance(java.time.Duration.ofMinutes(31));
            client.sales(account("enc"),"private",start,end);
            assertThat(upstream.dashboardCookies).hasSize(1);
            for(int hour=0;hour<13;hour++) {
                upstream.clock.advance(java.time.Duration.ofHours(1));
                client.sales(account("enc"),"private",start,end);
            }
            assertThat(upstream.loginCount).isEqualTo(1);
            assertThat(upstream.dashboardCookies).hasSize(1);
            upstream.clock.advance(java.time.Duration.ofHours(2));
            client.sales(account("enc"),"private",start,end);
            assertThat(upstream.loginCount).isEqualTo(1);
            assertThat(upstream.dashboardCookies).hasSize(2);
            upstream.clock.advance(java.time.Duration.ofHours(11).plusMinutes(59));
            client.sales(account("enc"),"private",start,end);
            assertThat(upstream.loginCount).isEqualTo(1);
            assertThat(upstream.dashboardCookies).hasSize(3);
            // 成功使用重置闲置计时，满12小时才回收Token及其BI会话。
            upstream.clock.advance(java.time.Duration.ofHours(12));
            client.sales(account("enc"),"private",start,end);
            assertThat(upstream.loginCount).isEqualTo(2);
            assertThat(upstream.dashboardCookies).hasSize(4);
        }
    }
    @Test void expiredTokenRelogsOnceAndPersistentAuthFailureStops() throws Exception {
        try(var upstream=new Upstream()) {
            var client=upstream.client(); client.sales(account("enc"),"private",start,end);
            upstream.rejectNextProfile=true;
            client.sales(account("enc"),"private",start,end);
            assertThat(upstream.loginCount).isEqualTo(2);
            assertThat(upstream.dashboardCookies).hasSize(2);
            upstream.profileStatus=401;
            assertThatThrownBy(()->client.sales(account("enc"),"private",start,end)).isInstanceOf(ApiException.class);
            assertThat(upstream.loginCount).isEqualTo(3);
            assertThat(upstream.chartCount).isEqualTo(2);
        }
    }
    @Test void permissionAndBusinessFailuresDoNotRelogOrDiscardValidToken() throws Exception {
        try(var upstream=new Upstream()) {
            var client=upstream.client();client.sales(account("enc"),"private",start,end);
            upstream.profileStatus=403;
            assertThatThrownBy(()->client.sales(account("enc"),"private",start,end))
                .isInstanceOfSatisfying(ApiException.class,error->assertThat(error.code()).isEqualTo("MANYIBAO_FORBIDDEN"));
            upstream.profileStatus=200;
            upstream.response="{\"status\":500}";
            assertThatThrownBy(()->client.sales(account("enc"),"private",start,end)).isInstanceOf(ApiException.class);
            upstream.response=report("3");client.sales(account("enc"),"private",start,end);
            assertThat(upstream.loginCount).isEqualTo(1);
            assertThat(upstream.chartCount).isEqualTo(3);
        }
    }
    @Test void ordinaryBiForbiddenDoesNotRebuildButExplicitCsrfFailureDoes() throws Exception {
        try(var upstream=new Upstream()) {
            var client=upstream.client();client.sales(account("enc"),"private",start,end);
            upstream.chartStatus=403;
            assertThatThrownBy(()->client.sales(account("enc"),"private",start,end))
                .isInstanceOfSatisfying(ApiException.class,error->assertThat(error.code()).isEqualTo("SALES_FORBIDDEN"));
            assertThat(upstream.dashboardCookies).hasSize(1);
            upstream.chartStatus=200;upstream.csrfFailure=true;
            client.sales(account("enc"),"private",start,end);
            assertThat(upstream.dashboardCookies).hasSize(2);
            assertThat(upstream.chartCount).isEqualTo(4);
            assertThat(upstream.loginCount).isEqualTo(1);
        }
    }
    @Test void serverCookieDeletionReopensDashboardWithoutRelogin() throws Exception {
        try(var upstream=new Upstream()) {
            var client=upstream.client();client.sales(account("enc"),"private",start,end);
            upstream.deleteCookie=true;client.sales(account("enc"),"private",start,end);
            client.sales(account("enc"),"private",start,end);
            assertThat(upstream.dashboardCookies).hasSize(2);
            assertThat(upstream.loginCount).isEqualTo(1);
        }
    }

    @Test void actualWireRequestsMatchSanitizedNativeCaptures() throws Exception {
        var contract=json.readTree(Objects.requireNonNull(getClass().getResourceAsStream("/manyibao/native-sales-contract.json")).readAllBytes());
        assertThat(contract.path("sourceCaptureDirectory").asString()).isEqualTo("20261030-022129-ca6fa544");
        assertThat(contract.path("validatedSalesResponses").asInt()).isEqualTo(2);
        for(String name:List.of("range","same-day")) try(var upstream=new Upstream()) {
            var expected=contract.path("requests").path(name);
            upstream.response=json.writeValueAsString(expected.path("response"));
            var first=LocalDate.parse(expected.path("startDate").asString());
            var last=LocalDate.parse(expected.path("endDate").asString());
            var result=upstream.client().sales(account("enc"),"private-password",first,last);
            assertThat(result.rows()).hasSize(expected.path("originalResponseRowCount").asInt());
            assertThat(upstream.bodies.getFirst()).isEqualTo(expected.path("body").asString());
            for(String key:List.of("dashboard",name)) {
                var capture=contract.path("requests").path(key);
                String path=capture.path("path").asString();
                var wire=upstream.wire.get(path);
                assertThat(wire.get("method")).isEqualTo(capture.path("method").asString());
                assertThat(wire.get("version")).isEqualTo(capture.path("httpVersion").asString());
                capture.path("headers").properties().forEach(header->assertThat(wire.get(header.getKey()))
                    .as("native %s %s",key,header.getKey())
                    .isEqualTo(header.getValue().asString().replace("https://hkbi2.whocool.cn",upstream.origin())));
                assertThat(wire).doesNotContainKeys("x-token","x-token-mini");
            }
            var module=contract.path("requests").path("modules");
            var moduleWire=upstream.wire.get(ManyibaoClient.SALES_MODULES);
            module.path("headers").properties().forEach(header->assertThat(moduleWire.get(header.getKey()))
                .as("latest native module %s",header.getKey()).isEqualTo(header.getValue().asString()));
            assertThat(moduleWire.get("body")).isEqualTo(module.path("body").asString());
            assertThat(moduleWire.get("method")).isEqualTo("POST");
            var dashboard=upstream.wire.get(SalesReportProtocol.DASHBOARD);
            assertThat(dashboard.get("query")).isEqualTo(contract.path("requests").path("dashboard").path("query").asString());
            assertThat(dashboard).doesNotContainKeys("origin","referer");
            assertThat(upstream.wire.get(SalesReportProtocol.CHART).get("content-length"))
                .isEqualTo(Integer.toString(upstream.bodies.getFirst().getBytes(StandardCharsets.UTF_8).length));
        }
    }

    @Test void missingPermissionsWrongStoreAndMissingCsrfStopBeforeChart() throws Exception {
        for(String failure:List.of("permission","store","csrf")) try(var upstream=new Upstream()) {
            upstream.failure=failure;
            assertThatThrownBy(()->upstream.client().sales(account("enc"),"private",start,end)).isInstanceOf(ApiException.class);
            assertThat(upstream.chartCount).isZero();
        }
    }
    @Test void emptyMalformedAndFailedReportsAreDistinct() throws Exception {
        try(var upstream=new Upstream()) {
            upstream.response="{\"status\":0,\"data\":{\"isDataEmpty\":true,\"rows\":[],\"columns\":[]}}";
            assertThat(upstream.client().sales(account("enc"),"private",end,end).rows()).isEmpty();
        }
        for(String response:List.of("{}","{\"status\":500,\"msg\":\"private-server\"}",
                "{\"status\":0,\"data\":{\"rows\":[],\"columns\":[]}}",report("NaN"),report("true"))) {
            try(var upstream=new Upstream()) {
                upstream.response=response;
                assertThatThrownBy(()->upstream.client().sales(account("enc"),"private",start,end))
                    .isInstanceOfSatisfying(ApiException.class,error->assertThat(error.getMessage()).doesNotContain("private-server"));
            }
        }
    }
    @Test void redirectsAndRateLimitsAreNotRetried() throws Exception {
        for(int status:List.of(302,403,429)) try(var upstream=new Upstream()) {
            upstream.chartStatus=status;
            assertThatThrownBy(()->upstream.client().sales(account("enc"),"private",start,end)).isInstanceOf(ApiException.class);
            assertThat(upstream.chartCount).isEqualTo(1);
        }
    }
    @Test void invalidRangeAndForeignAccountNeverContactUpstream() {
        var accounts=mock(ManyibaoAccountMapper.class); var cipher=mock(ManyibaoPasswordCipher.class); var client=mock(ManyibaoClient.class);
        var service=new SalesService(accounts,cipher,client,mock(SalesRecordService.class));
        assertThatThrownBy(()->service.query(3,11,end,start)).isInstanceOf(ApiException.class);
        verifyNoInteractions(accounts,cipher,client);
        assertThatThrownBy(()->service.query(4,11,start,end)).isInstanceOf(ApiException.class);
        verify(accounts).find(4,11); verifyNoInteractions(cipher,client);
    }
    @Test
    void credentialChangesDiscardResultsAndSuccessOnlyReadsAccounts() {
        var accounts = mock(ManyibaoAccountMapper.class);
        var cipher = mock(ManyibaoPasswordCipher.class);
        var client = mock(ManyibaoClient.class);
        var records = mock(SalesRecordService.class);
        var before = account("enc");
        var report = SalesReportProtocol.parse(json.readTree(report("1")), start, end);
        when(accounts.find(3, 11)).thenReturn(before, before, before, account("changed"));
        when(cipher.decrypt(3, "fixture", "enc")).thenReturn("private");
        when(client.sales(before, "private", start, end)).thenReturn(report);
        var service = new SalesService(accounts, cipher, client, records);

        service.query(3, 11, start, end);

        assertThatThrownBy(() -> service.query(3, 11, start, end))
                .isInstanceOfSatisfying(ApiException.class,
                        error -> assertThat(error.code()).isEqualTo("MANYIBAO_ACCOUNT_CHANGED"));
        verify(accounts, times(4)).find(3, 11);
        verifyNoMoreInteractions(accounts);
        verify(records).save(before, report);
        verifyNoMoreInteractions(records);
    }
    static String report(String count) { return "{\"status\":0,\"data\":{\"columns\":[{\"id\":\"item_num\"},{\"id\":\"item_name\"},{\"id\":\"item_count\"}],\"rows\":[{\"item_num\":\"001\",\"item_name\":\"鸡腿堡\",\"item_count\":\""+count+"\"}]}}"; }
    class Upstream implements AutoCloseable {
        final HttpServer server; String failure="",response=report("0.123456789123456789"); int chartCount,chartStatus=200,loginCount,profileStatus=200; boolean privateHeader,rejectNextChart,rejectNextProfile,csrfFailure,deleteCookie;
        final TestClock clock=new TestClock();
        final Map<String,Map<String,String>> wire=new HashMap<>();
        final List<String> dashboardCookies=new ArrayList<>(),chartCookies=new ArrayList<>(),bodies=new ArrayList<>();
        Upstream() throws Exception {
            server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
            server.createContext("/",exchange->{
                String path=exchange.getRequestURI().getPath(),body=""; int status=200;
                if(path.equals(ManyibaoClient.LOGIN)) { loginCount++; body="{\"code\":200,\"data\":{\"token\":\"private-token\"}}"; }
                else if(path.equals(ManyibaoClient.PROFILE)) {
                    status=rejectNextProfile?401:profileStatus; rejectNextProfile=false;
                    body="{\"code\":200,\"data\":{\"loginUser\":{\"sysUser\":{\"id\":25,\"storeId\":"+(failure.equals("store")?"0":"90")+",\"username\":\"fixture\",\"jobTitle\":\"storeManager\",\"ifWholeStore\":false}}}}";
                } else if(path.equals(ManyibaoClient.SALES_MODULES)) {
                    var captured=new HashMap<String,String>();
                    exchange.getRequestHeaders().forEach((key,values)->captured.put(key.toLowerCase(Locale.ROOT),String.join("; ",values)));
                    captured.put("body",new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8));
                    captured.put("method",exchange.getRequestMethod());
                    wire.put(path,captured);
                    body=json.writeValueAsString(Map.of("code",200,"data",List.of(Map.of("id",14607,"newUrl",failure.equals("permission")?"https://evil.invalid":"https://hkbi2.whocool.cn"+SalesReportProtocol.DASHBOARD))));
                } else {
                    var captured=new HashMap<String,String>();
                    exchange.getRequestHeaders().forEach((key,values)->captured.put(key.toLowerCase(Locale.ROOT),String.join("; ",values)));
                    captured.put("method",exchange.getRequestMethod()); captured.put("version",exchange.getProtocol());
                    if(exchange.getRequestURI().getRawQuery()!=null) captured.put("query",exchange.getRequestURI().getRawQuery());
                    wire.put(path,captured);
                    privateHeader|=exchange.getRequestHeaders().containsKey("x-token") || exchange.getRequestHeaders().containsKey("x-token-mini") || exchange.getRequestURI().toString().contains("sign=");
                    String cookie=exchange.getRequestHeaders().getFirst("Cookie");
                    if(path.equals(SalesReportProtocol.DASHBOARD)) {
                        dashboardCookies.add(cookie==null?"":cookie);
                        exchange.getResponseHeaders().add("Set-Cookie","bi_session=fresh; Path=/; HttpOnly");
                        body=failure.equals("csrf")?"<html/>":"<html><meta content='fresh-csrf' name='csrf-token'/></html>";
                    } else if(path.equals(SalesReportProtocol.CHART)) {
                        chartCount++; chartCookies.add(cookie==null?"":cookie);
                        bodies.add(new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8));
                        if(!"fresh-csrf".equals(exchange.getRequestHeaders().getFirst("csrf-token"))) status=403;
                        else if(rejectNextChart) { status=401; rejectNextChart=false; }
                        else status=chartStatus;
                        body=response;
                        if(csrfFailure) { status=403; body="{\"code\":\"EBADCSRFTOKEN\"}"; csrfFailure=false; }
                        if(deleteCookie) { exchange.getResponseHeaders().add("Set-Cookie","bi_session=; Path=/; Max-Age=0"); deleteCookie=false; }
                    } else status=404;
                }
                byte[] bytes=body.getBytes(StandardCharsets.UTF_8); exchange.sendResponseHeaders(status,bytes.length);
                exchange.getResponseBody().write(bytes); exchange.close();
            }); server.start();
        }
        String origin() { return "http://127.0.0.1:"+server.getAddress().getPort(); }
        ManyibaoClient client() { return new ManyibaoClient(json,origin(),"fixture-key",0,origin(),clock); }
        public void close() { server.stop(0); }
    }
}
