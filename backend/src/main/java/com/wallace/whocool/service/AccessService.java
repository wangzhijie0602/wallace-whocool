package com.wallace.whocool.service;

import java.util.List;
import java.util.stream.Collectors;
import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.entity.Permission;
import com.wallace.whocool.entity.Role;
import com.wallace.whocool.entity.UserAccount;
import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.mapper.UserMapper;
import com.wallace.whocool.vo.UserView;
import com.wallace.whocool.vo.AccountOwnerView;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class AccessService {
    private final UserMapper users;
    private final AccessMapper access;

    public AccessService(UserMapper users, AccessMapper access) {
        this.users = users;
        this.access = access;
    }

    public UserAccount requireUser(long id) {
        UserAccount user = users.findById(id);
        if (user == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "用户不存在");
        }
        return user;
    }

    public UserView view(UserAccount user) {
        return view(user, null);
    }

    public UserView view(UserAccount user, AccountOwnerView owner) {
        var roles = access.findUserRoles(user.id());
        var permissions = access.findUserPermissionDetails(user.id());
        return new UserView(user.id(), user.username(), user.enabled(), user.createdAt(),
                roles.stream().map(Role::code).toList(), permissions.stream().map(Permission::code).toList(),
                List.of(), roles.stream().anyMatch(role -> role.code().equals("SUPER_ADMIN")),
                roles.stream().collect(Collectors.toMap(Role::code, Role::name)),
                permissions.stream().collect(Collectors.toMap(Permission::code, Permission::name)), owner);
    }
}
