package com.wallace.whocool.service;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.dto.CreateUserRequest;
import com.wallace.whocool.entity.Role;
import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.mapper.UserMapper;
import com.wallace.whocool.vo.AccountOwnerView;
import com.wallace.whocool.vo.PageView;
import com.wallace.whocool.vo.UserView;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import static com.wallace.whocool.service.AccountAuthorization.USER_MANAGEMENT;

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

    /** 使用同一个数据库快照读取授权范围、当前页和总数。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageView<UserView> list(long actorId, int page, int size, String query) {
        authorization.requireAuthority(actorId, USER_MANAGEMENT);
        boolean superAdmin = access.isSuperAdmin(actorId);
        String escaped = query.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        String search = "%" + escaped + "%";
        return new PageView<>(users.findPage(search, size, (long) (page - 1) * size, actorId, superAdmin).stream()
                .map(user -> profiles.view(user, superAdmin && user.createdByUserId() != null
                        ? users.findOwner(user.createdByUserId()) : null))
                .toList(), users.count(search, actorId, superAdmin), page, size);
    }

    public List<AccountOwnerView> eligibleOwners(long actorId) {
        authorization.requireSuperAdmin(actorId);
        return users.findEligibleOwners();
    }

    @Transactional
    public void updateOwner(long actorId, long userId, long ownerId) {
        access.lockAccessChanges();
        authorization.requireSuperAdmin(actorId);
        profiles.requireUser(userId);
        if (access.isProtectedAccount(userId)) {
            throw new ApiException(HttpStatus.CONFLICT, "PROTECTED_ACCOUNT", "只能修改普通账号的归属");
        }
        var owner = users.findById(ownerId);
        if (owner == null || !owner.enabled() || !access.isProtectedAccount(ownerId)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ACCOUNT_OWNER", "请选择启用的管理员账号");
        }
        users.updateOwner(userId, ownerId);
    }

    @Transactional
    public UserView create(long actorId, CreateUserRequest request) {
        access.lockAccessChanges();
        authorization.requireAuthority(actorId, USER_MANAGEMENT);
        authorization.validateRoles(actorId, request.roleIds());
        try {
            var user = users.create(request.username(), passwords.encode(request.password()), actorId);
            request.roleIds().forEach(roleId -> access.assignRole(user.id(), roleId));
            return profiles.view(user);
        } catch (DuplicateKeyException error) {
            throw new ApiException(HttpStatus.CONFLICT, "USERNAME_EXISTS", "该用户名已被使用");
        }
    }

    @Transactional
    public UserView updateRoles(long actorId, long userId, Set<Long> roleIds) {
        access.lockAccessChanges();
        authorization.manage(actorId, profiles.requireUser(userId));
        var before = access.findUserRoles(userId).stream().map(Role::id).collect(Collectors.toSet());
        var added = new HashSet<>(roleIds);
        added.removeAll(before);
        authorization.validateRoles(actorId, added);
        var updated = new HashSet<>(roleIds);
        // 部分角色对普通管理员只读，前端提交的可编辑清单可能省略这些角色。
        if (!access.isSuperAdmin(actorId)) {
            var assignable = Set.copyOf(access.findAssignableRoleIds(actorId));
            before.stream().filter(id -> !assignable.contains(id)).forEach(updated::add);
        }
        if (before.equals(updated)) return profiles.view(profiles.requireUser(userId));
        access.clearUserRoles(userId);
        updated.forEach(roleId -> access.assignRole(userId, roleId));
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
