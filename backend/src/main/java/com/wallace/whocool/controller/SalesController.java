package com.wallace.whocool.controller;

import java.time.LocalDate;
import java.util.UUID;
import com.wallace.whocool.dto.RenameSalesRecordRequest;
import com.wallace.whocool.security.SessionPrincipal;
import com.wallace.whocool.service.BackgroundTaskService;
import com.wallace.whocool.service.BackgroundTaskService.Kind;
import com.wallace.whocool.service.MarinadeService;
import com.wallace.whocool.service.SalesService;
import com.wallace.whocool.vo.MarinadeModels;
import com.wallace.whocool.vo.PageView;
import com.wallace.whocool.vo.SalesModels;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/manyibao-accounts/{accountId}/sales")
public class SalesController {
    private final SalesService sales;
    private final com.wallace.whocool.service.SalesRecordService records;
    private final MarinadeService marinade;
    private final BackgroundTaskService tasks;
    public SalesController(SalesService sales,com.wallace.whocool.service.SalesRecordService records,MarinadeService marinade,BackgroundTaskService tasks) {
        this.sales=sales;this.records=records;this.marinade=marinade;this.tasks=tasks;
    }
    @GetMapping
    public ResponseEntity<com.wallace.whocool.vo.PageView<SalesModels.Record>> list(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId,@RequestParam(defaultValue="1") int page) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(records.list(user.id(),accountId,page));
    }
    @GetMapping("/{id}")
    public ResponseEntity<SalesModels.Detail> get(@AuthenticationPrincipal SessionPrincipal user,@PathVariable @Positive long accountId,@PathVariable String id) {
        var detail = records.get(user.id(),accountId,id);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .header(BackgroundTaskService.RECEIPT_HEADER, tasks.recordReceipt(user.id(), accountId, Kind.SALES, detail.record().id()))
            .body(detail);
    }
    @PatchMapping("/{id}/name")
    public ResponseEntity<SalesModels.Record> rename(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId,@PathVariable String id,
            @Valid @RequestBody RenameSalesRecordRequest body) {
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

    @PostMapping("/marinade/query")
    public ResponseEntity<MarinadeModels.SavedReport> marinade(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @Valid @RequestBody Query body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(marinade.query(user.id(),accountId,body.startDate(),body.endDate()));
    }

    @PostMapping(value="/query", headers="Prefer=respond-async")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public BackgroundTaskService.Accepted backgroundSales(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @Valid @RequestBody Query body) {
        return tasks.submit(user.id(), accountId, Kind.SALES, new BackgroundTaskService.DateRange(body.startDate(), body.endDate()));
    }

    @PostMapping(value="/marinade/query", headers="Prefer=respond-async")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public BackgroundTaskService.Accepted backgroundMarinade(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @Valid @RequestBody Query body) {
        return tasks.submit(user.id(), accountId, Kind.MARINADE, new BackgroundTaskService.DateRange(body.startDate(), body.endDate()));
    }

    @GetMapping("/marinade")
    public ResponseEntity<PageView<MarinadeModels.Record>> marinadeRecords(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @RequestParam(defaultValue="1") int page) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(marinade.list(user.id(),accountId,page));
    }

    @GetMapping("/marinade/{id}")
    public ResponseEntity<MarinadeModels.SavedReport> marinadeRecord(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @PathVariable UUID id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(marinade.get(user.id(),accountId,id));
    }

    @PostMapping("/marinade/{id}/open")
    public ResponseEntity<MarinadeModels.SavedReport> openMarinadeRecord(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @PathVariable UUID id) {
        var detail = marinade.open(user.id(),accountId,id);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .header(BackgroundTaskService.RECEIPT_HEADER, tasks.recordReceipt(user.id(), accountId, Kind.MARINADE, id.toString()))
            .body(detail);
    }

    @PatchMapping("/marinade/{id}/name")
    public ResponseEntity<MarinadeModels.Record> renameMarinadeRecord(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @PathVariable UUID id, @Valid @RequestBody RenameSalesRecordRequest body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(marinade.rename(user.id(),accountId,id,body));
    }

    @DeleteMapping("/marinade/{id}")
    public ResponseEntity<Void> deleteMarinadeRecord(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @PathVariable UUID id) {
        marinade.delete(user.id(),accountId,id);
        return ResponseEntity.noContent().build();
    }
}
