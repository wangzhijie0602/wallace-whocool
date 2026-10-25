package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.dto.RegisterRequest;
import com.wallace.whocool.entity.UserAccount;
import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.mapper.UserMapper;
import com.wallace.whocool.vo.UserView;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RegistrationService {
    private final UserMapper users;
    private final AccessMapper access;
    private final AccessService profiles;
    private final PasswordEncoder passwords;

    public RegistrationService(UserMapper users, AccessMapper access, AccessService profiles,
                               PasswordEncoder passwords) {
        this.users = users;
        this.access = access;
        this.profiles = profiles;
        this.passwords = passwords;
    }

    @Transactional
    public UserView register(RegisterRequest request) {
        UserAccount account;
        try {
            account = users.create(request.email(), request.email(), request.displayName(), passwords.encode(request.password()));
        } catch (DuplicateKeyException error) {
            // The database constraint also covers simultaneous registration requests.
            throw new ApiException(HttpStatus.CONFLICT, "EMAIL_EXISTS", "该邮箱已注册");
        }
        access.assignRole(account.id(), access.findRoleByCode("USER").id());
        return profiles.view(account);
    }
}
