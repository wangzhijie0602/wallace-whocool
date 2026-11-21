package com.wallace.whocool.controller;

import com.wallace.whocool.common.ValidationLimits;
import com.wallace.whocool.dto.SaveManyibaoAccountRequest;
import com.wallace.whocool.security.SessionPrincipal;
import com.wallace.whocool.service.ManyibaoAccountService;
import com.wallace.whocool.vo.ManyibaoAccountView;
import com.wallace.whocool.vo.PageView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 所属用户只从会话取得；超级管理员同样只能操作自己的满意堡账号。 */
@RestController
@RequestMapping("/manyibao-accounts")
public class ManyibaoAccountController {
    private final ManyibaoAccountService accounts;
    public ManyibaoAccountController(ManyibaoAccountService accounts) {
        this.accounts = accounts;
    }

    @GetMapping
    public PageView<ManyibaoAccountView> list(@AuthenticationPrincipal SessionPrincipal actor,
            @RequestParam(defaultValue = "" + ValidationLimits.PAGE_DEFAULT) @Min(ValidationLimits.PAGE_MIN) int page,
            @RequestParam(defaultValue = "" + ValidationLimits.PAGE_SIZE_DEFAULT)
            @Min(ValidationLimits.PAGE_SIZE_MIN) @Max(ValidationLimits.PAGE_SIZE_MAX) int size,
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

    /** 主动查看密码走受 CSRF 保护的 POST，且响应不允许浏览器或代理缓存。 */
    @PostMapping("/{id}/password")
    public ResponseEntity<PasswordView> password(
            @AuthenticationPrincipal SessionPrincipal actor, @PathVariable @Positive long id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new PasswordView(accounts.password(actor.id(), id)));
    }

    public record PasswordView(String password) {
        @Override
        public String toString() {
            return "PasswordView[REDACTED]";
        }
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal SessionPrincipal actor, @PathVariable @Positive long id) {
        accounts.delete(actor.id(), id);
    }
}
