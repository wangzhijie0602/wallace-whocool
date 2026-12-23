package com.wallace.whocool.controller;

import com.wallace.whocool.common.ApiError;
import com.wallace.whocool.security.SessionPrincipal;
import com.wallace.whocool.service.BackgroundTaskEvents;
import com.wallace.whocool.service.BackgroundTaskService;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/background-tasks")
public class BackgroundTaskController {
    private final BackgroundTaskService tasks;
    private final BackgroundTaskEvents events;

    public BackgroundTaskController(BackgroundTaskService tasks, BackgroundTaskEvents events) {
        this.tasks = tasks;
        this.events = events;
    }

    @GetMapping
    public ResponseEntity<List<BackgroundTaskService.Notice>> list(@AuthenticationPrincipal SessionPrincipal user) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(tasks.notices(user.id()));
    }

    /** EventSource 只接受事件流，超限时返回无响应体的 429，避免协商 JSON 失败。 */
    @GetMapping(value = "/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> events(@AuthenticationPrincipal SessionPrincipal user) {
        var subscription = events.subscribe(user.id());
        if (subscription.isEmpty()) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).cacheControl(CacheControl.noStore()).build();
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Accel-Buffering", "no")
                .body(subscription.get());
    }

    /** 未完成任务返回 202，失败任务携带回执，便于客户端关联已展示的错误。 */
    @GetMapping("/{id}/result")
    public ResponseEntity<?> result(@AuthenticationPrincipal SessionPrincipal user, @PathVariable UUID id) {
        var result = tasks.result(user.id(), id);
        var failure = result.failure();
        if (failure != null) {
            return ResponseEntity.status(failure.status()).cacheControl(CacheControl.noStore())
                .header(BackgroundTaskService.RECEIPT_HEADER, id.toString()).body(new ApiError(failure.code(), failure.getMessage()));
        }
        if (result.value() == null) return ResponseEntity.accepted().cacheControl(CacheControl.noStore()).build();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result.value());
    }

    @PostMapping("/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void read(@AuthenticationPrincipal SessionPrincipal user, @PathVariable UUID id) {
        tasks.markRead(user.id(), id);
    }
}
