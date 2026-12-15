package com.wallace.whocool.controller;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.security.SessionPrincipal;
import com.wallace.whocool.service.AiConversationService;
import com.wallace.whocool.service.InventoryService;
import com.wallace.whocool.service.MarinadeService;
import com.wallace.whocool.vo.AnalysisReport;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

/** 路径规则校验业务权限，方法安全再校验 AI 权限。本地降级也需授权，避免按配置绕过检查。 */
@RestController
@PreAuthorize("hasAuthority('ai:use')")
@RequestMapping("/manyibao-accounts/{accountId}")
public class AnalysisController {
    private final InventoryService inventory;
    private final MarinadeService marinade;
    private final AiConversationService analysis;

    public AnalysisController(InventoryService inventory, MarinadeService marinade, AiConversationService analysis) {
        this.inventory = inventory;
        this.marinade = marinade;
        this.analysis = analysis;
    }

    /** 仅分析当前用户在该门店已保存的台账，传入会话标识时续问，过期版本返回 409。 */
    @PostMapping("/inventory/ledgers/{id}/analysis")
    public ResponseEntity<AnalysisReport> inventory(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @PathVariable @Pattern(regexp = "[a-f0-9-]{36}") String id,
            @RequestParam @PositiveOrZero long version,
            @RequestParam(required = false) UUID conversationId) {
        var ledger = inventory.analysisSnapshot(user.id(), accountId, id);
        checkVersion(ledger.version(), version);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(analysis.inventory(user.id(), ledger, conversationId));
    }

    /** 仅读取已保存的逐日销售并按当前配方重算，传入会话标识时续问，不拉取上游数据。 */
    @PostMapping("/sales/marinade/{id}/analysis")
    public ResponseEntity<AnalysisReport> marinade(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @PathVariable UUID id, @RequestParam @PositiveOrZero long version,
            @RequestParam(required = false) UUID conversationId) {
        var saved = marinade.get(user.id(), accountId, id);
        checkVersion(saved.record().version(), version);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(analysis.marinade(user.id(), accountId, saved, conversationId));
    }

    private void checkVersion(long actual, long requested) {
        if (actual != requested) {
            throw new ApiException(HttpStatus.CONFLICT, "ANALYSIS_STALE", "记录已更新，请重新打开后分析。");
        }
    }
}
