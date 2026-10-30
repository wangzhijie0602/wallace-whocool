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
    private final com.wallace.whocool.service.SalesRecordService records;
    public SalesController(SalesService sales,com.wallace.whocool.service.SalesRecordService records) { this.sales=sales;this.records=records; }
    @GetMapping
    public ResponseEntity<com.wallace.whocool.vo.PageView<SalesModels.Record>> list(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId,@RequestParam(defaultValue="1") int page) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(records.list(user.id(),accountId,page));
    }
    @GetMapping("/{id}")
    public ResponseEntity<SalesModels.Detail> get(@AuthenticationPrincipal SessionPrincipal user,@PathVariable @Positive long accountId,@PathVariable String id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(records.get(user.id(),accountId,id));
    }
    @PatchMapping("/{id}/name")
    public ResponseEntity<SalesModels.Record> rename(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId,@PathVariable String id,
            @Valid @RequestBody com.wallace.whocool.dto.RenameSalesRecordRequest body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(records.rename(user.id(),accountId,id,body));
    }
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId,@PathVariable String id) {
        records.delete(user.id(),accountId,id);
        return ResponseEntity.noContent().build();
    }
    public record Query(@NotNull LocalDate startDate, @NotNull LocalDate endDate) { }
    @PostMapping("/query")
    public ResponseEntity<SalesModels.Detail> query(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @Valid @RequestBody Query body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(sales.query(user.id(),accountId,body.startDate(),body.endDate()));
    }
}
