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
    private record Subscription(long owner, SseEmitter emitter) { }
    private final ConcurrentHashMap<UUID, Subscription> subscribers = new ConcurrentHashMap<>();

    public synchronized SseEmitter subscribe(long owner) {
        if (subscribers.size() >= 500 || subscribers.values().stream().filter(item -> item.owner() == owner).count() >= 8)
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "BACKGROUND_EVENTS_LIMIT", "消息连接数已达上限");
        UUID id = UUID.randomUUID();
        var subscriber = new Subscription(owner, new SseEmitter(55_000L));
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
            emitter.send(SseEmitter.event().name("changed").data("1").reconnectTime(3000));
        } catch (IOException | IllegalStateException disconnected) {
            subscribers.remove(id);
            emitter.complete();
        }
    }
}
