package com.wallace.whocool;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.config.AdminBootstrap;
import com.wallace.whocool.dto.ChangePasswordRequest;
import com.wallace.whocool.dto.UpdateProfileRequest;
import com.wallace.whocool.entity.Permission;
import com.wallace.whocool.entity.Role;
import com.wallace.whocool.entity.UserAccount;
import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.mapper.UserMapper;
import com.wallace.whocool.security.CurrentUserFilter;
import com.wallace.whocool.security.SessionPrincipal;
import com.wallace.whocool.service.AccessService;
import com.wallace.whocool.service.AccountAuthorization;
import com.wallace.whocool.service.ProfileService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 无需数据库的边界验证；真实 SQL、迁移和会话持久化仍由隔离集成测试覆盖。 */
class UserModulePolicyTests {
    private final UserMapper users = mock(UserMapper.class);
    private final AccessMapper access = mock(AccessMapper.class);
    private final PasswordEncoder passwords = mock(PasswordEncoder.class);
    private final AccessService profiles = new AccessService(users, access);
    private final AccountAuthorization authorization = new AccountAuthorization(profiles, access);
    private final ProfileService profile = new ProfileService(users, access, profiles, passwords);
    private final UserAccount owner = account(1, "admin", 0);
    private final UserAccount manager = account(2, "manager@example.com", 0);
    private final UserAccount member = account(3, "member@example.com", 0);

    @AfterEach
    void clearContext() { SecurityContextHolder.clearContext(); }

    @Test
    void noManagerIncludingOwnerCanUseAdministrativeEndpointsToAlterTheBuiltInOwner() {
        when(users.findById(1)).thenReturn(owner);
        when(access.findUserPermissions(1)).thenReturn(List.of("users:write"));
        assertThatThrownBy(() -> authorization.manage(1, owner))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo("PROTECTED_SUPER_ADMIN"));
    }

    @Test
    void normalAdministratorCannotManageAnAdministratorButCanManageMembers() {
        when(users.findById(2)).thenReturn(manager);
        when(access.findUserPermissions(2)).thenReturn(List.of("users:write"));
        when(access.findUserRoles(2)).thenReturn(List.of(new Role(10, "ADMIN", "管理员")));
        when(access.findUserRoles(3)).thenReturn(List.of(new Role(20, "USER", "普通用户")));
        assertThatThrownBy(() -> authorization.manage(2, manager)).isInstanceOf(ApiException.class);
        authorization.manage(2, member);
    }

    @Test
    void onlyOwnerCanGrantAdminAndNoOneCanGrantSuperAdmin() {
        when(users.findById(1)).thenReturn(owner);
        when(users.findById(2)).thenReturn(manager);
        when(access.findUserPermissions(anyLong())).thenReturn(List.of("users:write"));
        when(access.findRoles()).thenReturn(List.of(new Role(10, "ADMIN", "管理员"), new Role(20, "USER", "普通用户"), new Role(30, "SUPER_ADMIN", "超级管理员")));
        assertThatThrownBy(() -> authorization.validateRoles(2, Set.of(10L))).isInstanceOf(ApiException.class);
        authorization.validateRoles(1, Set.of(10L));
        assertThatThrownBy(() -> authorization.validateRoles(1, Set.of(30L)))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo("RESERVED_ROLE"));
        assertThatThrownBy(() -> authorization.validateRoles(1, Set.of(999L)))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo("UNKNOWN_ROLE"));
    }

    @Test
    void delegatedManagerCannotGrantPermissionsTheyDoNotHold() {
        when(access.findPermissions()).thenReturn(List.of(new Permission(1, "users:write", "管理用户"), new Permission(2, "roles:write", "管理权限")));
        when(access.findUserPermissions(3)).thenReturn(List.of("users:write"));
        assertThatThrownBy(() -> authorization.validatePermissions(3, Set.of(2L))).isInstanceOf(ApiException.class);
        authorization.validatePermissions(3, Set.of(1L));
        authorization.validatePermissions(3, Set.of());
    }

    @Test
    void wrongCurrentPasswordDoesNotWriteProfileOrPasswordOrRemoveSessions() {
        when(users.findById(3)).thenReturn(member);
        when(passwords.matches("incorrect", member.passwordHash())).thenReturn(false);
        var principal = new SessionPrincipal(3, member.username(), 0);
        assertThatThrownBy(() -> profile.update(principal, new UpdateProfileRequest("new@example.com", "新姓名", "incorrect"))).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> profile.changePassword(principal, new ChangePasswordRequest("incorrect", "New-password-42!"))).isInstanceOf(ApiException.class);
        verify(users, never()).updateProfile(anyLong(), anyString(), anyString(), anyString());
        verify(users, never()).updatePassword(anyLong(), anyString());
        verify(users, never()).deleteSessions(anyString());
    }

    @Test
    void superAdminProfileUpdateAlwaysPreservesTheReservedLoginName() {
        when(users.findById(1)).thenReturn(owner);
        when(passwords.matches("correct", owner.passwordHash())).thenReturn(true);
        profile.update(new SessionPrincipal(1, "admin", 0), new UpdateProfileRequest(" OWNER@Example.com ", " 超级管理员 ", "correct"));
        verify(users).updateProfile(1, "owner@example.com", "admin", "超级管理员");
        verify(users).deleteSessions("admin");
    }

    @Test
    void changedCredentialVersionBlocksAnAlreadyStartedProfileWrite() {
        when(users.findById(3)).thenReturn(account(3, member.username(), 1));
        assertThatThrownBy(() -> profile.changePassword(new SessionPrincipal(3, member.username(), 0), new ChangePasswordRequest("correct", "New-password-42!")))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo("UNAUTHENTICATED"));
        verify(users, never()).updatePassword(anyLong(), anyString());
    }

    @Test
    void staleSessionIsInvalidatedBeforeItCanReachAnAuthenticatedEndpoint() throws Exception {
        when(users.findById(3)).thenReturn(account(3, member.username(), 1));
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                new SessionPrincipal(3, member.username(), 0), null, List.of()));
        var request = new MockHttpServletRequest();
        var session = request.getSession();
        new CurrentUserFilter(users, access).doFilter(request, new MockHttpServletResponse(), (req, res) ->
                assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull());
        assertThat(((org.springframework.mock.web.MockHttpSession) session).isInvalid()).isTrue();
    }

    @Test
    void freshInstallRequiresAnExplicitPasswordAndFixedAdminUsername() {
        var transactions = mock(TransactionTemplate.class);
        assertThatThrownBy(() -> new AdminBootstrap(users, access, passwords, transactions, "admin", "", "admin")
                .run(new DefaultApplicationArguments())).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new AdminBootstrap(users, access, passwords, transactions, "other_admin", "Initial-password-42!", "admin")
                .run(new DefaultApplicationArguments())).isInstanceOf(IllegalStateException.class);
        verify(users, never()).create(anyString(), any(), anyString(), anyString());
    }

    private UserAccount account(long id, String name, long version) {
        return new UserAccount(id, name, name.contains("@") ? name : null, "测试用户", "encoded-password", true, OffsetDateTime.now(), version);
    }
}
