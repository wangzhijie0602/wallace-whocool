package com.wallace.whocool.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.entity.UserAccount;
import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.mapper.AiSettingsMapper;
import com.wallace.whocool.mapper.BackgroundTaskMapper;
import com.wallace.whocool.mapper.BusinessActionMapper;
import com.wallace.whocool.mapper.BusinessActionMapper.Action;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.service.BackgroundTaskService.Kind;
import com.wallace.whocool.vo.AiSettings;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

class AiMigrationTests {
    private final ManyibaoAccountMapper accounts = mock(ManyibaoAccountMapper.class);
    private final AccessMapper access = mock(AccessMapper.class);
    private final OffsetDateTime time = OffsetDateTime.parse("2026-12-01T00:00:00Z");
    private final ManyibaoAccount store = new ManyibaoAccount(2, 1, "店", "", "", time, time);

    @Test
    void ordinaryUserCannotReadOrSaveLimits() {
        var profiles = mock(AccessService.class);
        when(profiles.requireUser(1)).thenReturn(new UserAccount(1, "user", "", true, time, 1, null));
        var settings = mock(AiSettingsMapper.class);
        var service = new AiSettingsService(settings, new AccountAuthorization(profiles, access), access, 10);
        assertThatThrownBy(() -> service.get(1)).isInstanceOfSatisfying(ApiException.class,
                error -> assertThat(error.status().value()).isEqualTo(403));
        assertThatThrownBy(() -> service.save(1, new AiSettings(2, 1, 1, 900, 0, 0L)))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status().value()).isEqualTo(403));
        verify(settings, never()).create(any());
        verify(settings, never()).find();
    }

    @Test
    void confirmedActionCannotRunTwice() {
        var actions = mock(BusinessActionMapper.class);
        var targets = mock(BusinessActionTargets.class);
        var service = new BusinessActionService(actions, accounts, mock(AccountAuthorization.class), access,
                mock(BusinessIntent.class), targets, mock(PlatformTransactionManager.class));
        var id = UUID.randomUUID();
        var pending = action(id, "PENDING");
        var done = action(id, "EXECUTED");
        when(accounts.lock(1, 2)).thenReturn(store);
        when(actions.lock(1, 2, id)).thenReturn(pending, done);
        when(actions.finish(1, 2, id, "EXECUTED")).thenReturn(1);
        when(targets.current(1, 2, "sales", "RENAME"))
                .thenReturn(new BusinessActionTargets.Target("doc", 1, "期间", "旧"));
        assertThat(service.decide(1, 2, id, true)).isEqualTo(done);
        assertThat(service.decide(1, 2, id, true)).isEqualTo(done);
        verify(targets).apply(1, pending);
        verify(actions).finish(1, 2, id, "EXECUTED");
    }

    private Action action(UUID id, String state) {
        return new Action(id, 2, "店", time, "sales", "RENAME", "doc", 1, "期间", "旧", "新",
                state, time, time.plusMinutes(10), null);
    }

    @Test
    void dailyRetryAndExplicitRefreshReuseReceipt() {
        var tasks = mock(BackgroundTaskMapper.class);
        var queue = new BackgroundTaskQueue(tasks, accounts, access, new LocalTransactions());
        String day = "\"2026-12-01\"";
        var id = UUID.randomUUID();
        when(accounts.lock(1, 2)).thenReturn(store);
        when(access.findUserPermissions(1)).thenReturn(List.of("ai:use", "sales:access"));
        when(tasks.dailyTask(1, 2, day)).thenReturn(new BackgroundTaskMapper.DailyTask(id, "FAILED"),
                new BackgroundTaskMapper.DailyTask(id, "SUCCEEDED"));
        when(tasks.lockCapacity()).thenReturn(1);
        when(tasks.requeueDaily(id)).thenReturn(1);
        var wake = mock(Runnable.class);
        for (boolean refresh : List.of(false, false, true)) {
            assertThat(queue.submit(1, 2, Kind.AI_DAILY, day, refresh, 10, wake).taskId()).isEqualTo(id);
        }
        verify(tasks, times(2)).requeueDaily(id);
        verify(wake, times(2)).run();
    }

    // 只驱动 Spring 事务同步回调，不创建外部数据源。
    private static final class LocalTransactions extends AbstractPlatformTransactionManager {
        @Override
        protected Object doGetTransaction() { return new Object(); }
        @Override
        protected void doBegin(Object tx, TransactionDefinition definition) { }
        @Override
        protected void doCommit(DefaultTransactionStatus status) { }
        @Override
        protected void doRollback(DefaultTransactionStatus status) { }
    }
}
