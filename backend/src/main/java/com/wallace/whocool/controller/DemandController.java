package com.wallace.whocool.controller;

import com.wallace.whocool.security.SessionPrincipal;
import com.wallace.whocool.service.DemandService;
import com.wallace.whocool.service.DemandReportService;
import com.wallace.whocool.service.DemandSummaryService;
import com.wallace.whocool.dto.SummarizeDemandRequest;
import jakarta.validation.Valid;
import com.wallace.whocool.vo.DemandModels;
import com.wallace.whocool.vo.PageView;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/manyibao-accounts/{accountId}/demand")
public class DemandController {
    private final DemandService demand;
    private final DemandSummaryService summary;
    private final DemandReportService reports;
    public DemandController(DemandService demand,DemandSummaryService summary,DemandReportService reports) {
        this.demand=demand;this.summary=summary;this.reports=reports;
    }
    @PostMapping("/report-unmatched")
    public DemandReportService.Result report(@AuthenticationPrincipal SessionPrincipal user,@PathVariable @Positive long accountId,
            @Valid @RequestBody SummarizeDemandRequest body) {
        return reports.report(user.id(),accountId,body.deliveryIds());
    }
    @PostMapping("/ledger")
    public DemandModels.Ledger ledger(@AuthenticationPrincipal SessionPrincipal user,@PathVariable @Positive long accountId,
            @Valid @RequestBody SummarizeDemandRequest body) {
        return summary.ledger(user.id(),accountId,body.deliveryIds());
    }

    @PostMapping("/summary")
    public DemandModels.Summary summarize(@AuthenticationPrincipal SessionPrincipal user,@PathVariable @Positive long accountId,
            @Valid @RequestBody SummarizeDemandRequest body) {
        return summary.summarize(user.id(),accountId,body.deliveryIds());
    }

    @PostMapping("/query")
    public PageView<DemandModels.Delivery> query(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @RequestParam(defaultValue="1") @Min(1) @Max(500) int page,
            @RequestParam(defaultValue="legacy") @jakarta.validation.constraints.Pattern(regexp="driver|legacy") String source,
            @RequestParam(required=false) @jakarta.validation.constraints.Pattern(regexp="[0-9]{4}-(0[1-9]|1[0-2])") String month) {
        return demand.query(user.id(),accountId,page,source.equals("driver"),month==null?null:java.time.YearMonth.parse(month));
    }
}
