package com.wallace.whocool.controller;

import com.wallace.whocool.mapper.BusinessActionMapper.Action;
import com.wallace.whocool.security.SessionPrincipal;
import com.wallace.whocool.service.BusinessActionService;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/manyibao-accounts/{accountId}/ai/actions")
@PreAuthorize("hasAuthority('ai:use')")
public class BusinessActionController {
    private final BusinessActionService actions;

    public BusinessActionController(BusinessActionService actions) {
        this.actions = actions;
    }

    /** 仅显式开启时允许模型辅助识别受限句式。 */
    public record Preview(String command, Boolean useAi) { }

    /** 创建待确认的单条业务预览，不修改业务数据。 */
    @PostMapping("/preview")
    public ResponseEntity<Action> preview(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable long accountId, @RequestBody Preview request) {
        return response(actions.preview(user.id(), accountId, request.command(), Boolean.TRUE.equals(request.useAi())));
    }

    /** 只确认服务端保存的参数，重复确认返回已有结果。 */
    @PostMapping("/{id}/confirm")
    public ResponseEntity<Action> confirm(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable long accountId, @PathVariable UUID id) {
        return response(actions.decide(user.id(), accountId, id, true));
    }

    /** 取消待确认操作，已执行的操作不会回滚。 */
    @PostMapping("/{id}/cancel")
    public ResponseEntity<Action> cancel(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable long accountId, @PathVariable UUID id) {
        return response(actions.decide(user.id(), accountId, id, false));
    }

    /** 查询当前门店可见的操作历史。 */
    @GetMapping
    public ResponseEntity<List<Action>> history(@AuthenticationPrincipal SessionPrincipal user, @PathVariable long accountId) {
        return response(actions.history(user.id(), accountId));
    }

    private static <T> ResponseEntity<T> response(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
