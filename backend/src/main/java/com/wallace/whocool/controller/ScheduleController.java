package com.wallace.whocool.controller;

import com.wallace.whocool.security.SessionPrincipal;
import com.wallace.whocool.service.ScheduleService;
import com.wallace.whocool.vo.PageView;
import com.wallace.whocool.vo.ScheduleModels.*;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/schedules")
public class ScheduleController {
    private final ScheduleService schedules;
    public ScheduleController(ScheduleService schedules) { this.schedules = schedules; }

    @GetMapping
    public ResponseEntity<PageView<Summary>> list(@AuthenticationPrincipal SessionPrincipal user, @RequestParam(defaultValue = "1") int page) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(schedules.list(user.id(), page));
    }
    @GetMapping("/{id}")
    public ResponseEntity<Detail> get(@AuthenticationPrincipal SessionPrincipal user, @PathVariable String id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(schedules.get(user.id(), id));
    }
    @PostMapping
    public ResponseEntity<Detail> create(@AuthenticationPrincipal SessionPrincipal user, @RequestBody Create body) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(schedules.create(user.id(), body));
    }
    @PutMapping("/{id}")
    public ResponseEntity<Detail> save(@AuthenticationPrincipal SessionPrincipal user, @PathVariable String id, @RequestBody Save body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(schedules.save(user.id(), id, body));
    }
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal SessionPrincipal user, @PathVariable String id, @RequestParam long version) {
        schedules.delete(user.id(), id, version);
        return ResponseEntity.noContent().build();
    }
}
