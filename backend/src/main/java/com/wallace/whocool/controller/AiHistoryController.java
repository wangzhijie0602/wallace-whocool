package com.wallace.whocool.controller;

import com.wallace.whocool.mapper.AiConversationMapper.Scope;
import com.wallace.whocool.security.SessionPrincipal;
import com.wallace.whocool.service.AiConversationService;
import com.wallace.whocool.service.AiStreamService;
import com.wallace.whocool.vo.AiHistory.Detail;
import com.wallace.whocool.vo.AiHistory.Summary;
import com.wallace.whocool.vo.PageView;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Positive;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

/** 读取、取消和删除历史均复核权限，关联会话必须同时具有盘点和销售权限。 */
@RestController
@RequestMapping("/manyibao-accounts/{accountId}/ai/{module:inventory|marinade|sales|scrap|demand|correlation}/conversations")
@PreAuthorize("hasAuthority('ai:use') and (#module == 'correlation' ? "
        + "(hasAuthority('inventory:access') and hasAuthority('sales:access')) : hasAuthority(#module + ':access'))")
public class AiHistoryController {
    private final AiConversationService conversations;
    private final AiStreamService streams;

    public AiHistoryController(AiConversationService conversations, AiStreamService streams) {
        this.streams = streams;
        this.conversations = conversations;
    }

    /** 当前账号与模块的会话列表，从第一页开始。 */
    @GetMapping
    public ResponseEntity<PageView<Summary>> list(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @PathVariable String module,
            @RequestParam(defaultValue = "1") @Positive int page,
            @RequestParam(defaultValue = "20") @Positive @Max(100) int size) {
        var result = conversations.list(new Scope(user.id(), accountId, module), page, size);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }

    /** 读取统计摘要和消息页，不重新访问模型。 */
    @GetMapping("/{id}")
    public ResponseEntity<Detail> detail(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @PathVariable String module, @PathVariable UUID id,
            @RequestParam(defaultValue = "1") @Positive int page,
            @RequestParam(defaultValue = "20") @Positive @Max(100) int size) {
        var result = conversations.detail(new Scope(user.id(), accountId, module), id, page, size);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }

    /** 只停止当前用户指定会话的本轮请求。无匹配、重复取消或已结束均返回 204。 */
    @PostMapping("/{id}/streams/{requestId}/cancel")
    public ResponseEntity<Void> cancel(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @PathVariable String module,
            @PathVariable UUID id, @PathVariable UUID requestId) {
        streams.cancel(new Scope(user.id(), accountId, module), id, requestId);
        return ResponseEntity.noContent().build();
    }

    /** 删除指定会话；无权访问的账号或会话返回 404。 */
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @PathVariable String module, @PathVariable UUID id) {
        conversations.delete(new Scope(user.id(), accountId, module), id);
        return ResponseEntity.noContent().build();
    }
}
