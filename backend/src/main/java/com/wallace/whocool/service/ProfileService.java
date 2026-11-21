package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.dto.ChangePasswordRequest;
import com.wallace.whocool.dto.UpdateProfileRequest;
import com.wallace.whocool.entity.UserAccount;
import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.mapper.UserMapper;
import com.wallace.whocool.security.SessionPrincipal;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProfileService {
    private final UserMapper users;
    private final AccessMapper access;
    private final AccessService profiles;
    private final PasswordEncoder passwords;

    public ProfileService(UserMapper users, AccessMapper access, AccessService profiles, PasswordEncoder passwords) {
        this.users = users;
        this.access = access;
        this.profiles = profiles;
        this.passwords = passwords;
    }

    /** 保存新用户名并撤销该账号按旧用户名索引的全部会话。 */
    @Transactional
    public void update(SessionPrincipal principal, UpdateProfileRequest request) {
        access.lockAccessChanges();
        var user = verify(principal, request.currentPassword());
        try {
            users.updateUsername(user.id(), request.username());
        } catch (DuplicateKeyException error) {
            throw new ApiException(HttpStatus.CONFLICT, "USERNAME_EXISTS", "该用户名已被使用");
        }
        users.deleteSessions(user.username());
    }

    /** 更新密码哈希及凭据版本，并在同一事务撤销当前账号的全部会话。 */
    @Transactional
    public void changePassword(SessionPrincipal principal, ChangePasswordRequest request) {
        access.lockAccessChanges();
        var user = verify(principal, request.currentPassword());
        users.updatePassword(user.id(), passwords.encode(request.newPassword()));
        users.deleteSessions(user.username());
    }

    private UserAccount verify(SessionPrincipal principal, String currentPassword) {
        // 进入控制器时的会话校验可能早于并发改密，因此持写锁后再次检查版本。
        var user = profiles.requireUser(principal.id());
        if (!user.enabled() || user.credentialVersion() != principal.credentialVersion()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "登录状态已失效，请重新登录");
        }
        if (!passwords.matches(currentPassword, user.passwordHash())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "CURRENT_PASSWORD_INVALID", "当前密码不正确");
        }
        return user;
    }
}
