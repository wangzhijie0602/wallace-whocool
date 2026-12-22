package com.wallace.whocool.controller;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.mapper.AiConversationMapper.Scope;
import com.wallace.whocool.security.SessionPrincipal;
import com.wallace.whocool.service.AnalysisService;
import com.wallace.whocool.service.StoreComparisonService;
import com.wallace.whocool.service.StoreComparisonService.Request;
import com.wallace.whocool.service.StoreComparisonService.Summary;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
public class StoreComparisonController {
    private final StoreComparisonService comparisons;
    private final AnalysisService analysis;

    public StoreComparisonController(StoreComparisonService comparisons, AnalysisService analysis) {
        this.comparisons = comparisons;
        this.analysis = analysis;
    }

    /** 报告仅在本次请求返回，不存入任何一家门店的会话。 */
    public record Report(Summary summary, String analysis, String notice) { }

    /** 不接受历史上下文。无可比项或查询进价时不调用模型。 */
    @PostMapping("/ai/store-comparison")
    @PreAuthorize("hasAuthority('ai:use')")
    public ResponseEntity<Report> compare(@AuthenticationPrincipal SessionPrincipal user, @RequestBody Request request) {
        var summary = comparisons.compare(user.id(), request);
        var response = ResponseEntity.ok().cacheControl(CacheControl.noStore());
        if (!request.explain() || summary.rows().isEmpty() || "demand".equals(request.module())) {
            comparisons.authorize(user.id(), request);
            return response.body(new Report(summary, "", ""));
        }
        var scope = new Scope(user.id(), 0, "comparison", List.copyOf(request.accounts()));
        var report = analysis.generate(scope, comparisons.facts(request, summary),
                "首项指标计数是所选门店数。按门店编号和项目编号说明同项差异及覆盖限制，缺项不计零，不跨项相加，不推断排名原因。", List.of());
        // 模型调用在快照事务外。撤权、删除门店、替换原件时绝不能沿用旧报告。
        if (!summary.equals(comparisons.compare(user.id(), request))) {
            throw new ApiException(HttpStatus.CONFLICT, "COMPARISON_CHANGED", "对比来源已变化，请重新核对");
        }
        return response.body(new Report(summary, report.analysis(), report.notice()));
    }
}
