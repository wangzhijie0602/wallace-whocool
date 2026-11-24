package com.wallace.whocool.controller;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.security.SessionPrincipal;
import com.wallace.whocool.service.DemandService;
import com.wallace.whocool.service.DemandRecordService;
import com.wallace.whocool.service.DemandReportService;
import com.wallace.whocool.service.DemandSummaryService;
import com.wallace.whocool.service.BackgroundTaskService;
import com.wallace.whocool.service.BackgroundTaskService.Kind;
import com.wallace.whocool.dto.SummarizeDemandRequest;
import com.wallace.whocool.dto.RenameDemandRecordRequest;
import jakarta.validation.Valid;
import com.wallace.whocool.vo.DemandModels;
import com.wallace.whocool.vo.PageView;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Pattern;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.YearMonth;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/manyibao-accounts/{accountId}/demand")
public class DemandController {
    private final DemandService demand;
    private final DemandSummaryService summary;
    private final DemandReportService reports;
    private final DemandRecordService records;
    private final BackgroundTaskService tasks;
    public DemandController(DemandService demand,DemandSummaryService summary,DemandReportService reports,DemandRecordService records,BackgroundTaskService tasks) {
        this.demand=demand;this.summary=summary;this.reports=reports;this.records=records;this.tasks=tasks;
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
        return summary.summarizeAndSave(user.id(),accountId,body.deliveryIds());
    }

    @PostMapping(value="/summary", headers="Prefer=respond-async")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public BackgroundTaskService.Accepted backgroundSummary(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @Valid @RequestBody SummarizeDemandRequest body) {
        return tasks.submit(user.id(), accountId, Kind.DEMAND_SUMMARY, body.deliveryIds());
    }

    @PostMapping(value="/ledger", headers="Prefer=respond-async")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public BackgroundTaskService.Accepted backgroundLedger(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @Valid @RequestBody SummarizeDemandRequest body) {
        return tasks.submit(user.id(), accountId, Kind.DEMAND_LEDGER, body.deliveryIds());
    }

    @GetMapping("/records")
    public PageView<DemandModels.SavedRecord> records(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @RequestParam(defaultValue="1") @Min(1) @Max(1000000) int page) {
        return records.list(user.id(),accountId,page);
    }

    @GetMapping("/records/{recordId}")
    public ResponseEntity<DemandModels.Snapshot> record(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @PathVariable @Positive long recordId) {
        var snapshot = records.get(user.id(),accountId,recordId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .header(BackgroundTaskService.RECEIPT_HEADER, tasks.recordReceipt(user.id(), accountId, Kind.DEMAND_SUMMARY, Long.toString(recordId)))
            .header(BackgroundTaskService.LEDGER_RECEIPT_HEADER, tasks.ledgerReceipt(user.id(), accountId, snapshot))
            .body(snapshot);
    }

    @PatchMapping("/records/{recordId}/name")
    public DemandModels.SavedRecord renameRecord(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @PathVariable @Positive long recordId,
            @Valid @RequestBody RenameDemandRecordRequest body) {
        return records.rename(user.id(),accountId,recordId,body);
    }

    @DeleteMapping("/records/{recordId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteRecord(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @PathVariable @Positive long recordId) {
        records.delete(user.id(),accountId,recordId);
    }

    /** 转发单张司机货单的 PDF 原件，响应只能作为附件下载且禁止缓存。 */
    @PostMapping("/deliveries/{deliveryId}/pdf")
    public ResponseEntity<byte[]> downloadDriverPdf(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId,
            @PathVariable @Pattern(regexp = DemandModels.DRIVER_PREFIX + "[0-9]{1,32}") String deliveryId) {
        var pdf = demand.downloadDriverPdf(user.id(), accountId, deliveryId);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_PDF)
                .contentLength(pdf.bytes().length)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(pdf.filename(), StandardCharsets.UTF_8).build().toString())
                .body(pdf.bytes());
    }

    @PostMapping("/query")
    public PageView<DemandModels.Delivery> query(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @RequestParam(defaultValue="1") @Min(1) @Max(500) int page,
            @RequestParam(defaultValue="legacy") @jakarta.validation.constraints.Pattern(regexp="driver|legacy") String source,
            @RequestParam(required=false) @jakarta.validation.constraints.Pattern(regexp="[0-9]{4}-(0[1-9]|1[0-2])") String month,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate endDate) {
        boolean driver = source.equals("driver");
        YearMonth requestedMonth = month == null ? null : YearMonth.parse(month);
        if (startDate != null || endDate != null) {
            if (!driver || startDate == null || endDate == null || startDate.isAfter(endDate))
                throw new ApiException(HttpStatus.BAD_REQUEST,"INVALID_DEMAND_DATE_FILTER","请为司机货单选择有效的配送日期范围");
            if (requestedMonth != null && (startDate.isBefore(requestedMonth.atDay(1)) || endDate.isAfter(requestedMonth.atEndOfMonth())))
                throw new ApiException(HttpStatus.BAD_REQUEST,"INVALID_DEMAND_DATE_FILTER","配送日期范围须在所选月份内");
        } else if (requestedMonth != null) {
            startDate = requestedMonth.atDay(1);
            endDate = requestedMonth.atEndOfMonth();
        }
        return demand.query(user.id(),accountId,page,driver,startDate,endDate);
    }
}
