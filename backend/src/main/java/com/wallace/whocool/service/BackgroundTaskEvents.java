package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.HttpStatus;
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

    /** 原子检查连接数并登记订阅。浏览器重连时收到初始刷新信号，补读断线期间的任务变化。 */
    public synchronized SseEmitter subscribe(long owner) {
        long ownerCount = subscribers.values().stream().filter(item -> item.owner() == owner).count();
        if (subscribers.size() >= MAX_SUBSCRIBERS || ownerCount >= MAX_SUBSCRIBERS_PER_OWNER) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "BACKGROUND_EVENTS_LIMIT", "消息连接数已达上限");
        }
        UUID id = UUID.randomUUID();
        var subscriber = new Subscription(owner, new SseEmitter(SUBSCRIPTION_TIMEOUT_MILLIS));
        var emitter = subscriber.emitter();
        subscribers.put(id, subscriber);
        emitter.onCompletion(() -> subscribers.remove(id));
        emitter.onTimeout(() -> subscribers.remove(id));
        emitter.onError(error -> subscribers.remove(id));
        send(id, emitter);
        return emitter;
    }

    void changed(long owner) {
        subscribers.forEach((id, subscriber) -> {
            if (subscriber.owner() == owner) send(id, subscriber.emitter());
        });
    }

    private void send(UUID id, SseEmitter emitter) {
        try {
            // 只发送刷新信号，任务内容始终通过重新鉴权的接口读取。
            emitter.send(SseEmitter.event().name("changed").data("1").reconnectTime(RECONNECT_DELAY_MILLIS));
        } catch (IOException | IllegalStateException disconnected) {
            subscribers.remove(id);
            emitter.complete();
        }
    }
}
