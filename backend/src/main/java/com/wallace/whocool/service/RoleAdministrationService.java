package com.wallace.whocool.service;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.dto.SaveRoleRequest;
import com.wallace.whocool.entity.Permission;
import com.wallace.whocool.entity.Role;
import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.vo.RoleView;
import org.springframework.dao.DuplicateKeyException;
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
    public RoleView create(long actorId, SaveRoleRequest request) {
        access.lockAccessChanges();
        authorization.requireAuthority(actorId, "roles:create");
        authorization.validatePermissions(actorId, request.permissionIds());
        Role role;
        try {
            String code = "CUSTOM_" + UUID.randomUUID().toString().replace("-", "");
            role = access.createRole(code, request.name());
        } catch (DuplicateKeyException error) {
            throw duplicateName();
        }
        request.permissionIds().forEach(id -> access.grantPermission(role.id(), id));
        return view(role);
    }

    @Transactional
    public RoleView update(long actorId, long roleId, SaveRoleRequest request) {
        Role role = lockEditableRole(actorId, roleId);
        replacePermissions(actorId, role, request.permissionIds());
        try {
            access.renameRole(roleId, request.name());
        } catch (DuplicateKeyException error) {
            throw duplicateName();
        }
        return view(new Role(roleId, role.code(), request.name()));
    }

    @Transactional
    public void delete(long actorId, long roleId) {
        access.lockAccessChanges();
        authorization.requireAuthority(actorId, "roles:delete");
        Role role = requireRole(roleId);
        if (role.code().equals("SUPER_ADMIN")) {
            throw new ApiException(HttpStatus.CONFLICT, "BUILTIN_ROLE", "超级管理员角色无法删除");
        }
        authorization.validatePermissions(actorId, access.findRolePermissions(roleId).stream()
                .map(Permission::id).collect(Collectors.toSet()));
        if (access.roleInUse(roleId)) {
            throw new ApiException(HttpStatus.CONFLICT, "ROLE_IN_USE", "仍有用户使用这个角色，请先在用户管理中调整这些用户的角色");
        }
        access.deleteRole(roleId);
    }

    @Transactional
    public RoleView updatePermissions(long actorId, long roleId, Set<Long> permissionIds) {
        Role role = lockEditableRole(actorId, roleId);
        replacePermissions(actorId, role, permissionIds);
        return view(role);
    }

    private Role lockEditableRole(long actorId, long roleId) {
        access.lockAccessChanges();
        authorization.requireAuthority(actorId, "roles:write");
        Role role = requireRole(roleId);
        if (role.code().equals("SUPER_ADMIN")) {
            throw new ApiException(HttpStatus.CONFLICT, "BUILTIN_ADMIN", "超级管理员始终拥有全部权限");
        }
        return role;
    }

    private void replacePermissions(long actorId, Role role, Set<Long> permissionIds) {
        var changes = new HashSet<>(permissionIds);
        for (Permission permission : access.findRolePermissions(role.id())) {
            if (!changes.remove(permission.id())) changes.add(permission.id());
        }
        authorization.validatePermissions(actorId, changes);
        access.clearRolePermissions(role.id());
        permissionIds.forEach(id -> access.grantPermission(role.id(), id));
    }

    private Role requireRole(long id) {
        Role role = access.findRole(id);
        if (role == null) throw new ApiException(HttpStatus.NOT_FOUND, "ROLE_NOT_FOUND", "角色不存在");
        return role;
    }

    private ApiException duplicateName() {
        return new ApiException(HttpStatus.CONFLICT, "ROLE_NAME_EXISTS", "该角色名称已被使用");
    }

    private RoleView view(Role role) {
        return new RoleView(role.id(), role.code(), role.name(), role.code().equals("SUPER_ADMIN")
                ? access.findPermissions() : access.findRolePermissions(role.id()));
    }
}
