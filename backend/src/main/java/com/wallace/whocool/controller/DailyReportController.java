package com.wallace.whocool.controller;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.security.SessionPrincipal;
import com.wallace.whocool.service.BackgroundTaskService;
import jakarta.validation.constraints.Positive;
import java.time.LocalDate;
import java.time.ZoneId;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class DailyReportController {
    private final BackgroundTaskService tasks;

    public DailyReportController(BackgroundTaskService tasks) {
        this.tasks = tasks;
    }

    /** 按上海营业日提交日报，禁止未来日期。返回可轮询的回执，主动更新仍复用同一条消息。 */
    @PostMapping("/manyibao-accounts/{accountId}/ai/daily")
    @PreAuthorize("hasAuthority('ai:use')")
    public ResponseEntity<BackgroundTaskService.Accepted> daily(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @RequestParam LocalDate day,
            @RequestParam(defaultValue = "false") boolean refresh) {
        if (day.getYear() < 1 || day.isAfter(LocalDate.now(ZoneId.of("Asia/Shanghai")))) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_BUSINESS_DAY", "请选择有效的营业日，不能晚于今天。");
        }
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore())
                .body(tasks.submitDaily(user.id(), accountId, day, refresh));
    }
}
