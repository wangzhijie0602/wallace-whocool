package com.wallace.whocool.controller;

import com.wallace.whocool.mapper.AiConversationMapper.Scope;
import com.wallace.whocool.security.SessionPrincipal;
import com.wallace.whocool.service.AnalysisService;
import com.wallace.whocool.service.WorkEfficiencyService;
import com.wallace.whocool.vo.AnalysisReport.Facts;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
public class WorkEfficiencyController {
    private final WorkEfficiencyService service;
    private final AnalysisService analysis;

    public WorkEfficiencyController(WorkEfficiencyService service, AnalysisService analysis) {
        this.service = service;
        this.analysis = analysis;
    }

    /** 未请求模型时仅返回可复核的本地统计。 */
    public record Report(Facts facts, String salesId, String analysis, String notice) { }

    /** 不写会话，生成后再校验资料和权限，避免撤权或销售来源变化后返回旧数据。 */
    @PostMapping("/work-hours/{id}/ai/efficiency")
    @PreAuthorize("hasAuthority('ai:use') and hasAuthority('work-hours:access')")
    public ResponseEntity<Report> analyze(@AuthenticationPrincipal SessionPrincipal user, @PathVariable String id,
            @RequestBody WorkEfficiencyService.Request request) {
        var summary = service.summarize(user.id(), id, request);
        var response = ResponseEntity.ok().cacheControl(CacheControl.noStore());
        if (!request.explain()) return response.body(new Report(summary.facts(), summary.salesId(), "", ""));
        var scope = new Scope(user.id(), request.accountId() == null ? 0 : request.accountId(), "work-hours");
        var report = analysis.generate(scope, summary.facts(),
                "仅根据汇总说明工时和排班核查顺序。无打卡不能认定缺勤，禁止推断个人情况或补算未提供的人效。", List.of());
        if (!summary.equals(service.summarize(user.id(), id, request))) throw WorkEfficiencyService.changed();
        return response.body(new Report(summary.facts(), summary.salesId(), report.analysis(), report.notice()));
    }
}
