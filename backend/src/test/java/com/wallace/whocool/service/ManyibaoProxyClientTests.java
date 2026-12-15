package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.entity.ManyibaoAccount;
import java.net.URI;
import java.net.http.*;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ManyibaoProxyClientTests {
    final JsonMapper json=JsonMapper.builder().build();
    final LocalDate start=LocalDate.of(2026,10,1),end=LocalDate.of(2026,10,19);
    ManyibaoAccount account(long id) {return new ManyibaoAccount(id,3,"fixture","enc","",OffsetDateTime.now(),OffsetDateTime.now());}

    @Test void loginMobileAndBiRequestsAllCarryTheCurrentAccountIdToThePool() throws Exception {
        try(var fixture=new Fixture()) {
            fixture.client.sales(account(11),"private-password",start,end);
            assertThat(fixture.ids).containsOnly(11L);
            assertThat(fixture.paths).contains(ManyibaoClient.LOGIN,ManyibaoClient.PROFILE,ManyibaoClient.SALES_MODULES,
                    SalesReportProtocol.DASHBOARD,SalesReportProtocol.CHART);
            fixture.ids.clear();
            fixture.client.sales(account(22),"other-password",start,end);
            assertThat(fixture.ids).containsOnly(22L);
            assertThat(fixture.upstream.loginCount).isEqualTo(2);
        }
    }

    @Test void aFailedProxyDiscardsTokenCookiesAndCsrfBeforeRebuildingTheWholeQuery() throws Exception {
        try(var fixture=new Fixture()) {
            fixture.client.sales(account(11),"private-password",start,end);
            fixture.paths.clear();fixture.failNextChart=true;
            assertThat(fixture.client.sales(account(11),"private-password",start,end).rows()).hasSize(1);
            assertThat(fixture.upstream.loginCount).isEqualTo(2);
            assertThat(fixture.upstream.dashboardCookies).containsExactly("","");
            assertThat(fixture.paths).containsSubsequence(SalesReportProtocol.CHART,ManyibaoClient.LOGIN,
                    ManyibaoClient.PROFILE,SalesReportProtocol.DASHBOARD,SalesReportProtocol.CHART);
        }
    }

    @Test void deadProxiesStopAfterThreeAttemptsAndNeverUseADirectFallback() throws Exception {
        var pool=mock(ManyibaoProxyPool.class);
        when(pool.exchange(anyLong(),any(),any())).thenThrow(failed());
        var client=new ManyibaoClient(json,"https://mobile.whocool.cn","fixture",0,pool);
        assertThatThrownBy(()->client.sales(account(11),"private-password",start,end))
                .isInstanceOfSatisfying(ApiException.class,error->assertThat(error.code()).isEqualTo(ManyibaoProxyPool.FAILED));
        verify(pool,times(3)).exchange(eq(11L),any(),any());
        assertThatThrownBy(()->new ManyibaoClient(json,"https://mobile.whocool.cn","fixture",0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void rateLimitsAndPermissionsDoNotRetryTheOperationOnAnotherProxy() throws Exception {
        for(int status:List.of(403,429)) try(var fixture=new Fixture()) {
            fixture.upstream.chartStatus=status;
            assertThatThrownBy(()->fixture.client.sales(account(11),"private-password",start,end)).isInstanceOf(ApiException.class);
            assertThat(fixture.upstream.loginCount).isEqualTo(1);
            assertThat(fixture.upstream.chartCount).isEqualTo(1);
            assertThat(fixture.paths.stream().filter(SalesReportProtocol.CHART::equals).count()).isEqualTo(1);
        }
    }

    private static ApiException failed() {return new ApiException(HttpStatus.BAD_GATEWAY,ManyibaoProxyPool.FAILED,"代理连接失败");}

    /** 将生产请求交给隔离的本地协议接收器；不使用真实账号或外部代理。 */
    private class Fixture implements AutoCloseable {
        final SalesClientTests protocol=new SalesClientTests();
        final SalesClientTests.Upstream upstream=protocol.new Upstream();
        final HttpClient local=HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build();
        final ManyibaoProxyPool pool=mock(ManyibaoProxyPool.class);
        final ManyibaoClient client;
        final List<Long> ids=new ArrayList<>();
        final List<String> paths=new ArrayList<>();
        boolean failNextChart;
        @SuppressWarnings("unchecked") Fixture() throws Exception {
            when(pool.exchange(anyLong(),any(),any())).thenAnswer(invocation->{
                ManyibaoProxyPool.Dispatch<byte[]> dispatch = invocation.getArgument(2);
                return dispatch.execute(request -> {
                assertThat(request.uri().getScheme()).isEqualTo("https");
                    ids.add(invocation.getArgument(0));paths.add(request.uri().getPath());
                    if(failNextChart && request.uri().getPath().equals(SalesReportProtocol.CHART)) {
                        failNextChart=false;throw failed();
                    }
                    String query=request.uri().getRawQuery();
                    var builder=HttpRequest.newBuilder(URI.create(upstream.origin()+request.uri().getRawPath()+(query==null?"":"?"+query)))
                            .version(HttpClient.Version.HTTP_1_1).method(request.method(),request.bodyPublisher().orElse(HttpRequest.BodyPublishers.noBody()));
                    request.headers().map().forEach((key,values)->values.forEach(value->builder.header(key,value)));
                    var received=local.send(builder.build(),HttpResponse.BodyHandlers.ofByteArray());
                    HttpResponse<byte[]> response=mock(HttpResponse.class);
                    when(response.statusCode()).thenReturn(received.statusCode());
                    when(response.headers()).thenReturn(received.headers());
                    when(response.body()).thenReturn(received.body());
                    when(response.version()).thenReturn(request.uri().getHost().equals("mobile.whocool.cn")?HttpClient.Version.HTTP_2:HttpClient.Version.HTTP_1_1);
                    return response;
                });
            });
            client=new ManyibaoClient(json,"https://mobile.whocool.cn","fixture-key",0,pool);
        }
        public void close() {local.close();upstream.close();}
    }
}
