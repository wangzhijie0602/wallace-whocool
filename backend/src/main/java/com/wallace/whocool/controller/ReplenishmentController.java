package com.wallace.whocool.controller;

import com.wallace.whocool.mapper.AiConversationMapper.Scope;
import com.wallace.whocool.security.SessionPrincipal;
import com.wallace.whocool.service.AnalysisService;
import com.wallace.whocool.service.ReplenishmentService;
import com.wallace.whocool.vo.Replenishment.Basis;
import com.wallace.whocool.vo.Replenishment.Request;
import com.wallace.whocool.vo.Replenishment.Result;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 临时要货清单不写入业务表或会话，浏览和试算均复核销售、要货及 AI 权限。 */
@RestController
@RequestMapping("/manyibao-accounts/{accountId}/sales/{id}/replenishment")
@PreAuthorize("hasAuthority('ai:use') and hasAuthority('sales:access') and hasAuthority('demand:access')")
public class ReplenishmentController {
    private final ReplenishmentService plans;
    private final AnalysisService analysis;

    public ReplenishmentController(ReplenishmentService plans, AnalysisService analysis) {
        this.plans = plans;
        this.analysis = analysis;
    }

    /** 只读取所选销售记录的物料与可用配送规格，不调用模型。 */
    @GetMapping
    public ResponseEntity<Basis> basis(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @PathVariable @Pattern(regexp = "[a-f0-9-]{36}") String id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(plans.source(user.id(), accountId, id).basis());
    }

    /** 重新核验来源后试算。可选解读复用调用限额，模型不可改写建议数量。 */
    @PostMapping
    public ResponseEntity<Result> preview(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @PathVariable @Pattern(regexp = "[a-f0-9-]{36}") String id,
            @Valid @RequestBody Request request) {
        var source = plans.source(user.id(), accountId, id);
        var lines = plans.calculate(source, request);
        var result = new Result(lines, "", "");
        if (Boolean.TRUE.equals(request.explain())) {
            var report = analysis.generate(new Scope(user.id(), accountId, "replenishment"),
                    plans.facts(source.basis(), request.cycle(), lines),
                    "请指出要货清单中需优先核对的缺数、整包余量和保质期风险。仅解释已算结果，不代替人工决策。", List.of());
            result = new Result(lines, report.analysis(), report.notice());
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }
}
