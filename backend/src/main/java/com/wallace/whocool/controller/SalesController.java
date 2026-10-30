package com.wallace.whocool.controller;

import java.time.LocalDate;
import com.wallace.whocool.security.SessionPrincipal;
import com.wallace.whocool.service.SalesService;
import com.wallace.whocool.vo.SalesModels;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/manyibao-accounts/{accountId}/sales")
public class SalesController {
    private final SalesService sales;
    public SalesController(SalesService sales) { this.sales=sales; }
    public record Query(@NotNull LocalDate startDate, @NotNull LocalDate endDate) { }
    @PostMapping("/query")
    public ResponseEntity<SalesModels.Report> query(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @Valid @RequestBody Query body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(sales.query(user.id(),accountId,body.startDate(),body.endDate()));
    }
}
