package com.wallace.whocool.service;

import com.wallace.whocool.common.AccountPolicy;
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

    @Transactional
    public void update(SessionPrincipal principal, UpdateProfileRequest request) {
        access.lockAdminRole();
        var user = verify(principal, request.currentPassword());
        // 邮箱账号继续以新邮箱登录；内置及历史用户名账号保留原登录名。
        String username = !AccountPolicy.isSuper(user) && user.username().equals(user.email())
                ? request.email() : user.username();
        try {
            users.updateProfile(user.id(), request.email(), username, request.displayName());
        } catch (DuplicateKeyException error) {
            throw new ApiException(HttpStatus.CONFLICT, "EMAIL_EXISTS", "该邮箱已被使用");
        }
        users.deleteSessions(user.username());
    }

    @Transactional
    public void changePassword(SessionPrincipal principal, ChangePasswordRequest request) {
        access.lockAdminRole();
        var user = verify(principal, request.currentPassword());
        users.updatePassword(user.id(), passwords.encode(request.newPassword()));
        users.deleteSessions(user.username());
    }

    private UserAccount verify(SessionPrincipal principal, String currentPassword) {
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
