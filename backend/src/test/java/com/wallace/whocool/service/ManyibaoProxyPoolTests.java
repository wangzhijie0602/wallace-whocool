package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.entity.ManyibaoProxyAddress;
import com.wallace.whocool.entity.ManyibaoProxyBinding;
import com.wallace.whocool.mapper.ManyibaoProxyMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.SSLHandshakeException;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ManyibaoProxyPoolTests {
    static final String PROVIDER_KEY="fixture-provider";
    static final ManyibaoPasswordCipher CIPHER=new ManyibaoPasswordCipher(java.util.Base64.getEncoder().encodeToString(new byte[32]),"unused-test-key");
    final ManyibaoProxyAddress first=new ManyibaoProxyAddress("8.8.8.8",8080),second=new ManyibaoProxyAddress("1.1.1.1",3128);
    final HttpRequest request=HttpRequest.newBuilder(URI.create("https://mobile.whocool.cn/test")).timeout(Duration.ofSeconds(5)).build();

    @Test void accountsAcquireIndependentlyAndKeepBindingsAcrossSessionAndProcessRestarts() throws Exception {
        var db=new HashMap<Long,ManyibaoProxyBinding>();
        var mapper=store(db);
        var acquired=new AtomicInteger();
        HttpClient client=working(200,HttpClient.Version.HTTP_2);
        var pool=new ManyibaoProxyPool(mapper,()->acquired.getAndIncrement()==0?first:second,address->client,ManyibaoProxyProvider::isPublic,CIPHER,PROVIDER_KEY);
        pool.send(11,request,HttpResponse.BodyHandlers.ofByteArray());
        pool.send(11,request,HttpResponse.BodyHandlers.ofByteArray());
        pool.send(22,request,HttpResponse.BodyHandlers.ofByteArray());
        assertThat(acquired).hasValue(2);
        assertThat(db).containsEntry(11L,binding(first)).containsEntry(22L,binding(second));
        pool.shutdown();
        var restarted=new ManyibaoProxyPool(mapper,()->{throw new AssertionError("Existing IP must survive restart");},
                address->working(200,HttpClient.Version.HTTP_2),ManyibaoProxyProvider::isPublic,CIPHER,PROVIDER_KEY);
        restarted.send(11,request,HttpResponse.BodyHandlers.ofByteArray());
        restarted.send(22,request,HttpResponse.BodyHandlers.ofByteArray());
        assertThat(db).containsEntry(11L,binding(first)).containsEntry(22L,binding(second));
    }

    @Test void businessAndRateLimitErrorsDoNotDiscardWorkingProxies() throws Exception {
        var db=new HashMap<Long,ManyibaoProxyBinding>();
        db.put(11L,binding(first));
        for(int status:List.of(401,403,429,500)) {
            var mapper=store(db);
            var pool=new ManyibaoProxyPool(mapper,()->{throw new AssertionError("Business status must not rotate IP");},
                    address->working(status,HttpClient.Version.HTTP_2),ManyibaoProxyProvider::isPublic,CIPHER,PROVIDER_KEY);
            assertThat(pool.send(11,request,HttpResponse.BodyHandlers.ofByteArray()).statusCode()).isEqualTo(status);
            verify(mapper,never()).removeFailed(anyLong(),any());
            assertThat(db).containsEntry(11L,binding(first));
        }
    }

    @Test void networkAndTlsFailuresInvalidateOnlyTheAffectedAccount() throws Exception {
        for(IOException failure:List.of(new IOException("secret-query-token"),new SSLHandshakeException("forged certificate"))) {
            var db=new HashMap<Long,ManyibaoProxyBinding>();
            db.put(11L,binding(first));db.put(22L,binding(second));
            var mapper=store(db);
            HttpClient broken=mock(HttpClient.class);
            when(broken.sendAsync(any(),any())).thenReturn(CompletableFuture.failedFuture(failure));
            var pool=new ManyibaoProxyPool(mapper,()->second,address->address.equals(first)?broken:working(200,HttpClient.Version.HTTP_2),
                    ManyibaoProxyProvider::isPublic,CIPHER,PROVIDER_KEY);
            assertThatThrownBy(()->pool.send(11,request,HttpResponse.BodyHandlers.ofByteArray()))
                    .isInstanceOfSatisfying(ApiException.class,error->{
                        assertThat(error.code()).isEqualTo(ManyibaoProxyPool.FAILED);
                        assertThat(error.getCause()).isNull();
                        assertThat(error.getMessage()).doesNotContain("secret","token","forged");
                    });
            assertThat(db).containsOnlyKeys(22L);
            pool.send(11,request,HttpResponse.BodyHandlers.ofByteArray());
            assertThat(db).containsEntry(11L,binding(second)).containsEntry(22L,binding(second));
            verify(broken).shutdown();
        }
    }

    @Test void wrongProtocolIsUnusableAndCannotSilentlyDowngradeMobileRequests() throws Exception {
        var db=new HashMap<Long,ManyibaoProxyBinding>();db.put(11L,binding(first));
        var pool=new ManyibaoProxyPool(store(db),()->first,address->working(200,HttpClient.Version.HTTP_1_1),ManyibaoProxyProvider::isPublic,CIPHER,PROVIDER_KEY);
        assertThatThrownBy(()->pool.send(11,request,HttpResponse.BodyHandlers.ofByteArray()))
                .isInstanceOfSatisfying(ApiException.class,error->assertThat(error.code()).isEqualTo(ManyibaoProxyPool.FAILED));
        assertThat(db).isEmpty();
    }

    @Test void concurrentReplacementCannotBeDeletedByAFailureOnAnOlderBinding() throws Exception {
        var db=new HashMap<Long,ManyibaoProxyBinding>();db.put(11L,binding(first));
        HttpClient client=mock(HttpClient.class);
        when(client.sendAsync(any(),any())).thenAnswer(invocation->{db.put(11L,binding(second));return CompletableFuture.failedFuture(new IOException());});
        var pool=new ManyibaoProxyPool(store(db),()->first,address->client,ManyibaoProxyProvider::isPublic,CIPHER,PROVIDER_KEY);
        assertThatThrownBy(()->pool.send(11,request,HttpResponse.BodyHandlers.ofByteArray())).isInstanceOf(ApiException.class);
        assertThat(db).containsEntry(11L,binding(second));
    }

    @Test void responseSizeLimitsDoNotDiscardAWorkingProxy() throws Exception {
        var db=new HashMap<Long,ManyibaoProxyBinding>();db.put(11L,binding(first));
        HttpClient client=mock(HttpClient.class);
        when(client.sendAsync(any(),any())).thenReturn(CompletableFuture.failedFuture(new IOException(new LimitedHttpBody.LimitExceeded())));
        var mapper=store(db);
        var pool=new ManyibaoProxyPool(mapper,()->second,address->client,ManyibaoProxyProvider::isPublic,CIPHER,PROVIDER_KEY);
        assertThatThrownBy(()->pool.send(11,request,HttpResponse.BodyHandlers.ofByteArray()))
                .isInstanceOfSatisfying(ApiException.class,error->assertThat(error.code()).isEqualTo("MANYIBAO_RESPONSE_TOO_LARGE"));
        assertThat(db).containsEntry(11L,binding(first));
        verify(mapper,never()).removeFailed(anyLong(),any());
    }

    @Test void authenticationIsEncryptedAtRestAndRestoredAcrossRestartsButCannotMoveToAnotherAccount() throws Exception {
        var db=new HashMap<Long,ManyibaoProxyBinding>();
        var credentials=new ManyibaoProxyAddress("8.8.8.8",8080,"proxy-user","proxy-password");
        var restored=new java.util.ArrayList<ManyibaoProxyAddress>();
        var factory=(java.util.function.Function<ManyibaoProxyAddress,HttpClient>) address->{
            restored.add(address);return working(200,HttpClient.Version.HTTP_2);
        };
        var pool=new ManyibaoProxyPool(store(db),()->credentials,factory,ManyibaoProxyProvider::isPublic,CIPHER,PROVIDER_KEY);
        pool.send(11,request,HttpResponse.BodyHandlers.ofByteArray());
        assertThat(db.get(11L).authCiphertext()).startsWith("v1:").doesNotContain("proxy-user","proxy-password");
        assertThat(db.get(11L).toString()).doesNotContain("proxy-user","proxy-password");
        pool.shutdown();
        var restarted=new ManyibaoProxyPool(store(db),()->{throw new AssertionError("Bound proxy must be reused");},
                factory,ManyibaoProxyProvider::isPublic,CIPHER,PROVIDER_KEY);
        restarted.send(11,request,HttpResponse.BodyHandlers.ofByteArray());
        assertThat(restored).containsExactly(credentials,credentials);
        db.put(22L,db.get(11L));
        assertThatThrownBy(()->restarted.send(22,request,HttpResponse.BodyHandlers.ofByteArray())).isInstanceOf(ApiException.class);
        assertThat(restored).hasSize(2);
    }

    @Test void bindingsFromAnOlderProviderAreReplacedBeforeAnyConnectionIsMade() throws Exception {
        var db=new HashMap<Long,ManyibaoProxyBinding>();
        db.put(11L,new ManyibaoProxyBinding(first.host(),first.port(),"",""));
        var used=new java.util.ArrayList<ManyibaoProxyAddress>();
        var pool=new ManyibaoProxyPool(store(db),()->second,address->{used.add(address);return working(200,HttpClient.Version.HTTP_2);},
                ManyibaoProxyProvider::isPublic,CIPHER,PROVIDER_KEY);
        pool.send(11,request,HttpResponse.BodyHandlers.ofByteArray());
        assertThat(used).containsExactly(second);
        assertThat(db).containsEntry(11L,binding(second));
    }

    @Test void plaintextForeignHostsAndInvalidBindingsNeverReachAnyProxy() {
        var mapper=store(new HashMap<>());
        var pool=new ManyibaoProxyPool(mapper,()->{throw new AssertionError("No endpoint may be acquired");},
                address->{throw new AssertionError("No connection may be made");},ManyibaoProxyProvider::isPublic,CIPHER,PROVIDER_KEY);
        for(String url:List.of("http://mobile.whocool.cn/test","http://127.0.0.1:8080/test","https://evil.invalid/",
                "https://mobile.whocool.cn:8080/","https://username@mobile.whocool.cn/","https://mobile.whocool.cn/#fragment"))
            assertThatThrownBy(()->pool.send(11,HttpRequest.newBuilder(URI.create(url)).build(),HttpResponse.BodyHandlers.ofByteArray()))
                    .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->pool.send(11,HttpRequest.newBuilder(request.uri()).header("Proxy-Authorization","Basic private").build(),
                HttpResponse.BodyHandlers.ofByteArray())).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(mapper);
    }

    static ManyibaoProxyBinding binding(ManyibaoProxyAddress address) {
        return new ManyibaoProxyBinding(address.host(),address.port(),"",PROVIDER_KEY);
    }

    static ManyibaoProxyMapper store(Map<Long,ManyibaoProxyBinding> db) {
        var mapper=mock(ManyibaoProxyMapper.class);
        when(mapper.find(anyLong())).thenAnswer(invocation->db.get(invocation.<Long>getArgument(0)));
        when(mapper.bindIfAbsent(anyLong(),any())).thenAnswer(invocation->
                db.putIfAbsent(invocation.getArgument(0),invocation.getArgument(1))==null?1:0);
        when(mapper.removeFailed(anyLong(),any())).thenAnswer(invocation->
                db.remove(invocation.getArgument(0),invocation.getArgument(1))?1:0);
        return mapper;
    }

    @SuppressWarnings("unchecked")
    static HttpClient working(int status,HttpClient.Version version) {
        try {
            var client=mock(HttpClient.class);
            HttpResponse<Object> response=mock(HttpResponse.class);
            when(response.statusCode()).thenReturn(status);
            when(response.version()).thenReturn(version);
            when(client.sendAsync(any(),any())).thenReturn(CompletableFuture.completedFuture(response));
            return client;
        } catch(Exception error) {throw new AssertionError(error);}
    }
}
