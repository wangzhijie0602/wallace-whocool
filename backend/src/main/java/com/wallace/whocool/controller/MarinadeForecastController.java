package com.wallace.whocool.controller;

import com.wallace.whocool.security.SessionPrincipal;
import com.wallace.whocool.service.MarinadeForecastService;
import com.wallace.whocool.vo.MarinadeForecast.Plan;
import com.wallace.whocool.vo.MarinadeForecast.Request;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** 单份腌制记录的临时试算与可选解读，不修改已保存记录。 */
@RestController
public class MarinadeForecastController {
    private final MarinadeForecastService forecasts;

    public MarinadeForecastController(MarinadeForecastService forecasts) {
        this.forecasts = forecasts;
    }

    /** 首次加载和后续补录均校验账号与版本，依据变更后返回 409。 */
    @PostMapping("/manyibao-accounts/{accountId}/sales/marinade/{id}/forecast")
    @PreAuthorize("hasAuthority('ai:use') and hasAuthority('marinade:access')")
    public ResponseEntity<Plan> forecast(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable @Positive long accountId, @PathVariable UUID id, @RequestBody @Valid Request request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(forecasts.forecast(user.id(), accountId, id, request));
    }
}
