package com.wallace.whocool.controller;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.dto.SummarizeScrapRequest;
import com.wallace.whocool.dto.RenameDemandRecordRequest;
import com.wallace.whocool.security.SessionPrincipal;
import com.wallace.whocool.service.BackgroundTaskService;
import com.wallace.whocool.service.BackgroundTaskService.Kind;
import com.wallace.whocool.service.ScrapService;
import com.wallace.whocool.service.ScrapRecordService;
import com.wallace.whocool.vo.PageView;
import com.wallace.whocool.vo.ScrapModels;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.LocalDate;
import java.time.YearMonth;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/manyibao-accounts/{accountId}/scrap")
public class ScrapController {
    private final ScrapService scrap;
    private final BackgroundTaskService tasks;
    private final ScrapRecordService records;

    public ScrapController(ScrapService scrap, BackgroundTaskService tasks, ScrapRecordService records) {
        this.scrap = scrap;
        this.tasks = tasks;
        this.records = records;
    }

    @GetMapping("/records")
    public PageView<ScrapModels.SavedRecord> records(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @RequestParam(defaultValue = "1") @Min(1) @Max(1000000) int page) {
        return records.list(user.id(), accountId, page);
    }

    /** 打开已有快照，沿用原汇总任务的已读回执。 */
    @GetMapping("/records/{recordId}")
    public ResponseEntity<ScrapModels.Summary> record(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @PathVariable @Positive long recordId) {
        var summary = records.get(user.id(), accountId, recordId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(BackgroundTaskService.RECEIPT_HEADER,
                        tasks.recordReceipt(user.id(), accountId, Kind.SCRAP_SUMMARY, Long.toString(recordId)))
                .body(summary);
    }

    @PatchMapping("/records/{recordId}/name")
    public ScrapModels.SavedRecord renameRecord(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @PathVariable @Positive long recordId,
            @Valid @RequestBody RenameDemandRecordRequest body) {
        return records.rename(user.id(), accountId, recordId, body);
    }

    @DeleteMapping("/records/{recordId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteRecord(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @PathVariable @Positive long recordId) {
        records.delete(user.id(), accountId, recordId);
    }
    /** 按月份或包含起止日的日期范围查询报废单。日期参数均省略时查询全部记录。 */
    @PostMapping("/query")
    public PageView<ScrapModels.Bill> query(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @RequestParam(defaultValue = "1") @Min(1) @Max(1500) int page,
            @RequestParam(required = false) @Pattern(regexp = "[0-9]{4}-(0[1-9]|1[0-2])") String month,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate) {
        if (startDate != null || endDate != null) {
            if (month != null || startDate == null || endDate == null || startDate.isAfter(endDate)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SCRAP_DATE_FILTER", "请选择报废月份或有效的报废日期范围");
            }
        } else if (month != null) {
            YearMonth requestedMonth = YearMonth.parse(month);
            startDate = requestedMonth.atDay(1);
            endDate = requestedMonth.atEndOfMonth();
        }
        return scrap.query(user.id(), accountId, page, startDate, endDate);
    }
    @PostMapping("/summary")
    public ScrapModels.Summary summary(@AuthenticationPrincipal SessionPrincipal user,@PathVariable @Positive long accountId,
            @Valid @RequestBody SummarizeScrapRequest body, @RequestParam(defaultValue = "false") boolean save) {
        return save ? scrap.summarizeAndSave(user.id(), accountId, body.billIds())
                : scrap.summarize(user.id(), accountId, body.billIds());
    }

    @PostMapping(value="/summary", headers="Prefer=respond-async")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public BackgroundTaskService.Accepted backgroundSummary(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @Valid @RequestBody SummarizeScrapRequest body,
            @RequestParam(defaultValue = "false") boolean save) {
        return tasks.submit(user.id(), accountId, Kind.SCRAP_SUMMARY, save ? body : body.billIds());
    }
}
