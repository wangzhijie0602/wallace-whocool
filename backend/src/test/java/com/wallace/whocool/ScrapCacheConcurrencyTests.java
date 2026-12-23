package com.wallace.whocool;

import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.mapper.*;
import com.wallace.whocool.service.*;
import com.wallace.whocool.vo.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.*;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ScrapCacheConcurrencyTests {
    private final OffsetDateTime timestamp=OffsetDateTime.parse("2026-10-29T12:00:00+08:00");
    private final ManyibaoAccount account=new ManyibaoAccount(11,1,"store","encrypted","",timestamp,timestamp);
    private final ManyibaoAccountMapper accounts=mock(ManyibaoAccountMapper.class);
    private final ScrapMapper documents=mock(ScrapMapper.class);
    private final ManyibaoPasswordCipher cipher=mock(ManyibaoPasswordCipher.class);
    private final ScrapGateway gateway=mock(ScrapGateway.class);
    private final MaterialPriceService prices=mock(MaterialPriceService.class);
    private final ScrapListings listings=new ScrapListings();
    private final AtomicReference<ScrapModels.Cached> stored=new AtomicReference<>();
    private final TransactionTemplate transactions=new TransactionTemplate() {
        @Override public <T> T execute(TransactionCallback<T> callback) {return callback.doInTransaction(new SimpleTransactionStatus());}
    };
    private final ScrapService service=new ScrapService(accounts,documents,cipher,gateway,transactions,prices,
        new ManyibaoResponseParser(JsonMapper.builder().build()),listings,
        mock(ManyibaoClient.class),mock(ManyibaoBusinessCache.class),mock(ScrapRecordService.class));
    private ScrapModels.Bill bill(String status) {
        return bill("1001", status);
    }
    private ScrapModels.Bill bill(String id, String status) {
        return new ScrapModels.Bill(id, "101", "门店", "BF" + id, LocalDate.of(2026, 10, 29), status, "", BigDecimal.TEN);
    }
    private ScrapModels.Cached cached(ScrapModels.Bill bill,String raw) {
        return new ScrapModels.Cached(bill.id(),bill.storeId(),bill.storeName(),bill.billNo(),bill.billDate(),
            bill.status(),bill.reason(),bill.amount(),raw,raw==null?null:timestamp);
    }
    private void prepare() {
        when(accounts.find(1,11)).thenReturn(account);when(accounts.lock(1,11)).thenReturn(account);
        when(cipher.decrypt(1,"store","encrypted")).thenReturn("password");
        when(documents.cached(1,11,"1001")).thenAnswer(call->stored.get());
        when(documents.upsert(eq(1L),eq(11L),any())).thenAnswer(call->{
            var previous=stored.get();
            stored.set(cached(call.getArgument(2),previous==null?null:previous.rawDetailJson()));return "1001";
        });
        when(documents.cache(eq(1L),eq(11L),eq("1001"),anyString())).thenAnswer(call->{
            var previous=stored.get();
            if(previous.rawDetailJson()!=null) return 0;
            stored.set(cached(previous.info(),call.getArgument(3)));return 1;
        });
        when(documents.delete(1,11,"1001")).thenAnswer(call->stored.getAndSet(null)==null?0:1);
        when(prices.fillScrap(anyList())).thenAnswer(call->call.getArgument(0));
    }
    @Test void aPendingListRefreshCannotBeOverwrittenByAnEarlierDetailRequest() throws Exception {
        prepare();var approved=bill("approved");var pending=bill("approving");
        when(gateway.page(any(), anyString(), anyInt(), isNull(), isNull())).thenReturn(new PageView<>(List.of(approved),1,1,10,"{}"));
        service.query(1, 11, 1, null, null);
        var entered=new CountDownLatch(1);var release=new CountDownLatch(1);var refreshStarted=new CountDownLatch(1);
        var original=NativeReplies.scrap(approved,List.of(new ScrapModels.Line("1","110","M1","物料","个",BigDecimal.ONE,BigDecimal.TEN,BigDecimal.TEN)),null);
        when(gateway.detail(any(),anyString(),any())).thenAnswer(call->{
            entered.countDown();if(!release.await(5,TimeUnit.SECONDS)) throw new IllegalStateException("等待放行详情请求超时");return original;
        });
        var executor=Executors.newFixedThreadPool(2);
        try {
            var detail=executor.submit(()->service.summarize(1,11,List.of("1001")));
            assertThat(entered.await(5,TimeUnit.SECONDS)).isTrue();
            when(gateway.page(any(), anyString(), anyInt(), isNull(), isNull())).thenReturn(new PageView<>(List.of(pending),1,1,10,"{}"));
            var refresh=executor.submit(()->{refreshStarted.countDown();return service.query(1, 11, 1, null, null);});
            assertThat(refreshStarted.await(5,TimeUnit.SECONDS)).isTrue();
            // 旧实现会先完成刷新并删缓存，随后较早发出的明细又将旧响应写回。
            try {refresh.get(500,TimeUnit.MILLISECONDS);} catch(TimeoutException expected) { }
            release.countDown();
            detail.get(5,TimeUnit.SECONDS);refresh.get(5,TimeUnit.SECONDS);
            assertThat(listings.get(account,"1001").awaitingAmounts()).isTrue();
            assertThat(stored.get()).as("审核中列表更新完成后不能残留旧明细或列表记录").isNull();
        } finally {release.countDown();executor.shutdownNow();executor.awaitTermination(5,TimeUnit.SECONDS);}
    }
    @Test void aCachedBillRemainsAvailableWhileTheSameAccountRefreshesItsList() throws Exception {
        prepare();var approved=bill("approved");
        var original=NativeReplies.scrap(approved,List.of(new ScrapModels.Line("1","110","M1","物料","个",BigDecimal.ONE,BigDecimal.TEN,BigDecimal.TEN)),null);
        stored.set(cached(approved,original.rawResponseJson()));
        var entered=new CountDownLatch(1);var release=new CountDownLatch(1);
        when(gateway.page(any(), anyString(), anyInt(), isNull(), isNull())).thenAnswer(call->{
            entered.countDown();if(!release.await(5,TimeUnit.SECONDS)) throw new IllegalStateException("等待放行列表请求超时");
            return new PageView<>(List.of(approved),1,1,10,"{}");
        });
        var executor=Executors.newFixedThreadPool(2);
        try {
            var refresh=executor.submit(()->service.query(1, 11, 1, null, null));
            assertThat(entered.await(5,TimeUnit.SECONDS)).isTrue();
            var local=executor.submit(()->service.summarize(1,11,List.of("1001")));
            assertThat(local.get(2,TimeUnit.SECONDS).cachedCount()).isEqualTo(1);
            assertThat(refresh.isDone()).isFalse();
            verify(gateway,never()).detail(any(),anyString(),any());
            verify(cipher,times(1)).decrypt(1,"store","encrypted");
            release.countDown();refresh.get(5,TimeUnit.SECONDS);
        } finally {release.countDown();executor.shutdownNow();executor.awaitTermination(5,TimeUnit.SECONDS);}
    }

    @Test
    void concurrentCatalogMissesShareOneFetchAndKeepPriceObservationsOnRawLines() throws Exception {
        prepare();
        var approved = bill("approved");
        var raw = new ScrapModels.Line("1", "110", "", "鸡肉", "", BigDecimal.ONE, BigDecimal.TEN, BigDecimal.TEN);
        stored.set(cached(approved, NativeReplies.scrap(approved, List.of(raw), null).rawResponseJson()));
        var catalog = NativeReplies.catalog(List.of(new ScrapModels.Material("110", "M1", "目录名称", "千克")), null);
        var persisted = new AtomicReference<String>();
        when(documents.saveCatalog(eq(1L), eq(11L), anyString())).thenAnswer(call -> {
            persisted.set(call.getArgument(2));
            return 1;
        });
        var entered = new CountDownLatch(1);
        var secondRead = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(documents.catalog(1, 11)).thenAnswer(call -> {
            if (entered.getCount() == 0) {
                secondRead.countDown();
            }
            return persisted.get();
        });
        when(gateway.catalog(any(), anyString())).thenAnswer(call -> {
            entered.countDown();
            if (!release.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("等待放行目录请求超时");
            }
            return catalog;
        });

        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> service.summarize(1, 11, List.of("1001")));
            try {
                assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
                var second = executor.submit(() -> service.summarize(1, 11, List.of("1001")));
                assertThat(secondRead.await(5, TimeUnit.SECONDS)).isTrue();
                release.countDown();
                var displayed = first.get(5, TimeUnit.SECONDS).goods().getFirst();
                assertThat(displayed.code()).isEqualTo("M1");
                assertThat(displayed.unit()).isEqualTo("千克");
                assertThat(second.get(5, TimeUnit.SECONDS).goods()).containsExactly(displayed);
            } finally {
                release.countDown();
            }
        }
        verify(gateway).catalog(any(), anyString());
        verify(prices, times(2)).observeScrap(argThat(sources -> {
            var line = sources.getFirst().lines().getFirst();
            return line.code().isEmpty() && line.unit().isEmpty();
        }));
    }

    @Test
    void pendingBillsUseOneCatalogForTheResultWithoutSavingIt() {
        prepare();
        var first = bill("approving");
        var second = bill("1002", "approving");
        listings.remember(account, List.of(first, second));
        var raw = new ScrapModels.Line("1", "110", "", "鸡肉", "", BigDecimal.ONE, null, null);
        when(gateway.detail(any(), anyString(), any())).thenAnswer(call ->
                NativeReplies.scrap(call.getArgument(2), List.of(raw), null));
        when(gateway.catalog(any(), anyString())).thenReturn(NativeReplies.catalog(
                List.of(new ScrapModels.Material("110", "M1", "目录名称", "千克")), null));

        var result = service.summarize(1, 11, List.of(first.id(), second.id()));
        assertThat(result.goods().getFirst().quantity()).isEqualByComparingTo("2");
        verify(gateway).catalog(any(), anyString());
        verify(documents, never()).saveCatalog(anyLong(), anyLong(), anyString());
    }

    @Test
    void concurrentCacheWinnerIsReusedInsteadOfReportingAMismatch() {
        prepare();
        var approved = bill("approved");
        var original = NativeReplies.scrap(approved, List.of(new ScrapModels.Line(
                "1", "110", "M1", "鸡肉", "千克", BigDecimal.ONE, BigDecimal.TEN, BigDecimal.TEN)), null);
        stored.set(cached(approved, null));
        when(gateway.detail(any(), anyString(), any())).thenReturn(original);
        when(documents.cache(eq(1L), eq(11L), eq("1001"), anyString())).thenAnswer(call -> {
            stored.set(cached(approved, original.rawResponseJson()));
            return 0;
        });

        var result = service.summarize(1, 11, List.of("1001"));
        assertThat(result.cachedCount()).isEqualTo(1);
        assertThat(result.goods().getFirst().quantity()).isEqualByComparingTo("1");
    }

    @Test
    void sharedDetailFromEarlierApprovalStageMustBeFetchedAgain() {
        prepare();
        var approved = bill("approved");
        var line = new ScrapModels.Line("1", "110", "M1", "鸡肉", "千克",
                BigDecimal.ONE, BigDecimal.TEN, BigDecimal.TEN);
        var old = NativeReplies.scrap(bill("reviewing"), List.of(line), null);
        var current = NativeReplies.scrap(approved, List.of(line), null);
        stored.set(cached(approved, null));
        var client = mock(ManyibaoClient.class);
        when(client.cacheIdentity(account, "password", "101")).thenReturn(new ManyibaoClient.CacheIdentity("1", "101"));
        var shared = mock(ManyibaoBusinessCacheMapper.class);
        when(shared.find(eq("SCRAP"), eq("1"), eq("101"), anyString()))
                .thenReturn(new ManyibaoBusinessCache.Entry(old.rawResponseJson(), timestamp));
        when(gateway.detail(account, "password", approved)).thenReturn(current);
        var json = JsonMapper.builder().build();
        var subject = new ScrapService(accounts, documents, cipher, gateway, transactions, prices,
                new ManyibaoResponseParser(json), listings, client, new ManyibaoBusinessCache(shared, json),
                mock(ScrapRecordService.class));

        var result = subject.summarize(1, 11, List.of("1001"));
        verify(shared).find(eq("SCRAP"), eq("1"), eq("101"), anyString());
        verify(gateway).detail(account, "password", approved);
        assertThat(result.sources().getFirst().info().status()).isEqualTo("督导审批通过");
        assertThat(result.fetchedCount()).isEqualTo(1);
    }
}
