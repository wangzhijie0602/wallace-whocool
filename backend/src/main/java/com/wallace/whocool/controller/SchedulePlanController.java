package com.wallace.whocool.controller;

import com.wallace.whocool.mapper.AiConversationMapper.Scope;
import com.wallace.whocool.security.SessionPrincipal;
import com.wallace.whocool.service.AnalysisService;
import com.wallace.whocool.service.SchedulePlanner;
import com.wallace.whocool.service.ScheduleService;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
public class SchedulePlanController {
    private final ScheduleService schedules;
    private final SchedulePlanner planner;
    private final AnalysisService analysis;

    public SchedulePlanController(ScheduleService schedules, SchedulePlanner planner, AnalysisService analysis) {
        this.schedules = schedules;
        this.planner = planner;
        this.analysis = analysis;
    }

    /** 模型不可用时仍返回本地草案和缺口。 */
    public record Preview(SchedulePlanner.Draft draft, String analysis, String notice) { }

    /** 只读本人排班，不保存也不发布。应用时仍走带版本的完整草稿校验。 */
    @PostMapping("/schedules/{id}/ai/plan")
    @PreAuthorize("hasAuthority('ai:use') and hasAuthority('schedules:access')")
    public ResponseEntity<Preview> preview(@AuthenticationPrincipal SessionPrincipal user, @PathVariable String id,
            @RequestBody SchedulePlanner.Request request) {
        var draft = planner.plan(schedules.get(user.id(), id), request);
        var response = ResponseEntity.ok().cacheControl(CacheControl.noStore());
        if (!request.explain()) return response.body(new Preview(draft, "", ""));
        var report = analysis.generate(new Scope(user.id(), 0, "schedule"), planner.facts(request, draft),
                "根据排班草案的缺口与冲突人次给出人工核查顺序。不要生成名单、修改排班或断言合规。", List.of());
        return response.body(new Preview(draft, report.analysis(), report.notice()));
    }
}
