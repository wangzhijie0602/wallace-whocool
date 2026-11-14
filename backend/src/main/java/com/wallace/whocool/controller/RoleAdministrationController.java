package com.wallace.whocool.controller;

import java.util.List;
import com.wallace.whocool.dto.SaveRoleRequest;
import com.wallace.whocool.dto.UpdateRolePermissionsRequest;
import com.wallace.whocool.security.SessionPrincipal;
import com.wallace.whocool.entity.Permission;
import com.wallace.whocool.service.RoleAdministrationService;
import com.wallace.whocool.vo.RoleView;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.ResponseStatus;

@RestController
@RequestMapping("/admin")
public class RoleAdministrationController {
    private final RoleAdministrationService roles;
    public RoleAdministrationController(RoleAdministrationService roles) {
        this.roles = roles;
    }

    @GetMapping("/roles")
    @PreAuthorize("hasAuthority('roles:read') or hasAuthority('users:manage')")
    public List<RoleView> list(@AuthenticationPrincipal SessionPrincipal actor) { return roles.list(actor.id()); }

    @GetMapping("/permissions")
    @PreAuthorize("hasAuthority('roles:write')")
    public List<Permission> permissions(@AuthenticationPrincipal SessionPrincipal actor) { return roles.permissions(actor.id()); }

    @PostMapping("/roles")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('roles:create')")
    public RoleView create(@AuthenticationPrincipal SessionPrincipal actor, @Valid @RequestBody SaveRoleRequest request) {
        return roles.create(actor.id(), request);
    }

    @PutMapping("/roles/{id}")
    @PreAuthorize("hasAuthority('roles:write')")
    public RoleView update(@AuthenticationPrincipal SessionPrincipal actor, @PathVariable long id,
                           @Valid @RequestBody SaveRoleRequest request) {
        return roles.update(actor.id(), id, request);
    }

    @DeleteMapping("/roles/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('roles:delete')")
    public void delete(@AuthenticationPrincipal SessionPrincipal actor, @PathVariable long id) {
        roles.delete(actor.id(), id);
    }

    @PutMapping("/roles/{id}/permissions")
    @PreAuthorize("hasAuthority('roles:write')")
    public RoleView updatePermissions(@AuthenticationPrincipal SessionPrincipal actor, @PathVariable long id,
                                     @Valid @RequestBody UpdateRolePermissionsRequest request) {
        return roles.updatePermissions(actor.id(), id, request.permissionIds());
    }
}
