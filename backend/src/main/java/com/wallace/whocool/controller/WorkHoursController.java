package com.wallace.whocool.controller;

import com.wallace.whocool.security.SessionPrincipal;
import com.wallace.whocool.service.WorkHoursService;
import com.wallace.whocool.vo.PageView;
import com.wallace.whocool.vo.WorkHoursModels;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.io.IOException;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/work-hours")
public class WorkHoursController {
    private final WorkHoursService hours;
    public WorkHoursController(WorkHoursService hours) { this.hours = hours; }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<WorkHoursModels.Detail> create(@AuthenticationPrincipal SessionPrincipal user,
            @RequestParam MultipartFile file, @RequestParam(defaultValue = "") String tripleDates) throws IOException {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(hours.create(user.id(), file.getOriginalFilename(), file.getBytes(), tripleDates));
    }
    @GetMapping
    public ResponseEntity<PageView<WorkHoursModels.Record>> list(@AuthenticationPrincipal SessionPrincipal user,
            @RequestParam(defaultValue = "1") int page) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(hours.list(user.id(), page));
    }
    @GetMapping("/{id}")
    public ResponseEntity<WorkHoursModels.Detail> get(@AuthenticationPrincipal SessionPrincipal user, @PathVariable String id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(hours.get(user.id(), id));
    }
    public record SaveHourlyRates(@NotNull @PositiveOrZero Long version,
                                  @NotNull @Size(max = 10000) java.util.List<WorkHoursModels.HourlyRate> hourlyRates, String subsidyStandard) { }
    @PutMapping("/{id}/hourly-rates")
    public ResponseEntity<WorkHoursModels.HourlyRates> saveHourlyRates(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable String id, @Valid @RequestBody SaveHourlyRates body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(hours.saveHourlyRates(user.id(), id, body.version(), body.hourlyRates(), body.subsidyStandard()));
    }
    public record Rename(@NotBlank @Size(max = 120) @Pattern(regexp = "[^\\p{Cntrl}]+") String name, @NotNull @PositiveOrZero Long version) { }
    @PatchMapping("/{id}/name")
    public ResponseEntity<WorkHoursModels.Record> rename(@AuthenticationPrincipal SessionPrincipal user,
            @PathVariable String id, @Valid @RequestBody Rename body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(hours.rename(user.id(), id, body.version(), body.name()));
    }
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal SessionPrincipal user, @PathVariable String id,
            @RequestParam @PositiveOrZero long version) {
        hours.delete(user.id(), id, version);
        return ResponseEntity.noContent().build();
    }
}
