package com.wallace.whocool.controller;

import com.wallace.whocool.common.ValidationLimits;
import com.wallace.whocool.dto.UpdateUserRolesRequest;
import com.wallace.whocool.dto.UpdateUserStatusRequest;
import com.wallace.whocool.dto.CreateUserRequest;
import com.wallace.whocool.dto.ResetPasswordRequest;
import com.wallace.whocool.dto.UpdateUserPermissionsRequest;
import com.wallace.whocool.security.SessionPrincipal;
import com.wallace.whocool.service.UserAdministrationService;
import com.wallace.whocool.vo.PageView;
import com.wallace.whocool.vo.UserView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/admin/users")
public class UserAdministrationController {
    private final UserAdministrationService users;

    public UserAdministrationController(UserAdministrationService users) { this.users = users; }

    @GetMapping
    @PreAuthorize("hasAuthority('users:read')")
    public PageView<UserView> list(
            @RequestParam(defaultValue = "" + ValidationLimits.PAGE_DEFAULT) @Min(ValidationLimits.PAGE_MIN) int page,
            @RequestParam(defaultValue = "" + ValidationLimits.PAGE_SIZE_DEFAULT)
            @Min(ValidationLimits.PAGE_SIZE_MIN) @Max(ValidationLimits.PAGE_SIZE_MAX) int size,
            @RequestParam(defaultValue = "") @Size(max = ValidationLimits.SEARCH_QUERY_MAX_LENGTH) String query) {
        return users.list(page, size, query);
    }

    @PutMapping("/{id}/roles")
    @PreAuthorize("hasAuthority('users:write')")
    public UserView updateRoles(@AuthenticationPrincipal SessionPrincipal actor, @PathVariable long id,
            @Valid @RequestBody UpdateUserRolesRequest request) {
        return users.updateRoles(actor.id(), id, request.roleIds());
    }

    @PatchMapping("/{id}/status")
    @PreAuthorize("hasAuthority('users:write')")
    public UserView updateStatus(@AuthenticationPrincipal SessionPrincipal actor, @PathVariable long id,
            @Valid @RequestBody UpdateUserStatusRequest request) {
        return users.updateStatus(actor.id(), id, request.enabled());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('users:write')")
    public UserView create(@AuthenticationPrincipal SessionPrincipal actor, @Valid @RequestBody CreateUserRequest request) {
        return users.create(actor.id(), request);
    }

    @PutMapping("/{id}/permissions")
    @PreAuthorize("hasAuthority('users:write')")
    public UserView permissions(@AuthenticationPrincipal SessionPrincipal actor, @PathVariable long id,
            @Valid @RequestBody UpdateUserPermissionsRequest request) {
        return users.updatePermissions(actor.id(), id, request.permissionIds());
    }

    @PutMapping("/{id}/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('users:write')")
    public void resetPassword(@AuthenticationPrincipal SessionPrincipal actor, @PathVariable long id,
            @Valid @RequestBody ResetPasswordRequest request) {
        users.resetPassword(actor.id(), id, request.newPassword());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('users:write')")
    public void delete(@AuthenticationPrincipal SessionPrincipal actor, @PathVariable long id) {
        users.delete(actor.id(), id);
    }
}
