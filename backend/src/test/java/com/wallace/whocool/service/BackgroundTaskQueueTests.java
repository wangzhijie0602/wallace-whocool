package com.wallace.whocool.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.mapper.BackgroundTaskMapper;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

class BackgroundTaskQueueTests {
    private final BackgroundTaskMapper tasks = mock(BackgroundTaskMapper.class);
    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    private final BackgroundTaskQueue queue = new BackgroundTaskQueue(tasks, mock(ManyibaoAccountMapper.class),
            mock(AccessMapper.class), manager);

    @Test
    void retriesOnlyAfterRollback() {
        when(manager.getTransaction(any())).thenAnswer(call -> new SimpleTransactionStatus());
        when(tasks.lockNext()).thenThrow(new CannotAcquireLockException("死锁")).thenReturn(null);
        assertThat(queue.claim()).isNull();
        verify(manager).rollback(any());
        verify(manager).commit(any());
    }

    @Test
    void stopsAfterThreeAttempts() {
        when(manager.getTransaction(any())).thenAnswer(call -> new SimpleTransactionStatus());
        when(tasks.lockNext()).thenThrow(new CannotAcquireLockException("死锁"));
        assertThatThrownBy(queue::claim).isInstanceOf(CannotAcquireLockException.class);
        verify(manager, times(3)).rollback(any());
    }
}
