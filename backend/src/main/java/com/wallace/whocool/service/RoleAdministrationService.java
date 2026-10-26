package com.wallace.whocool.service;

import java.util.List;
import java.util.Set;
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
    private final AccountAuthorization authorization;

    public RoleAdministrationService(AccessMapper access, AccountAuthorization authorization) {
        this.access = access;
        this.authorization = authorization;
    }

    public List<RoleView> list() {
        return access.findRoles().stream().map(this::view).toList();
    }

    public List<Permission> permissions() { return access.findPermissions(); }

    @Transactional
    public RoleView updatePermissions(long actorId, long roleId, Set<Long> permissionIds) {
        access.lockAdminRole();
        authorization.requireAuthority(actorId, "roles:write");
        Role role = access.findRole(roleId);
        if (role == null) throw new ApiException(HttpStatus.NOT_FOUND, "ROLE_NOT_FOUND", "角色不存在");
        if (role.code().equals("ADMIN") || role.code().equals("SUPER_ADMIN")) {
            throw new ApiException(HttpStatus.CONFLICT, "BUILTIN_ADMIN", "内置管理员角色权限不可修改");
        }
        // 所有授权替换共用同一行锁，避免多个管理操作交错写入。
        authorization.validatePermissions(actorId, permissionIds);
        access.clearRolePermissions(roleId);
        permissionIds.forEach(id -> access.grantPermission(roleId, id));
        return view(role);
    }

    private RoleView view(Role role) {
        return new RoleView(role.id(), role.code(), role.name(), role.code().equals("SUPER_ADMIN")
                ? access.findPermissions() : access.findRolePermissions(role.id()));
    }
}
