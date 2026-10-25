package com.wallace.whocool.service;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.entity.Permission;
import com.wallace.whocool.entity.Role;
import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.vo.RoleView;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RoleAdministrationService {
    private final AccessMapper access;

    public RoleAdministrationService(AccessMapper access) { this.access = access; }

    public List<RoleView> list() {
        return access.findRoles().stream().map(this::view).toList();
    }

    public List<Permission> permissions() { return access.findPermissions(); }

    @Transactional
    public RoleView updatePermissions(long roleId, Set<Long> permissionIds) {
        Role role = access.findRole(roleId);
        if (role == null) throw new ApiException(HttpStatus.NOT_FOUND, "ROLE_NOT_FOUND", "角色不存在");
        if (role.code().equals("ADMIN")) {
            throw new ApiException(HttpStatus.CONFLICT, "BUILTIN_ADMIN", "内置管理员权限不可修改");
        }
        Set<Long> known = access.findPermissions().stream().map(Permission::id).collect(Collectors.toSet());
        if (!known.containsAll(permissionIds)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "UNKNOWN_PERMISSION", "包含不存在的权限");
        }
        // Use the same row lock for all grant replacements to avoid interleaving writes.
        access.lockAdminRole();
        access.clearRolePermissions(roleId);
        permissionIds.forEach(id -> access.grantPermission(roleId, id));
        return view(role);
    }

    private RoleView view(Role role) {
        return new RoleView(role.id(), role.code(), role.name(), access.findRolePermissions(role.id()));
    }
}
