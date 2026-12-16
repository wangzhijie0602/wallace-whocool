package com.wallace.whocool.service;

import com.wallace.whocool.mapper.AiConversationMapper.Scope;
import com.wallace.whocool.service.AiConversationService.Pending;
import com.wallace.whocool.vo.AnalysisReport;
import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;
import reactor.core.scheduler.Schedulers;

/** 每次生成分配独立请求标识，避免上一轮的迟到取消误停同一会话的下一轮。 */
@Service
public class AiStreamService {
    private static final Logger LOG = LoggerFactory.getLogger(AiStreamService.class);
    private final Map<UUID, Stream> active = new ConcurrentHashMap<>();
    private final AnalysisService analysis;
    private final AiConversationService conversations;

    public AiStreamService(AnalysisService analysis, AiConversationService conversations) {
        this.analysis = analysis;
        this.conversations = conversations;
    }

    /** 仅在记录校验及登记成功后建立连接。工作线程独立于 Servlet 和数据库事务。 */
    public SseEmitter open(Pending pending) {
        var stream = new Stream(pending);
        active.put(stream.id, stream);
        stream.emitter.onTimeout(stream::stop);
        stream.emitter.onError(error -> stream.stop());
        stream.emitter.onCompletion(stream::stop);
        Thread.startVirtualThread(() -> run(stream));
        return stream.emitter;
    }

    /** 归属或本轮请求不匹配时不操作，也不透露其他用户的连接状态。 */
    public void cancel(Scope scope, UUID conversationId, UUID requestId) {
        var stream = active.get(requestId);
        if (stream != null && scope.equals(stream.pending.scope()) && conversationId.equals(stream.pending.id())) {
            stream.stop();
        }
    }

    private void run(Stream stream) {
        var pending = stream.pending;
        // 供应商没有返回首字时也要探测断连，阻塞式 Servlet 写入不占用 Reactor 计时线程。
        var heartbeat = Flux.interval(Duration.ofSeconds(2), Schedulers.boundedElastic())
                .subscribe(tick -> stream.send(SseEmitter.event().comment("ping")));
        try {
            stream.send(SseEmitter.event().name("start").data(Map.of("conversationId", pending.id(),
                    "requestId", stream.id, "facts", pending.facts())));
            if (stream.ended.get()) {
                conversations.cancel(pending);
                return;
            }
            var result = analysis.stream(pending, text ->
                    stream.send(SseEmitter.event().name("delta").data(Map.of("text", text))), stream.stopped.asMono());
            // 取消与正常结束只允许一方提交状态。部分内容从不参与后续追问。
            if (!stream.ended.compareAndSet(false, true)) {
                conversations.cancel(pending);
                return;
            }
            AnalysisReport report = conversations.finish(pending, result);
            stream.send(SseEmitter.event().name(report.retryable() ? "error" : "done").data(report));
        } catch (RuntimeException ex) {
            LOG.warn("分析流结束异常，类型 {}", ex.getClass().getSimpleName());
            stream.send(SseEmitter.event().name("error").data(AnalysisService.failed(pending.facts())));
        } finally {
            heartbeat.dispose();
            active.remove(stream.id);
            stream.emitter.complete();
        }
    }

    private static final class Stream {
        private final UUID id = UUID.randomUUID();
        private final Pending pending;
        private final SseEmitter emitter = new SseEmitter(50000L);
        private final AtomicBoolean ended = new AtomicBoolean();
        private final Sinks.Empty<Void> stopped = Sinks.empty();

        private Stream(Pending pending) {
            this.pending = pending;
        }

        private void stop() {
            if (ended.compareAndSet(false, true)) stopped.tryEmitEmpty();
        }

        private void send(SseEmitter.SseEventBuilder event) {
            try {
                emitter.send(event);
            } catch (IOException | IllegalStateException disconnected) {
                stop();
            }
        }
    }
}
