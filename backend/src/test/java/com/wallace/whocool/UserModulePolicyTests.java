package com.wallace.whocool;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.config.AdminBootstrap;
import com.wallace.whocool.controller.AuthController;
import com.wallace.whocool.dto.ChangePasswordRequest;
import com.wallace.whocool.dto.CreateUserRequest;
import com.wallace.whocool.dto.LoginRequest;
import com.wallace.whocool.dto.ResetPasswordRequest;
import com.wallace.whocool.dto.UpdateProfileRequest;
import com.wallace.whocool.entity.Permission;
import com.wallace.whocool.entity.Role;
import com.wallace.whocool.entity.UserAccount;
import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.mapper.UserMapper;
import com.wallace.whocool.security.CurrentUserFilter;
import com.wallace.whocool.security.LoginUserDetails;
import com.wallace.whocool.security.RememberedSession;
import com.wallace.whocool.security.SessionPrincipal;
import com.wallace.whocool.service.AccessService;
import com.wallace.whocool.service.AccountAuthorization;
import com.wallace.whocool.service.ProfileService;
import com.wallace.whocool.service.RoleAdministrationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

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
    private final UserAccount member = new UserAccount(3, "member@example.com",
            "encoded-password", true, OffsetDateTime.now(), 0, manager.id());

    @AfterEach
    void clearContext() { SecurityContextHolder.clearContext(); }

    @Test
    void noManagerIncludingOwnerCanUseAdministrativeEndpointsToAlterTheBuiltInOwner() {
        when(users.findById(1)).thenReturn(owner);
        when(access.isSuperAdmin(1)).thenReturn(true);
        when(access.findUserPermissions(1)).thenReturn(List.of("users:manage"));
        assertThatThrownBy(() -> authorization.manage(1, owner))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo("PROTECTED_SUPER_ADMIN"));
    }

    @Test
    void administratorCanOnlyManageOrdinaryAccountsTheyCreated() {
        when(users.findById(2)).thenReturn(manager);
        when(access.findUserPermissions(2)).thenReturn(List.of("users:manage"));
        assertThatThrownBy(() -> authorization.manage(2, manager))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo("USER_NOT_FOUND"));
        authorization.manage(2, member);
        when(access.isProtectedAccount(3)).thenReturn(true);
        assertThatThrownBy(() -> authorization.manage(2, member)).isInstanceOf(ApiException.class);
    }

    @Test
    void seededAdministratorRoleUsesTheSameGrantRulesAsOtherRoles() {
        when(users.findById(1)).thenReturn(owner);
        when(access.isSuperAdmin(1)).thenReturn(true);
        when(users.findById(2)).thenReturn(manager);
        when(access.findUserPermissions(anyLong())).thenReturn(List.of("users:manage"));
        when(access.findRoles()).thenReturn(List.of(new Role(10, "ADMIN", "管理员"), new Role(20, "USER", "普通用户"), new Role(30, "SUPER_ADMIN", "超级管理员")));
        assertThatThrownBy(() -> authorization.validateRoles(2, Set.of(10L))).isInstanceOf(ApiException.class);
        when(access.findAssignableRoleIds(2)).thenReturn(List.of(10L));
        authorization.validateRoles(2, Set.of(10L));
        authorization.validateRoles(1, Set.of(10L));
        assertThatThrownBy(() -> authorization.validateRoles(1, Set.of(30L)))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo("RESERVED_ROLE"));
        assertThatThrownBy(() -> authorization.validateRoles(1, Set.of(999L)))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo("UNKNOWN_ROLE"));
    }

    @Test
    void legacySuperAdminOnlyPermissionCannotBeConfiguredOnCustomRoles() {
        when(access.findPermissions()).thenReturn(List.of(new Permission(1, "users:manage", "用户管理"), new Permission(2, "roles:write", "管理权限")));
        assertThatThrownBy(() -> authorization.validatePermissions(Set.of(2L))).isInstanceOf(ApiException.class);
        authorization.validatePermissions(Set.of(1L));
        authorization.validatePermissions(Set.of());
    }

    @Test
    void wrongCurrentPasswordDoesNotWriteProfileOrPasswordOrRemoveSessions() {
        when(users.findById(3)).thenReturn(member);
        when(passwords.matches("incorrect", member.passwordHash())).thenReturn(false);
        var principal = new SessionPrincipal(3, member.username(), 0);
        assertThatThrownBy(() -> profile.update(principal, new UpdateProfileRequest("new-member", "incorrect"))).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> profile.changePassword(principal, new ChangePasswordRequest("incorrect", "New-password-42!"))).isInstanceOf(ApiException.class);
        verify(users, never()).updateUsername(anyLong(), anyString());
        verify(users, never()).updatePassword(anyLong(), anyString());
        verify(users, never()).deleteSessions(anyString());
    }

    @Test
    void superAdminCanChangeTheirUsername() {
        when(users.findById(1)).thenReturn(owner);
        when(passwords.matches("correct", owner.passwordHash())).thenReturn(true);
        profile.update(new SessionPrincipal(1, "admin", 0), new UpdateProfileRequest(" Store.Owner ", "correct"));
        verify(users).updateUsername(1, "store.owner");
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
    void changedCredentialsAfterVerificationDoNotStartASession() {
        var authentication = mock(AuthenticationManager.class);
        var sessions = mock(SessionAuthenticationStrategy.class);
        var contexts = mock(SecurityContextRepository.class);
        when(authentication.authenticate(any())).thenReturn(UsernamePasswordAuthenticationToken.authenticated(
                new LoginUserDetails(member), null, List.of()));
        when(users.findById(member.id())).thenReturn(account(member.id(), member.username(), 1));
        var controller = new AuthController(profiles, authentication, sessions, contexts);

        assertThatThrownBy(() -> controller.login(new LoginRequest(member.username(), "test-password", true),
                new MockHttpServletRequest(), new MockHttpServletResponse()))
                .isInstanceOf(BadCredentialsException.class);
        verifyNoInteractions(sessions, contexts);
    }

    @Test
    void diagnosticOutputAndAccountJsonDoNotExposeCredentials() {
        String currentPassword = "current-test-password";
        String newPassword = "replacement-test-password";
        var requests = List.of(
                new LoginRequest(member.username(), currentPassword, null),
                new UpdateProfileRequest(member.username(), currentPassword),
                new ChangePasswordRequest(currentPassword, newPassword),
                new CreateUserRequest(member.username(), newPassword, Set.of()),
                new ResetPasswordRequest(newPassword));

        assertThat(requests).allSatisfy(request ->
                assertThat(request.toString()).doesNotContain(currentPassword, newPassword));
        assertThat(member.toString()).doesNotContain(member.passwordHash());
        assertThat(JsonMapper.builder().build().valueToTree(member).has("passwordHash")).isFalse();
    }

    @Test
    void disabledActorCannotListRoles() {
        var disabled = new UserAccount(owner.id(), owner.username(), owner.passwordHash(),
                false, owner.createdAt(), owner.credentialVersion(), null);
        when(users.findById(owner.id())).thenReturn(disabled);
        when(access.isSuperAdmin(owner.id())).thenReturn(true);
        var roles = new RoleAdministrationService(access, authorization);

        assertThatThrownBy(() -> roles.list(owner.id()))
                .isInstanceOfSatisfying(ApiException.class,
                        error -> assertThat(error.code()).isEqualTo("FORBIDDEN"));
        verify(access, never()).findRoles();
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
    void rememberedSessionPastItsDeadlineCannotReachAnAuthenticatedEndpoint() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                new SessionPrincipal(member.id(), member.username(), member.credentialVersion()), null, List.of()));
        var request = new MockHttpServletRequest();
        var session = new org.springframework.mock.web.MockHttpSession();
        session.setAttribute(RememberedSession.class.getName(), new RememberedSession(Instant.EPOCH, 0));
        request.setSession(session);

        new CurrentUserFilter(users, access).doFilter(request, new MockHttpServletResponse(), (req, res) ->
                assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull());

        assertThat(session.isInvalid()).isTrue();
        verifyNoInteractions(users, access);
    }

    @Test
    void freshInstallPrintsGeneratedCredentialsOnceAndFindsRenamedAccountOnRestart(CapturedOutput output) {
        var transactions = immediateTransaction();
        when(access.findSuperAdminId()).thenReturn(null);
        when(passwords.encode(anyString())).thenReturn("hash");
        when(users.create("admin", "hash", null)).thenReturn(owner);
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

    @Test
    void missingSuperAdminUsesAnAvailableUsernameWithoutChangingExistingAccounts(CapturedOutput output) {
        when(access.findSuperAdminId()).thenReturn(null);
        when(users.findByUsername("admin")).thenReturn(member);
        when(users.findByUsername("admin-1")).thenReturn(manager);
        when(passwords.encode(anyString())).thenReturn("hash");
        when(users.create("admin-2", "hash", null)).thenReturn(account(4, "admin-2", 0));
        when(access.findRoleByCode("SUPER_ADMIN")).thenReturn(new Role(30, "SUPER_ADMIN", "超级管理员"));

        new AdminBootstrap(users, access, passwords, immediateTransaction()).run(new DefaultApplicationArguments());

        verify(access).assignRole(4, 30);
        verify(access, never()).assignRole(member.id(), 30);
        verify(access, never()).assignRole(manager.id(), 30);
        verify(users, never()).delete(anyLong());
        assertThat(output.getOut()).containsPattern("Username: admin-2\\RPassword: [A-Za-z0-9_-]{32}");
    }

    @Test
    void explicitResetKeepsRenamedSuperAdminAndRevokesPreviousSessions(CapturedOutput output) {
        var renamed = account(1, "renamed-owner", 1);
        when(access.findSuperAdminId()).thenReturn(renamed.id());
        when(users.findById(renamed.id())).thenReturn(renamed);
        when(passwords.encode(anyString())).thenReturn("new-hash");
        var bootstrap = new AdminBootstrap(users, access, passwords, immediateTransaction());

        bootstrap.run(new DefaultApplicationArguments("--reset-super-admin-password"));

        var changes = org.mockito.Mockito.inOrder(access, users);
        changes.verify(access).lockAccessChanges();
        changes.verify(users).updatePassword(renamed.id(), "new-hash");
        changes.verify(users).deleteSessions(renamed.username());
        verify(users, never()).setEnabled(anyLong(), org.mockito.ArgumentMatchers.anyBoolean());
        verify(users, never()).delete(anyLong());
        assertThat(output.getOut()).containsPattern("Username: renamed-owner\\RPassword: [A-Za-z0-9_-]{32}");

        String resetOutput = output.getOut();
        bootstrap.run(new DefaultApplicationArguments());
        assertThat(output.getOut()).isEqualTo(resetOutput);
        verify(passwords, times(1)).encode(anyString());
    }

    @Test
    void disabledSuperAdminIsReenabledWithNewCredentials(CapturedOutput output) {
        var disabled = new UserAccount(1, "disabled-owner", "old-hash", false, OffsetDateTime.now(), 1, null);
        when(access.findSuperAdminId()).thenReturn(disabled.id());
        when(users.findById(disabled.id())).thenReturn(disabled);
        when(passwords.encode(anyString())).thenReturn("new-hash");

        new AdminBootstrap(users, access, passwords, immediateTransaction()).run(new DefaultApplicationArguments());

        var changes = org.mockito.Mockito.inOrder(users);
        changes.verify(users).setEnabled(disabled.id(), true);
        changes.verify(users).updatePassword(disabled.id(), "new-hash");
        changes.verify(users).deleteSessions(disabled.username());
        assertThat(output.getOut()).containsPattern("Username: disabled-owner\\RPassword: [A-Za-z0-9_-]{32}");
    }

    @Test
    void failedTransactionDoesNotPrintCredentials(CapturedOutput output) {
        when(access.findSuperAdminId()).thenReturn(null);
        var transactions = mock(TransactionTemplate.class);
        when(transactions.execute(any())).thenAnswer(call -> {
            call.<TransactionCallback<?>>getArgument(0).doInTransaction(mock(TransactionStatus.class));
            throw new IllegalStateException("提交事务失败");
        });
        when(passwords.encode(anyString())).thenReturn("hash");
        when(users.create("admin", "hash", null)).thenReturn(owner);
        when(access.findRoleByCode("SUPER_ADMIN")).thenReturn(new Role(30, "SUPER_ADMIN", "超级管理员"));
        var bootstrap = new AdminBootstrap(users, access, passwords, transactions);

        assertThatThrownBy(() -> bootstrap.run(new DefaultApplicationArguments())).hasMessage("提交事务失败");

        assertThat(output.getOut()).doesNotContain("Password:");
    }

    private TransactionTemplate immediateTransaction() {
        var transactions = mock(TransactionTemplate.class);
        when(transactions.execute(any())).thenAnswer(call -> call.<TransactionCallback<?>>getArgument(0)
                .doInTransaction(mock(TransactionStatus.class)));
        return transactions;
    }

    private UserAccount account(long id, String name, long version) {
        return new UserAccount(id, name, "encoded-password", true,
                OffsetDateTime.now(), version, null);
    }
}
