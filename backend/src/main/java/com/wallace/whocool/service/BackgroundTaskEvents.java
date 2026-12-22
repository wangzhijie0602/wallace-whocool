package com.wallace.whocool.service;

import java.io.IOException;
import java.util.HashMap;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Service
public class BackgroundTaskEvents {
    private static final int MAX_SUBSCRIBERS = 500;
    private static final int MAX_SUBSCRIBERS_PER_OWNER = 8;
    private static final long SUBSCRIPTION_TIMEOUT_MILLIS = 55_000;
    private static final long RECONNECT_DELAY_MILLIS = 3_000;

    private record Subscription(long owner, SseEmitter emitter) { }
    private final ConcurrentHashMap<UUID, Subscription> subscribers = new ConcurrentHashMap<>();

    /** 原子检查连接数并登记订阅。达到上限时返回空值，由控制器响应 429。 */
    public synchronized Optional<SseEmitter> subscribe(long owner) {
        long ownerCount = subscribers.values().stream().filter(item -> item.owner() == owner).count();
        if (subscribers.size() >= MAX_SUBSCRIBERS || ownerCount >= MAX_SUBSCRIBERS_PER_OWNER) {
            return Optional.empty();
        }
        UUID id = UUID.randomUUID();
        var subscriber = new Subscription(owner, new SseEmitter(SUBSCRIPTION_TIMEOUT_MILLIS));
        var emitter = subscriber.emitter();
        subscribers.put(id, subscriber);
        emitter.onCompletion(() -> subscribers.remove(id));
        // 正常到期后让 EventSource 重连，避免已提交的流进入 JSON 超时异常处理。
        emitter.onTimeout(emitter::complete);
        emitter.onError(error -> subscribers.remove(id));
        send(id, emitter);
        return Optional.of(emitter);
    }

    void changed(long owner) {
        subscribers.forEach((id, subscriber) -> {
            if (subscriber.owner() == owner) send(id, subscriber.emitter());
        });
    }

    // 空闲时容器直到下次写入才发现浏览器已断开。注释帧释放旧连接，不触发客户端刷新。
    @Scheduled(fixedDelay = 1000)
    void heartbeat() {
        // 达到一半配额再探测，为连续刷新和 TCP 断开检测预留时间，单页面无需每秒发包。
        if (subscribers.size() < MAX_SUBSCRIBERS_PER_OWNER / 2) {
            return;
        }
        boolean busy = subscribers.size() >= MAX_SUBSCRIBERS / 2;
        var counts = new HashMap<Long, Integer>();
        subscribers.values().forEach(item -> counts.merge(item.owner(), 1, Integer::sum));
        subscribers.forEach((id, item) -> {
            if (busy || counts.getOrDefault(item.owner(), 0) >= MAX_SUBSCRIBERS_PER_OWNER / 2) {
                send(id, item.emitter(), SseEmitter.event().comment("ping"));
            }
        });
    }

    private void send(UUID id, SseEmitter emitter) {
        send(id, emitter, SseEmitter.event().name("changed").data("1").reconnectTime(RECONNECT_DELAY_MILLIS));
    }

    private void send(UUID id, SseEmitter emitter, SseEmitter.SseEventBuilder event) {
        try {
            // 只发送刷新信号，任务内容始终通过重新鉴权的接口读取。
            emitter.send(event);
        } catch (IOException | IllegalStateException disconnected) {
            subscribers.remove(id);
            emitter.complete();
        }
    }
}
