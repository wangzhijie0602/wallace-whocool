package com.wallace.whocool.service;

import java.util.Set;
import java.util.stream.Collectors;
import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.entity.Role;
import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.mapper.UserMapper;
import com.wallace.whocool.vo.PageView;
import com.wallace.whocool.vo.UserView;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserAdministrationService {
    private final UserMapper users;
    private final AccessMapper access;
    private final AccessService profiles;

    public UserAdministrationService(UserMapper users, AccessMapper access, AccessService profiles) {
        this.users = users;
        this.access = access;
        this.profiles = profiles;
    }

    public PageView<UserView> list(int page, int size, String query) {
        String escaped = query.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        String search = "%" + escaped + "%";
        return new PageView<>(users.findPage(search, size, (long) (page - 1) * size).stream()
                .map(profiles::view).toList(), users.count(search), page, size);
    }

    @Transactional
    public UserView updateRoles(long userId, Set<Long> roleIds) {
        access.lockAdminRole();
        profiles.requireUser(userId);
        Set<Long> knownRoles = access.findRoles().stream().map(Role::id).collect(Collectors.toSet());
        if (!knownRoles.containsAll(roleIds)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "UNKNOWN_ROLE", "包含不存在的角色");
        }
        long adminId = access.findRoleByCode("ADMIN").id();
        if (!roleIds.contains(adminId)) protectLastAdmin(userId);
        access.clearUserRoles(userId);
        roleIds.forEach(roleId -> access.assignRole(userId, roleId));
        return profiles.view(profiles.requireUser(userId));
    }

    @Transactional
    public UserView updateStatus(long userId, boolean enabled) {
        access.lockAdminRole();
        profiles.requireUser(userId);
        if (!enabled) protectLastAdmin(userId);
        users.setEnabled(userId, enabled);
        if (!enabled) users.deleteSessions(profiles.requireUser(userId).username());
        return profiles.view(profiles.requireUser(userId));
    }

    private void protectLastAdmin(long userId) {
        boolean isAdmin = access.findUserRoles(userId).stream().anyMatch(role -> role.code().equals("ADMIN"));
        if (isAdmin && users.countOtherEnabledAdmins(userId) == 0) {
            throw new ApiException(HttpStatus.CONFLICT, "LAST_ADMIN", "必须保留至少一位启用的管理员");
        }
    }
}
