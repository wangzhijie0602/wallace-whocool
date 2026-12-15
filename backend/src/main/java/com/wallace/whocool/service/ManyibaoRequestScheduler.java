package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;

/** 由客户端账号锁保证同账号串行。移动端与销售报表共享该账号的发送间隔和冷却期。 */
final class ManyibaoRequestScheduler {
    // 仅保留时间，不持有凭据。登录刷新、代理更换和会话缓存淘汰都不能重置未到期的限流。
    private record Deadline(long until, boolean cooldown) { }

    private final ConcurrentHashMap<Long, Deadline> deadlines = new ConcurrentHashMap<>();
    private final LongSupplier interval;
    private final LongSupplier nanoTime;
    private final Sleeper sleeper;
    private MeterRegistry registry;

    @FunctionalInterface
    interface Sleeper {
        void sleep(long nanos) throws InterruptedException;
    }

    ManyibaoRequestScheduler(LongSupplier interval) {
        this(interval, System::nanoTime, TimeUnit.NANOSECONDS::sleep);
    }

    ManyibaoRequestScheduler(LongSupplier interval, LongSupplier nanoTime, Sleeper sleeper) {
        this.interval = interval;
        this.nanoTime = nanoTime;
        this.sleeper = sleeper;
    }

    void removeExpired() {
        long now = nanoTime.getAsLong();
        deadlines.entrySet().removeIf(entry -> entry.getValue().until() - now <= 0);
    }

    void bind(MeterRegistry registry) {
        this.registry = registry;
    }

    void record(String phase, long elapsedNanos) {
        if (registry != null) {
            registry.timer("manyibao.request.duration", "phase", phase)
                    .record(elapsedNanos, TimeUnit.NANOSECONDS);
        }
    }

    @FunctionalInterface
    interface Transport<T> {
        HttpResponse<T> send(HttpRequest request) throws IOException, InterruptedException;
    }

    /** 调用方须持有该账号的会话锁，直到响应读完或请求取消。等待结束后才生成签名。 */
    <T> HttpResponse<T> send(long accountId, String service, Supplier<HttpRequest> request, Transport<T> transport)
            throws IOException, InterruptedException {
        rejectDuringCooldown(accountId, service);
        Deadline deadline = deadlines.get(accountId);
        long start = nanoTime.getAsLong();
        try {
            long remaining;
            while (deadline != null && (remaining = deadline.until() - nanoTime.getAsLong()) > 0) {
                sleeper.sleep(remaining);
            }
        } finally {
            record("quiet", nanoTime.getAsLong() - start);
        }
        if (Thread.interrupted()) throw new InterruptedException("满意堡发送已取消");
        HttpRequest outgoing = request.get();
        if (Thread.interrupted()) throw new InterruptedException("满意堡发送已取消");
        long gap = TimeUnit.MILLISECONDS.toNanos(interval.getAsLong());
        long sent = nanoTime.getAsLong();
        // 从发送开始计时，网络耗时抵扣间隔。即使连接失败，下一次尝试也要遵守此期限。
        deadlines.put(accountId, new Deadline(sent + gap, false));
        try {
            HttpResponse<T> response = transport.send(outgoing);
            if (response.statusCode() == 429) throw startCooldown(accountId, service, response);
            return response;
        } finally {
            record("network", nanoTime.getAsLong() - sent);
        }
    }

    private ApiException startCooldown(long accountId, String service, HttpResponse<?> response) {
        String retryAfter = response.headers().firstValue("Retry-After").orElse("");
        int seconds = 60;
        if (retryAfter.matches("[0-9]+")) {
            seconds = retryAfter.length() > 8 ? 300 : Math.clamp(Integer.parseInt(retryAfter), 60, 300);
        }
        deadlines.put(accountId, new Deadline(nanoTime.getAsLong() + TimeUnit.SECONDS.toNanos(seconds), true));
        return rateLimitError(service, seconds);
    }

    void rejectDuringCooldown(long accountId, String service) {
        Deadline deadline = deadlines.get(accountId);
        if (deadline == null || !deadline.cooldown()) return;
        // 429 从收到响应时起算，冷却期内直接拒绝，不占用工作线程睡眠。
        long remaining = deadline.until() - nanoTime.getAsLong();
        if (remaining > 0) {
            long seconds = TimeUnit.NANOSECONDS.toSeconds(remaining - 1) + 1;
            throw rateLimitError(service, seconds);
        }
    }

    private ApiException rateLimitError(String service, long seconds) {
        return new ApiException(HttpStatus.TOO_MANY_REQUESTS, "MANYIBAO_RATE_LIMITED",
                service + "要求暂停请求，请至少" + seconds + "秒后重试");
    }

}
