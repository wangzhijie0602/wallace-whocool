package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.entity.ManyibaoProxyAddress;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ManyibaoRequestSchedulerTests {
    private final HttpRequest request = HttpRequest.newBuilder(URI.create("https://mobile.whocool.cn/test"))
            .timeout(Duration.ofMillis(30)).build();

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void otherAccountsCanSendWhileOneIsPreparingProxyOrAwaitingResponse(boolean blockProxy) throws Exception {
        var waiting = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var logins = new AtomicInteger();
        var first = new ManyibaoProxyAddress("8.8.8.8", 8080);
        var second = new ManyibaoProxyAddress("1.1.1.1", 3128);
        var pool = new ManyibaoProxyPool(ManyibaoProxyPoolTests.store(new ConcurrentHashMap<>()), area -> {
            if (blockProxy && area.equals("11")) {
                waiting.countDown();
                await(resume);
            }
            return area.equals("11") ? first : second;
        }, address -> upstream(address.equals(first) ? 11 : 22, logins, () -> {
            if (!blockProxy && address.equals(first)) {
                waiting.countDown();
                await(resume);
            }
        }), address -> true,
                ManyibaoProxyPoolTests.CIPHER, ManyibaoProxyPoolTests.PROVIDER_KEY, Object::toString);
        var client = new ManyibaoClient(JsonMapper.builder().build(), "https://mobile.whocool.cn", "fixture", 0, pool);
        var metrics = new SimpleMeterRegistry();
        try (var workers = Executors.newFixedThreadPool(3)) {
            pool.bindMetrics(metrics);
            client.bindMetrics(metrics);
            var slow = workers.submit(() -> identity(client, 11));
            try {
                assertThat(waiting.await(5, TimeUnit.SECONDS)).isTrue();
                var duplicate = workers.submit(() -> identity(client, 11));
                var fast = workers.submit(() -> identity(client, 22));
                assertThat(fast.get(5, TimeUnit.SECONDS).userId()).isEqualTo("22");
                assertThat(slow.isDone()).isFalse();
                resume.countDown();
                var result = slow.get(5, TimeUnit.SECONDS);
                assertThat(result.userId()).isEqualTo("11");
                assertThat(duplicate.get(5, TimeUnit.SECONDS)).isEqualTo(result);
                assertThat(logins).hasValue(2);
                for (String phase : List.of("proxy", "quiet", "network")) {
                    assertThat(metrics.get("manyibao.request.duration").tag("phase", phase).timer().count())
                            .as(phase).isEqualTo(4);
                }
                assertThat(metrics.get("manyibao.request.duration").tag("phase", "local").timer().count()).isEqualTo(3);
                assertThat(metrics.get("manyibao.request.duration").tag("phase", "account_wait").timer().count())
                        .isEqualTo(3);
            } finally {
                resume.countDown();
            }
        } finally {
            pool.shutdown();
            metrics.close();
        }
    }

    private ManyibaoClient.CacheIdentity identity(ManyibaoClient client, long id) {
        var now = OffsetDateTime.now();
        var account = new ManyibaoAccount(id, 1, "user" + id, "encrypted" + id, "", now, now);
        return client.cacheIdentity(account, "fixture" + id, Long.toString(id));
    }

    private HttpClient upstream(long id, AtomicInteger logins, Runnable onLogin) {
        var http = mock(HttpClient.class);
        when(http.sendAsync(any(), any())).thenAnswer(call -> {
            HttpRequest outgoing = call.getArgument(0);
            Object data;
            if (ManyibaoClient.LOGIN.equals(outgoing.uri().getPath())) {
                onLogin.run();
                logins.incrementAndGet();
                data = Map.of("token", "token" + id);
            } else {
                assertThat(outgoing.headers().firstValue("x-token")).contains("token" + id);
                data = Map.of("loginUser", Map.of("sysUser", Map.of("id", id, "storeId", "" + id, "username", "user" + id)));
            }
            var response = response(200);
            when(response.body()).thenReturn(JsonMapper.builder().build().writeValueAsBytes(Map.of("code", 200, "data", data)));
            return CompletableFuture.completedFuture(response);
        });
        return http;
    }

    @Test
    void onlyRemainingGapIsWaitedBeforeSigningAndSlowResponsesNeedNoExtraDelay() throws Exception {
        var time = new AtomicLong();
        var scheduler = new ManyibaoRequestScheduler(() -> 900, time::get, time::addAndGet);
        var ok = response(200);
        scheduler.send(11, "满意堡", () -> request, outgoing -> {
            time.addAndGet(TimeUnit.MILLISECONDS.toNanos(650));
            return ok;
        });
        scheduler.send(22, "满意堡", () -> request, outgoing -> ok);
        assertThat(time.get()).isEqualTo(TimeUnit.MILLISECONDS.toNanos(650));
        scheduler.send(11, "销售报表", () -> {
            assertThat(time.get()).isEqualTo(TimeUnit.MILLISECONDS.toNanos(900));
            return request;
        }, outgoing -> {
            time.addAndGet(TimeUnit.MILLISECONDS.toNanos(1300));
            return ok;
        });
        scheduler.send(11, "满意堡", () -> request, outgoing -> ok);
        assertThat(time.get()).isEqualTo(TimeUnit.MILLISECONDS.toNanos(2200));
    }

    @Test
    void cooldownStartsAtResponseAndOnlyBlocksTheSameAccountAcrossServices() throws Exception {
        var time = new AtomicLong();
        var scheduler = new ManyibaoRequestScheduler(() -> 600, time::get, time::addAndGet);
        var limited = response(429);
        var ok = response(200);
        assertThatThrownBy(() -> scheduler.send(11, "满意堡", () -> request, outgoing -> {
            time.addAndGet(TimeUnit.SECONDS.toNanos(3));
            return limited;
        })).isInstanceOf(ApiException.class);
        time.set(TimeUnit.SECONDS.toNanos(61));
        scheduler.removeExpired();
        assertThatThrownBy(() -> scheduler.send(11, "销售报表", () -> fail("冷却期不应生成请求"), outgoing -> limited))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo("MANYIBAO_RATE_LIMITED"));
        assertThat(scheduler.send(22, "销售报表", () -> request, outgoing -> ok)).isSameAs(ok);
        time.set(TimeUnit.SECONDS.toNanos(63));
        scheduler.removeExpired();
        assertThat(scheduler.send(11, "销售报表", () -> request, outgoing -> ok)).isSameAs(ok);
    }

    @Test
    void timeoutCancelsPendingBodyAndReleasesSendPermit() throws Exception {
        var http = mock(HttpClient.class);
        var pending = new CompletableFuture<HttpResponse<Object>>();
        when(http.sendAsync(any(), any())).thenReturn(pending);
        var scheduler = new ManyibaoRequestScheduler(() -> 0);
        assertThatThrownBy(() -> scheduler.send(11, "满意堡", () -> request,
                outgoing -> ManyibaoHttpExchange.send(http, outgoing, HttpResponse.BodyHandlers.ofByteArray())))
                .isInstanceOf(HttpTimeoutException.class);
        assertThat(pending.isCancelled()).isTrue();
        var ok = response(200);
        try (var worker = Executors.newVirtualThreadPerTaskExecutor()) {
            var next = worker.submit(() -> scheduler.send(11, "销售报表", () -> request, outgoing -> ok));
            assertThat(next.get(5, TimeUnit.SECONDS)).isSameAs(ok);
        }
    }

    @Test
    void interruptedWaitDoesNotSignOrResetThePreviousDeadline() throws Exception {
        var time = new AtomicLong();
        var scheduler = new ManyibaoRequestScheduler(() -> 600, time::get, nanos -> {
            assertThat(nanos).isEqualTo(TimeUnit.MILLISECONDS.toNanos(600));
            throw new InterruptedException();
        });
        var ok = response(200);
        assertThatThrownBy(() -> scheduler.send(11, "满意堡", () -> request, outgoing -> {
            throw new java.io.IOException("模拟代理断开");
        })).isInstanceOf(java.io.IOException.class);
        assertThatThrownBy(() -> scheduler.send(11, "满意堡", () -> fail("等待取消后不应签名"), outgoing -> ok))
                .isInstanceOf(InterruptedException.class);
        time.set(TimeUnit.MILLISECONDS.toNanos(600));
        assertThat(scheduler.send(11, "满意堡", () -> request, outgoing -> ok)).isSameAs(ok);
    }

    @Test
    void cancellingAQueuedCallDoesNotReleaseTheActiveAccountLock() throws Exception {
        var cache = new ManyibaoAccountCache<>(1, Object::new, ignored -> { });
        var queued = new CountDownLatch(1);
        var interrupted = new CountDownLatch(1);
        try (var worker = Executors.newVirtualThreadPerTaskExecutor(); var active = cache.acquire(11)) {
            var state = cache.current(11);
            var waiting = worker.submit(() -> {
                queued.countDown();
                try (var unexpected = cache.acquire(11)) {
                    fail("同一账号已有正在执行的请求");
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    interrupted.countDown();
                }
            });
            assertThat(queued.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(waiting.cancel(true)).isTrue();
            assertThat(interrupted.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(cache.current(11)).isSameAs(state);
        }
    }

    @Test
    void evictionAndShutdownDoNotDisposeActiveConnections() throws Exception {
        var disposed = new java.util.ArrayList<Object>();
        var cache = new ManyibaoAccountCache<>(1, Object::new, disposed::add);
        Object first;
        try (var active = cache.acquire(11)) {
            first = cache.current(11);
            Object second;
            try (var other = cache.acquire(22)) {
                second = cache.current(22);
                assertThat(disposed).isEmpty();
            }
            assertThat(disposed).containsExactly(second);
            cache.shutdown();
            assertThat(cache.current(11)).isSameAs(first);
            assertThat(disposed).doesNotContain(first);
        }
        assertThat(disposed).endsWith(first);
        assertThatThrownBy(() -> cache.acquire(11)).isInstanceOf(IllegalStateException.class);
    }

    private void await(CountDownLatch signal) {
        try {
            assertThat(signal.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new AssertionError(error);
        }
    }

    @SuppressWarnings("unchecked")
    private HttpResponse<byte[]> response(int status) {
        HttpResponse<byte[]> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(response.version()).thenReturn(HttpClient.Version.HTTP_2);
        when(response.headers()).thenReturn(HttpHeaders.of(Map.of(), (key, value) -> true));
        return response;
    }
}
