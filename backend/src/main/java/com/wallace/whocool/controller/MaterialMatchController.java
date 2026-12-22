package com.wallace.whocool.controller;

import com.wallace.whocool.mapper.AiConversationMapper.Scope;
import com.wallace.whocool.security.SessionPrincipal;
import com.wallace.whocool.service.AnalysisService;
import com.wallace.whocool.service.MaterialMatchService;
import com.wallace.whocool.vo.AnalysisReport;
import com.wallace.whocool.vo.MaterialMatch.Choice;
import com.wallace.whocool.vo.MaterialMatch.History;
import com.wallace.whocool.vo.MaterialMatch.Preview;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 共享物料匹配不依赖门店会话，读写和解读均要求资料管理和 AI 使用权限。 */
@RestController
@RequestMapping("/admin/catalog/material-matches")
@PreAuthorize("hasAuthority('catalog:manage') and hasAuthority('ai:use')")
public class MaterialMatchController {
    private final MaterialMatchService matches;
    private final AnalysisService analysis;

    public MaterialMatchController(MaterialMatchService matches, AnalysisService analysis) {
        this.matches = matches;
        this.analysis = analysis;
    }

    /** 按配送待完善编号只读预览，不扣模型额度。 */
    @GetMapping("/{id}")
    public ResponseEntity<Preview> preview(@PathVariable @Positive long id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(matches.preview(id));
    }

    /** 仅允许模型解释当前预览，不接受模型返回的匹配关系或系数。 */
    @PostMapping("/{id}/explain")
    public ResponseEntity<AnalysisReport> explain(@AuthenticationPrincipal SessionPrincipal actor,
            @PathVariable @Positive long id, @RequestParam String fingerprint) {
        var facts = matches.facts(matches.preview(id), fingerprint);
        var report = analysis.generate(new Scope(actor.id(), 0, "material"), facts,
                "按候选顺序说明匹配依据，指出同名异规格、单位和多候选风险，列出人工检查步骤。", List.of());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(report);
    }

    /** 人工确认后仅新增草稿对应的配送规格，过期或重复确认返回 409。 */
    @PostMapping("/{id}/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void confirm(@AuthenticationPrincipal SessionPrincipal actor, @PathVariable @Positive long id,
            @RequestBody @Valid Choice choice) {
        matches.confirm(actor.id(), id, choice);
    }

    /** 最近的物料匹配确认记录。 */
    @GetMapping("/recent")
    public ResponseEntity<List<History>> recent() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(matches.recent());
    }
}
