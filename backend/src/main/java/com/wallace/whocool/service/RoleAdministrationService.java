package com.wallace.whocool.service;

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
import static com.wallace.whocool.service.AccountAuthorization.USER_MANAGEMENT;

@Service
public class RoleAdministrationService {
    private final AccessMapper access;
    private final AccountAuthorization authorization;
    public RoleAdministrationService(AccessMapper access, AccountAuthorization authorization) {
        this.access = access;
        this.authorization = authorization;
    }

    /** 超级管理员可查看所有角色详情，其他管理员只看到可分配角色的基本信息。 */
    public List<RoleView> list(long actorId) {
        authorization.requireAuthority(actorId, USER_MANAGEMENT);
        if (access.isSuperAdmin(actorId)) {
            return access.findRoles().stream().map(this::view).toList();
        }
        var assignable = Set.copyOf(access.findAssignableRoleIds(actorId));
        return access.findRoles().stream().filter(role -> assignable.contains(role.id()))
                .map(role -> new RoleView(role.id(), role.code(), role.name(), List.of(), List.of(), false, 0, 0, List.of()))
                .toList();
    }

    public List<Permission> permissions(long actorId) {
        authorization.requireSuperAdmin(actorId);
        return authorization.configurablePermissions();
    }

    @Transactional
    public RoleView create(long actorId, SaveRoleRequest request) {
        access.lockAccessChanges();
        authorization.requireSuperAdmin(actorId);
        authorization.validatePermissions(request.permissionIds());
        Role role;
        try {
            String code = "CUSTOM_" + UUID.randomUUID().toString().replace("-", "");
            role = access.createRole(code, request.name());
        } catch (DuplicateKeyException error) {
            throw duplicateName();
        }
        request.permissionIds().forEach(id -> access.grantPermission(role.id(), id));
        updateDelegations(role.id(), request.assignableRoleIds());
        return view(role);
    }

    @Transactional
    public RoleView update(long actorId, long roleId, SaveRoleRequest request) {
        Role role = lockEditableRole(actorId, roleId);
        replacePermissions(role, request.permissionIds());
        updateDelegations(roleId, request.assignableRoleIds());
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
        authorization.requireSuperAdmin(actorId);
        Role role = requireRole(roleId);
        if (role.code().equals("SUPER_ADMIN")) {
            throw new ApiException(HttpStatus.CONFLICT, "BUILTIN_ROLE", "超级管理员角色无法删除");
        }
        if (access.roleInUse(roleId)) {
            throw new ApiException(HttpStatus.CONFLICT, "ROLE_IN_USE", "仍有用户使用这个角色，请先在用户管理中调整这些用户的角色");
        }
        access.deleteRole(roleId);
    }

    @Transactional
    public RoleView updatePermissions(long actorId, long roleId, Set<Long> permissionIds) {
        Role role = lockEditableRole(actorId, roleId);
        replacePermissions(role, permissionIds);
        updateDelegations(roleId, null);
        return view(role);
    }

    private Role lockEditableRole(long actorId, long roleId) {
        access.lockAccessChanges();
        authorization.requireSuperAdmin(actorId);
        Role role = requireRole(roleId);
        if (role.code().equals("SUPER_ADMIN")) {
            throw new ApiException(HttpStatus.CONFLICT, "BUILTIN_ADMIN", "超级管理员始终拥有全部权限");
        }
        return role;
    }

    private void replacePermissions(Role role, Set<Long> permissionIds) {
        authorization.validatePermissions(permissionIds);
        access.clearRolePermissions(role.id());
        permissionIds.forEach(id -> access.grantPermission(role.id(), id));
    }

    /**
     * 调整可分配角色。角色获得管理权限后，从其他管理员的可分配清单移除。
     *
     * @param roleId 被修改的角色
     * @param requested 新清单。为 null 时保留原清单，失去管理权限时仍清除清单
     */
    private void updateDelegations(long roleId, Set<Long> requested) {
        var protectedIds = Set.copyOf(access.findProtectedRoleIds());
        if (protectedIds.contains(roleId)) access.removeDelegatedRole(roleId);
        boolean canAssign = access.findRolePermissions(roleId).stream().anyMatch(p -> p.code().equals(USER_MANAGEMENT));
        if (requested != null && !requested.isEmpty() && (!canAssign || requested.stream().anyMatch(protectedIds::contains)
                || !access.findRoles().stream().map(Role::id).collect(Collectors.toSet()).containsAll(requested))) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ROLE_DELEGATION", "可分配清单只接受普通角色，且账号管理员角色需拥有用户管理权限");
        }
        if (!canAssign || requested != null) access.clearRoleDelegations(roleId);
        if (canAssign && requested != null) requested.forEach(id -> access.allowRoleAssignment(roleId, id));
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
                ? authorization.configurablePermissions() : access.findRolePermissions(role.id()), access.findRoleDelegations(role.id()),
                access.findProtectedRoleIds().contains(role.id()), access.countRoleMembers(role.id()),
                access.countMembersWithoutOtherManagementRoles(role.id()), access.findDelegatingRoleIds(role.id()));
    }
}
