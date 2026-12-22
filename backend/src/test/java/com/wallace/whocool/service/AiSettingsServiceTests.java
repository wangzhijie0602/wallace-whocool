package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.mapper.AccessMapper;
import com.wallace.whocool.mapper.AiSettingsMapper;
import com.wallace.whocool.vo.AiSettings;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AiSettingsServiceTests {
    private final AiSettingsMapper mapper = mock(AiSettingsMapper.class);
    private final AiSettingsService service = new AiSettingsService(mapper, mock(AccountAuthorization.class),
            mock(AccessMapper.class), 100);
    private final AiSettings updated = new AiSettings(12, 1, 4, 900, 0, 1L);

    @Test
    void concurrentReadsShareDefaultsUntilCommittedChange() throws Exception {
        when(mapper.find()).thenReturn(null, updated);
        var start = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var reads = new ArrayList<Future<AiSettings>>();
            for (int i = 0; i < 32; i++) {
                reads.add(pool.submit(() -> {
                    start.await();
                    return service.current();
                }));
            }
            start.countDown();
            for (var read : reads) assertThat(read.get(5, TimeUnit.SECONDS).dailyLimit()).isEqualTo(100);
        }
        assertThat(service.current().version()).isZero();
        verify(mapper).find();
    }

    @Test
    void staleSaveDoesNotEvictCommittedSettings() {
        when(mapper.find()).thenReturn(updated);
        assertThat(service.current()).isEqualTo(updated);
        var stale = new AiSettings(15, 1, 4, 900, 0, 0L);
        assertThatThrownBy(() -> service.save(1, stale)).isInstanceOf(ApiException.class);
        assertThat(service.current()).isEqualTo(updated);
        verify(mapper).find();
    }

    @Test
    void lateReadCannotRepopulateCacheAfterCommit() throws Exception {
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var request = new AiSettings(12, 1, 4, 900, 0, 0L);
        when(mapper.create(request)).thenReturn(1);
        when(mapper.find()).thenAnswer(call -> {
            started.countDown();
            if (!release.await(5, TimeUnit.SECONDS)) throw new AssertionError("旧查询等待超时");
            return null;
        }).thenReturn(updated);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var old = pool.submit(service::current);
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            TransactionSynchronizationManager.initSynchronization();
            try {
                assertThat(service.save(1, request)).isEqualTo(updated);
                TransactionSynchronizationManager.getSynchronizations().forEach(sync -> sync.afterCommit());
                assertThat(service.current()).isEqualTo(updated);
            } finally {
                TransactionSynchronizationManager.clearSynchronization();
                release.countDown();
            }
            assertThat(old.get(5, TimeUnit.SECONDS).version()).isZero();
            assertThat(service.current()).isEqualTo(updated);
            verify(mapper, times(3)).find();
        }
    }
}
