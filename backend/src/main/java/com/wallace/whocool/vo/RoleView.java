package com.wallace.whocool.vo;

import java.util.List;
import com.wallace.whocool.entity.Permission;

/** 角色详情。普通账号管理员只能看到可分配角色的基本信息。 */
public record RoleView(long id, String code, String name, List<Permission> permissions,
                       List<Long> assignableRoleIds, boolean protectedRole, long memberCount,
                       long membersWithoutOtherManagementRoles, List<Long> delegatingRoleIds) {
}
