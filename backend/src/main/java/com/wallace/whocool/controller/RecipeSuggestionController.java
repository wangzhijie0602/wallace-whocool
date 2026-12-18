package com.wallace.whocool.controller;

import com.wallace.whocool.mapper.AiConversationMapper.Scope;
import com.wallace.whocool.security.SessionPrincipal;
import com.wallace.whocool.service.AnalysisService;
import com.wallace.whocool.service.RecipeSuggestionService;
import com.wallace.whocool.service.RecipeSuggestionService.Apply;
import com.wallace.whocool.service.RecipeSuggestionService.Preview;
import com.wallace.whocool.vo.AnalysisReport;
import jakarta.validation.Valid;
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

/** 共享配方辅助维护，浏览、解读和写入均要求资料管理及 AI 权限。 */
@RestController
@RequestMapping("/admin/catalog/recipes/{code}/suggestions")
@PreAuthorize("hasAuthority('catalog:manage') and hasAuthority('ai:use')")
public class RecipeSuggestionController {
    private final RecipeSuggestionService suggestions;
    private final AnalysisService analysis;

    public RecipeSuggestionController(RecipeSuggestionService suggestions, AnalysisService analysis) {
        this.suggestions = suggestions;
        this.analysis = analysis;
    }

    /** 本地匹配不扣模型额度，也不修改商品状态。 */
    @GetMapping
    public ResponseEntity<Preview> preview(@PathVariable String code) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(suggestions.preview(code));
    }

    /** 重新生成预览并校验指纹，释放数据库事务后再请求模型。共享资料不绑定门店。 */
    @PostMapping("/explain")
    public ResponseEntity<AnalysisReport> explain(@AuthenticationPrincipal SessionPrincipal actor,
            @PathVariable String code, @RequestParam String fingerprint) {
        var facts = suggestions.facts(suggestions.preview(code), fingerprint);
        var report = analysis.generate(new Scope(actor.id(), 0, "recipe"), facts,
                "比较参考配方，指出哪些物料、单位和用量需要人工核对。不要生成新用量。", List.of());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(report);
    }

    /** 只在人工确认后新增目标商品的配方，版本冲突返回 409。 */
    @PostMapping("/apply")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void apply(@AuthenticationPrincipal SessionPrincipal actor, @PathVariable String code,
            @RequestBody @Valid Apply request) {
        suggestions.apply(actor.id(), code, request);
    }
}
