package com.wallace.whocool.controller;

import com.wallace.whocool.dto.SummarizeScrapRequest;
import com.wallace.whocool.security.SessionPrincipal;
import com.wallace.whocool.service.BackgroundTaskService;
import com.wallace.whocool.service.BackgroundTaskService.Kind;
import com.wallace.whocool.service.ScrapService;
import com.wallace.whocool.vo.PageView;
import com.wallace.whocool.vo.ScrapModels;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/manyibao-accounts/{accountId}/scrap")
public class ScrapController {
    private final ScrapService scrap;
    private final BackgroundTaskService tasks;
    public ScrapController(ScrapService scrap, BackgroundTaskService tasks) { this.scrap=scrap;this.tasks=tasks; }
    @PostMapping("/query")
    public PageView<ScrapModels.Bill> query(@AuthenticationPrincipal SessionPrincipal user,@PathVariable @Positive long accountId,
            @RequestParam(defaultValue="1") @Min(1) @Max(1500) int page) { return scrap.query(user.id(),accountId,page); }
    @PostMapping("/summary")
    public ScrapModels.Summary summary(@AuthenticationPrincipal SessionPrincipal user,@PathVariable @Positive long accountId,
            @Valid @RequestBody SummarizeScrapRequest body) { return scrap.summarize(user.id(),accountId,body.billIds()); }

    @PostMapping(value="/summary", headers="Prefer=respond-async")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public BackgroundTaskService.Accepted backgroundSummary(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @Valid @RequestBody SummarizeScrapRequest body) {
        return tasks.submit(user.id(), accountId, Kind.SCRAP_SUMMARY, body.billIds());
    }
}
