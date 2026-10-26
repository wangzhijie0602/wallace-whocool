package com.wallace.whocool.controller;

import com.wallace.whocool.common.ValidationLimits;
import com.wallace.whocool.dto.SaveManyibaoAccountRequest;
import com.wallace.whocool.security.SessionPrincipal;
import com.wallace.whocool.service.ManyibaoAccountService;
import com.wallace.whocool.vo.ManyibaoAccountView;
import com.wallace.whocool.vo.PageView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

/** 所属用户只从会话取得；超级管理员同样只能操作自己的满意堡账号。 */
@RestController
@RequestMapping("/manyibao-accounts")
public class ManyibaoAccountController {
    private final ManyibaoAccountService accounts;
    public ManyibaoAccountController(ManyibaoAccountService accounts) { this.accounts = accounts; }

    @GetMapping
    public PageView<ManyibaoAccountView> list(@AuthenticationPrincipal SessionPrincipal actor,
            @RequestParam(defaultValue = "1") @Min(ValidationLimits.PAGE_MIN) int page,
            @RequestParam(defaultValue = "20") @Min(ValidationLimits.PAGE_SIZE_MIN) @Max(ValidationLimits.PAGE_SIZE_MAX) int size,
            @RequestParam(defaultValue = "") @Size(max = ValidationLimits.SEARCH_QUERY_MAX_LENGTH) String query) {
        return accounts.list(actor.id(), page, size, query);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ManyibaoAccountView create(@AuthenticationPrincipal SessionPrincipal actor,
            @Valid @RequestBody SaveManyibaoAccountRequest body) {
        return accounts.save(actor.id(), null, body);
    }

    @GetMapping("/{id}")
    public ManyibaoAccountView get(@AuthenticationPrincipal SessionPrincipal actor, @PathVariable @Positive long id) {
        return accounts.get(actor.id(), id);
    }

    @PutMapping("/{id}")
    public ManyibaoAccountView update(@AuthenticationPrincipal SessionPrincipal actor, @PathVariable @Positive long id,
            @Valid @RequestBody SaveManyibaoAccountRequest body) {
        return accounts.save(actor.id(), id, body);
    }

    @PostMapping("/{id}/password")
    public org.springframework.http.ResponseEntity<Map<String, String>> password(
            @AuthenticationPrincipal SessionPrincipal actor, @PathVariable @Positive long id) {
        return org.springframework.http.ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore())
                .body(Map.of("password", accounts.password(actor.id(), id)));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal SessionPrincipal actor, @PathVariable @Positive long id) {
        accounts.delete(actor.id(), id);
    }
}
