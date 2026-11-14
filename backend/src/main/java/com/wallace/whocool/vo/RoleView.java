package com.wallace.whocool.vo;

import java.util.List;
import com.wallace.whocool.entity.Permission;

public record RoleView(long id, String code, String name, List<Permission> permissions,
                       List<Long> assignableRoleIds, boolean protectedRole, long memberCount,
                       long membersWithoutOtherManagementRoles, List<Long> delegatingRoleIds) {
}
