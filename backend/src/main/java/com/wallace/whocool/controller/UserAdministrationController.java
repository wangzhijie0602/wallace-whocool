package com.wallace.whocool.controller;

import com.wallace.whocool.common.ValidationLimits;
import com.wallace.whocool.dto.UpdateUserRolesRequest;
import com.wallace.whocool.dto.UpdateUserStatusRequest;
import com.wallace.whocool.service.UserAdministrationService;
import com.wallace.whocool.vo.PageView;
import com.wallace.whocool.vo.UserView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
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
    public UserView updateRoles(@PathVariable long id, @Valid @RequestBody UpdateUserRolesRequest request) {
        return users.updateRoles(id, request.roleIds());
    }

    @PatchMapping("/{id}/status")
    @PreAuthorize("hasAuthority('users:write')")
    public UserView updateStatus(@PathVariable long id, @Valid @RequestBody UpdateUserStatusRequest request) {
        return users.updateStatus(id, request.enabled());
    }
}
