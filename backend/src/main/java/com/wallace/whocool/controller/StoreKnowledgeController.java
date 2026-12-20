package com.wallace.whocool.controller;

import com.wallace.whocool.security.SessionPrincipal;
import com.wallace.whocool.service.StoreKnowledgeService;
import com.wallace.whocool.vo.StoreKnowledge.*;
import jakarta.validation.constraints.Positive;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/manyibao-accounts/{accountId}/ai/knowledge")
@PreAuthorize("hasAuthority('ai:use')")
public class StoreKnowledgeController {
    private final StoreKnowledgeService knowledge;

    public StoreKnowledgeController(StoreKnowledgeService knowledge) {
        this.knowledge = knowledge;
    }

    /** 获取当前门店的文档管理列表。 */
    @GetMapping
    public ResponseEntity<List<Document>> list(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(knowledge.list(user.id(), accountId));
    }

    /** 以版本 1 建立文档。 */
    @PostMapping
    public ResponseEntity<Void> create(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @RequestBody Edit edit) {
        knowledge.create(user.id(), accountId, edit);
        return ResponseEntity.status(201).build();
    }

    /** 替换指定版本并递增版本号。 */
    @PutMapping("/{id}")
    public ResponseEntity<Void> update(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @PathVariable UUID id, @RequestBody Edit edit) {
        knowledge.update(user.id(), accountId, id, edit);
        return ResponseEntity.noContent().build();
    }

    /** 删除本店指定版本的文档。 */
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal SessionPrincipal user, @PathVariable @Positive long accountId,
            @PathVariable UUID id, @RequestParam @Positive long version) {
        knowledge.delete(user.id(), accountId, id, version);
        return ResponseEntity.noContent().build();
    }

    /** 先检索，再由用户确认候选片段后请求 AI 选择原文。 */
    @PostMapping("/query")
    public ResponseEntity<Result> query(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @RequestBody Query query) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(knowledge.query(user.id(), accountId, query));
    }
}
