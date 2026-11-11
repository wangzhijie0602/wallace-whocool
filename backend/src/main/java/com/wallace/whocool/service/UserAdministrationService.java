package com.wallace.whocool.service;

import java.util.Set;
import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.dto.CreateUserRequest;
import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.mapper.UserMapper;
import com.wallace.whocool.vo.PageView;
import com.wallace.whocool.vo.UserView;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserAdministrationService {
    private final UserMapper users;
    private final AccessMapper access;
    private final AccessService profiles;
    private final AccountAuthorization authorization;
    private final PasswordEncoder passwords;

    public UserAdministrationService(UserMapper users, AccessMapper access, AccessService profiles,
            AccountAuthorization authorization, PasswordEncoder passwords) {
        this.users = users;
        this.access = access;
        this.profiles = profiles;
        this.authorization = authorization;
        this.passwords = passwords;
    }

    public PageView<UserView> list(int page, int size, String query) {
        String escaped = query.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        String search = "%" + escaped + "%";
        return new PageView<>(users.findPage(search, size, (long) (page - 1) * size).stream()
                .map(profiles::view).toList(), users.count(search), page, size);
    }

    @Transactional
    public UserView create(long actorId, CreateUserRequest request) {
        access.lockAccessChanges();
        authorization.validateRoles(actorId, request.roleIds());
        try {
            var user = users.create(request.email(), request.email(), request.displayName(), passwords.encode(request.password()));
            request.roleIds().forEach(roleId -> access.assignRole(user.id(), roleId));
            return profiles.view(user);
        } catch (DuplicateKeyException error) {
            throw new ApiException(HttpStatus.CONFLICT, "EMAIL_EXISTS", "该邮箱已被使用");
        }
    }

    @Transactional
    public UserView updateRoles(long actorId, long userId, Set<Long> roleIds) {
        access.lockAccessChanges();
        authorization.manage(actorId, profiles.requireUser(userId));
        authorization.validateRoles(actorId, roleIds);
        access.clearUserRoles(userId);
        roleIds.forEach(roleId -> access.assignRole(userId, roleId));
        return profiles.view(profiles.requireUser(userId));
    }

    @Transactional
    public UserView updatePermissions(long actorId, long userId, Set<Long> permissionIds) {
        access.lockAccessChanges();
        authorization.manage(actorId, profiles.requireUser(userId));
        authorization.validatePermissions(actorId, permissionIds);
        access.clearUserPermissions(userId);
        permissionIds.forEach(id -> access.grantUserPermission(userId, id));
        return profiles.view(profiles.requireUser(userId));
    }

    @Transactional
    public UserView updateStatus(long actorId, long userId, boolean enabled) {
        access.lockAccessChanges();
        var user = profiles.requireUser(userId);
        authorization.manage(actorId, user);
        users.setEnabled(userId, enabled);
        users.deleteSessions(user.username());
        return profiles.view(profiles.requireUser(userId));
    }

    @Transactional
    public void resetPassword(long actorId, long userId, String newPassword) {
        access.lockAccessChanges();
        var user = profiles.requireUser(userId);
        authorization.manage(actorId, user);
        users.updatePassword(userId, passwords.encode(newPassword));
        users.deleteSessions(user.username());
    }

    @Transactional
    public void delete(long actorId, long userId) {
        access.lockAccessChanges();
        var user = profiles.requireUser(userId);
        authorization.manage(actorId, user);
        users.deleteSessions(user.username());
        users.delete(userId);
    }
}
