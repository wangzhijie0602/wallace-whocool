package com.wallace.whocool.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.mapper.MarinadeMapper;
import com.wallace.whocool.vo.SalesModels;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

class MarinadeCacheTests {
    private static final LocalDate TODAY = LocalDate.of(2026, 1, 1);

    @Test
    void concurrentWinnerIsReusedAndOnlyPastDaysCanEnterTheCache() {
        var accounts = mock(ManyibaoAccountMapper.class);
        var mapper = mock(MarinadeMapper.class);
        var cipher = mock(ManyibaoPasswordCipher.class);
        var client = mock(ManyibaoClient.class);
        var shared = mock(ManyibaoBusinessCache.class);
        var transactions = new TransactionTemplate() {
            @Override
            public <T> T execute(TransactionCallback<T> callback) {
                return callback.doInTransaction(new SimpleTransactionStatus());
            }
        };
        var json = JsonMapper.builder().build();
        var service = new MarinadeService(accounts, cipher, client, mock(SalesRecordService.class),
                mapper, transactions, json, shared);
        var now = OffsetDateTime.now();
        var account = new ManyibaoAccount(11, 1, "store", "cipher", "", now, now);
        when(accounts.find(1, 11)).thenReturn(account);
        when(accounts.lock(1, 11)).thenReturn(account);
        when(cipher.decrypt(1, "store", "cipher")).thenReturn("test");
        var scope = new ManyibaoClient.SalesCacheScope(new ManyibaoClient.CacheIdentity("1", "01"), Map.of());
        when(client.salesCacheScope(account, "test")).thenReturn(scope);
        var yesterday = TODAY.minusDays(1);
        var tomorrow = TODAY.plusDays(1);
        var rows = List.of(new SalesModels.Row("01", "商品", BigDecimal.TEN));
        var fresh = new SalesModels.Report(yesterday, yesterday, now, rows);
        when(client.salesWithScope(account, "test", yesterday, yesterday))
                .thenReturn(new ManyibaoClient.ScopedSales(fresh, scope));
        // 本次拉取有销量，但另一个实例先保存了空数组。空数组表示命中，不能拿本次响应覆盖。
        when(mapper.cacheDay(11, 1, yesterday, json.writeValueAsString(rows))).thenReturn(0);
        when(mapper.lockedDay(11, 1, yesterday)).thenReturn("[]");
        for (var day : List.of(TODAY, tomorrow)) {
            when(client.sales(account, "test", day, day)).thenReturn(new SalesModels.Report(day, day, now, rows));
        }
        var saved = service.query(1, 11, yesterday, tomorrow, TODAY);
        assertThat(saved.record().lineCount()).isEqualTo(2);
        assertThat(saved.report().days()).extracting(day -> day.cached()).containsExactly(true, false, false);
        assertThat(saved.report().days().getFirst().quantities()).isNull();
        verify(mapper).cacheDay(11, 1, yesterday, json.writeValueAsString(rows));
        verify(shared, never()).save(eq(ManyibaoBusinessCache.Kind.DAILY_SALES), eq(scope.identity()),
                anyString(), eq(yesterday.toString()), eq(scope.reportContext()));
        for (var day : List.of(TODAY, tomorrow)) {
            verify(client).sales(account, "test", day, day);
            verify(mapper, never()).dailySales(11, 1, day);
            verify(mapper, never()).cacheDay(eq(11L), eq(1L), eq(day), anyString());
        }
    }
}
