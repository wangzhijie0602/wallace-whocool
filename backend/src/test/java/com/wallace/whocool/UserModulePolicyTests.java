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
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 无需数据库的边界验证；真实 SQL、迁移和会话持久化仍由隔离集成测试覆盖。 */
@ExtendWith(OutputCaptureExtension.class)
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
        when(access.isSuperAdmin(1)).thenReturn(true);
        when(access.findUserPermissions(1)).thenReturn(List.of("users:write"));
        assertThatThrownBy(() -> authorization.manage(1, owner))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo("PROTECTED_SUPER_ADMIN"));
    }

    @Test
    void administratorCanManageAccountsWithinTheirPermissionScope() {
        when(users.findById(2)).thenReturn(manager);
        when(access.findUserPermissions(2)).thenReturn(List.of("users:write"));
        authorization.manage(2, manager);
        authorization.manage(2, member);
        when(access.findUserPermissions(3)).thenReturn(List.of("catalog:manage"));
        assertThatThrownBy(() -> authorization.manage(2, member)).isInstanceOf(ApiException.class);
    }

    @Test
    void seededAdministratorRoleUsesTheSameGrantRulesAsOtherRoles() {
        when(users.findById(1)).thenReturn(owner);
        when(access.isSuperAdmin(1)).thenReturn(true);
        when(users.findById(2)).thenReturn(manager);
        when(access.findUserPermissions(anyLong())).thenReturn(List.of("users:write"));
        when(access.findRoles()).thenReturn(List.of(new Role(10, "ADMIN", "管理员"), new Role(20, "USER", "普通用户"), new Role(30, "SUPER_ADMIN", "超级管理员")));
        when(access.findRolePermissions(10)).thenReturn(List.of(new Permission(1, "roles:write", "修改角色")));
        assertThatThrownBy(() -> authorization.validateRoles(2, Set.of(10L))).isInstanceOf(ApiException.class);
        when(access.findUserPermissions(2)).thenReturn(List.of("users:write", "roles:write"));
        authorization.validateRoles(2, Set.of(10L));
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
        assertThatThrownBy(() -> profile.update(principal, new UpdateProfileRequest("new@example.com", "新姓名", "incorrect", null))).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> profile.changePassword(principal, new ChangePasswordRequest("incorrect", "New-password-42!"))).isInstanceOf(ApiException.class);
        verify(users, never()).updateProfile(anyLong(), anyString(), anyString(), anyString());
        verify(users, never()).updatePassword(anyLong(), anyString());
        verify(users, never()).deleteSessions(anyString());
    }

    @Test
    void superAdminCanChangeTheirUsernameWithoutBindingAnEmail() {
        when(users.findById(1)).thenReturn(owner);
        when(access.isSuperAdmin(1)).thenReturn(true);
        when(passwords.matches("correct", owner.passwordHash())).thenReturn(true);
        profile.update(new SessionPrincipal(1, "admin", 0), new UpdateProfileRequest("", " 超级管理员 ", "correct", " Store.Owner "));
        verify(users).updateProfile(1, null, "store.owner", "超级管理员");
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
    void freshInstallPrintsGeneratedCredentialsOnceAndFindsRenamedAccountOnRestart(CapturedOutput output) {
        var transactions = mock(TransactionTemplate.class);
        when(transactions.execute(any())).thenAnswer(call -> call.<TransactionCallback<?>>getArgument(0)
                .doInTransaction(mock(TransactionStatus.class)));
        when(access.findSuperAdminId()).thenReturn(null);
        when(passwords.encode(anyString())).thenReturn("hash");
        when(users.create("admin", null, "超级管理员", "hash")).thenReturn(owner);
        when(access.findRoleByCode("SUPER_ADMIN")).thenReturn(new Role(30, "SUPER_ADMIN", "超级管理员"));

        var bootstrap = new AdminBootstrap(users, access, passwords, transactions);
        bootstrap.run(new DefaultApplicationArguments());
        var password = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(passwords).encode(password.capture());
        assertThat(password.getValue()).matches("[A-Za-z0-9_-]{32}");
        verify(access).assignRole(1, 30);
        assertThat(output.getOut()).contains("Username: admin", "Password: " + password.getValue());

        when(access.findSuperAdminId()).thenReturn(1L);
        when(users.findById(1)).thenReturn(account(1, "renamed-owner", 1));
        String firstStartOutput = output.getOut();
        bootstrap.run(new DefaultApplicationArguments());
        assertThat(output.getOut()).isEqualTo(firstStartOutput);
        verify(passwords, times(1)).encode(anyString());
    }

    private UserAccount account(long id, String name, long version) {
        return new UserAccount(id, name, name.contains("@") ? name : null, "测试用户", "encoded-password", true, OffsetDateTime.now(), version);
    }
}
