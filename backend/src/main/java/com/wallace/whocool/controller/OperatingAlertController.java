package com.wallace.whocool.controller;

import com.wallace.whocool.mapper.AiConversationMapper.Scope;
import com.wallace.whocool.security.SessionPrincipal;
import com.wallace.whocool.service.AnalysisService;
import com.wallace.whocool.service.OperatingAlertService;
import com.wallace.whocool.vo.AnalysisReport;
import com.wallace.whocool.vo.OperatingAlerts.Section;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@PreAuthorize("hasAuthority('ai:use')")
@RequestMapping("/manyibao-accounts/{accountId}/ai/alerts")
public class OperatingAlertController {
    private final OperatingAlertService alerts;
    private final AnalysisService analysis;

    public OperatingAlertController(OperatingAlertService alerts, AnalysisService analysis) {
        this.alerts = alerts;
        this.analysis = analysis;
    }

    /** 本地扫描并合并有权查看的预警，不消耗模型额度。 */
    @PostMapping("/scan")
    public ResponseEntity<List<Section>> scan(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(alerts.scan(user.id(), accountId));
    }

    /** 标记或撤销误报，版本冲突时客户端需重新扫描。 */
    @PostMapping("/{id}/feedback")
    public ResponseEntity<Void> feedback(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @PathVariable UUID id,
            @RequestParam @PositiveOrZero long version, @RequestParam boolean dismiss) {
        alerts.feedback(user.id(), accountId, id, version, dismiss);
        return ResponseEntity.noContent().build();
    }

    /** 仅在用户主动请求时调用模型。返回前复核权限和预警版本。 */
    @PostMapping("/{id}/explain")
    public ResponseEntity<AnalysisReport> explain(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @PathVariable UUID id, @RequestParam @PositiveOrZero long version) {
        var facts = alerts.facts(user.id(), accountId, id, version);
        var report = analysis.generate(new Scope(user.id(), accountId, "alert"), facts,
                "依据本次预警的日期、方向和触发规则，按顺序列出简短的核查步骤。", List.of());
        alerts.facts(user.id(), accountId, id, version);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(report);
    }
}
