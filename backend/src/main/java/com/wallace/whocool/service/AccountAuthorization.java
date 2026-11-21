package com.wallace.whocool.service;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.entity.Permission;
import com.wallace.whocool.entity.Role;
import com.wallace.whocool.entity.UserAccount;
import com.wallace.whocool.mapper.AccessMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** 管理范围和角色分配在服务端统一判断，写入前先取得管理写锁。 */
@Service
public class AccountAuthorization {
    public static final String USER_MANAGEMENT = "users:manage";
    private static final Set<String> SYSTEM_PERMISSIONS = Set.of(
            "users:write", "roles:read", "roles:create", "roles:write", "roles:delete",
            "users:read", "users:create", "users:status", "users:password", "users:delete", "roles:assign");
    private final AccessService profiles;
    private final AccessMapper access;

    public AccountAuthorization(AccessService profiles, AccessMapper access) {
        this.profiles = profiles;
        this.access = access;
    }

    public UserAccount requireAuthority(long actorId, String permission) {
        UserAccount actor = profiles.requireUser(actorId);
        if (!actor.enabled() || !access.findUserPermissions(actorId).contains(permission)) {
            throw forbidden();
        }
        return actor;
    }

    public void requireSuperAdmin(long actorId) {
        if (!profiles.requireUser(actorId).enabled() || !access.isSuperAdmin(actorId)) {
            throw forbidden();
        }
    }

    public void manage(long actorId, UserAccount target) {
        requireAuthority(actorId, USER_MANAGEMENT);
        boolean superAdmin = access.isSuperAdmin(actorId);
        if (!superAdmin && !Objects.equals(target.createdByUserId(), actorId)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "用户不存在");
        }
        if (!superAdmin && access.isProtectedAccount(target.id())) {
            throw forbidden();
        }
        if (access.isSuperAdmin(target.id())) {
            throw new ApiException(HttpStatus.CONFLICT, "PROTECTED_SUPER_ADMIN", "内置超级管理员不可删除、封禁、重置密码或更改授权，请通过个人主页维护资料和密码");
        }
    }

    public void validateRoles(long actorId, Set<Long> ids) {
        if (ids.isEmpty()) return;
        requireAuthority(actorId, USER_MANAGEMENT);
        var known = access.findRoles();
        if (!known.stream().map(Role::id).collect(Collectors.toSet()).containsAll(ids)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "UNKNOWN_ROLE", "包含不存在的角色");
        }
        if (known.stream().anyMatch(role -> ids.contains(role.id()) && role.code().equals("SUPER_ADMIN"))) {
            throw new ApiException(HttpStatus.CONFLICT, "RESERVED_ROLE", "超级管理员角色仅属于内置超级管理员账号");
        }
        if (!access.isSuperAdmin(actorId)
                && !Set.copyOf(access.findAssignableRoleIds(actorId)).containsAll(ids)) {
            throw forbidden();
        }
    }

    public void validatePermissions(Set<Long> ids) {
        var known = access.findPermissions();
        if (!known.stream().map(Permission::id).collect(Collectors.toSet()).containsAll(ids)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "UNKNOWN_PERMISSION", "包含不存在的权限");
        }
        if (known.stream().anyMatch(p -> ids.contains(p.id()) && SYSTEM_PERMISSIONS.contains(p.code()))) {
            throw forbidden();
        }
    }

    public List<Permission> configurablePermissions() {
        return access.findPermissions().stream().filter(p -> !SYSTEM_PERMISSIONS.contains(p.code())).toList();
    }

    private ApiException forbidden() {
        return new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "没有执行此操作的权限，或超出了可管理的账号与授权范围");
    }
}
