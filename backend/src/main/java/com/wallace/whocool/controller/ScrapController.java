package com.wallace.whocool.controller;

import com.wallace.whocool.dto.SummarizeScrapRequest;
import com.wallace.whocool.security.SessionPrincipal;
import com.wallace.whocool.service.ScrapService;
import com.wallace.whocool.vo.PageView;
import com.wallace.whocool.vo.ScrapModels;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/manyibao-accounts/{accountId}/scrap")
public class ScrapController {
    private final ScrapService scrap;
    public ScrapController(ScrapService scrap) { this.scrap=scrap; }
    @PostMapping("/query")
    public PageView<ScrapModels.Bill> query(@AuthenticationPrincipal SessionPrincipal user,@PathVariable @Positive long accountId,
            @RequestParam(defaultValue="1") @Min(1) @Max(1500) int page) { return scrap.query(user.id(),accountId,page); }
    @PostMapping("/summary")
    public ScrapModels.Summary summary(@AuthenticationPrincipal SessionPrincipal user,@PathVariable @Positive long accountId,
            @Valid @RequestBody SummarizeScrapRequest body) { return scrap.summarize(user.id(),accountId,body.billIds()); }
}
