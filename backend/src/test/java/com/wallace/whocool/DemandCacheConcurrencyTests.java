package com.wallace.whocool;

import com.wallace.whocool.entity.*;
import com.wallace.whocool.mapper.*;
import com.wallace.whocool.service.*;
import com.wallace.whocool.vo.DemandModels;
import java.math.BigDecimal;
import java.time.*;
import java.util.List;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class DemandCacheConcurrencyTests {
    private final JsonMapper json=JsonMapper.builder().build();
    private final ManyibaoAccountMapper accounts=mock(ManyibaoAccountMapper.class);
    private final DemandMapper documents=mock(DemandMapper.class);
    private final ManyibaoPasswordCipher cipher=mock(ManyibaoPasswordCipher.class);
    private final DemandGateway gateway=mock(DemandGateway.class);
    private final TransactionTemplate transactions=mock(TransactionTemplate.class);
    private final ManyibaoClient client=mock(ManyibaoClient.class);
    private final ManyibaoBusinessCache sharedCache=mock(ManyibaoBusinessCache.class);
    private final DemandCacheService service=new DemandCacheService(accounts,documents,cipher,gateway,transactions,new ManyibaoResponseParser(json),client,sharedCache);
    private final OffsetDateTime timestamp=OffsetDateTime.parse("2026-10-28T03:00:00+08:00");
    private DemandDocument document(String id,boolean cached) {
        var info=new DemandModels.Delivery(id,"101","门店","PS"+id,"",LocalDate.of(2026,10,27),"9","供应商","YQS");
        var detail=NativeReplies.demand(info,List.of(new DemandModels.Line("1","D1","货物","规格","箱",BigDecimal.ONE,null,null,null)));
        return new DemandDocument(1,11,id,"101","门店",info.billNo(),"",info.deliverDate(),"9","供应商","YQS",
            cached?detail.rawResponseJson():null,cached?timestamp:null);
    }
    private void account() {
        when(accounts.find(1,11)).thenReturn(new ManyibaoAccount(11,1,"store","encrypted","",timestamp,timestamp));
    }
    @Test void cacheHitNeverDecryptsLogsInOrEntersTheGateway() {
        account();when(documents.document(1,11,"42")).thenReturn(document("42",true));
        assertThat(service.detail(1,11,"42").detail().lines().getFirst().quantity()).isEqualByComparingTo("1");
        verifyNoInteractions(cipher,gateway,transactions,client,sharedCache);
    }
    @Test void cacheHitOnSameAccountReturnsWhileUncachedRemoteRequestIsStillBlocked() throws Exception {
        account();when(documents.document(1,11,"41")).thenReturn(document("41",false));
        when(documents.document(1,11,"42")).thenReturn(document("42",true));
        when(cipher.decrypt(1,"store","encrypted")).thenReturn("password");
        var entered=new CountDownLatch(1);var release=new CountDownLatch(1);
        when(gateway.demandDetails(any(),anyString(),any())).thenAnswer(call->{
            entered.countDown();release.await();throw new IllegalStateException("Remote test stopped");
        });
        var executor=Executors.newFixedThreadPool(2);
        try {
            var remote=executor.submit(()->service.detail(1,11,"41"));
            assertThat(entered.await(5,TimeUnit.SECONDS)).isTrue();
            var local=executor.submit(()->service.detail(1,11,"42"));
            assertThat(local.get(2,TimeUnit.SECONDS).fetchedAt()).isEqualTo(timestamp);
            assertThat(remote.isDone()).isFalse();
            verify(gateway,times(1)).demandDetails(any(),anyString(),any());
        } finally {release.countDown();executor.shutdownNow();executor.awaitTermination(5,TimeUnit.SECONDS);}
    }
    @Test void bypassingRemoteQueueStillRequiresAccountOwnership() {
        assertThatThrownBy(()->service.detail(2,11,"42")).isInstanceOf(com.wallace.whocool.common.ApiException.class);
        verifyNoInteractions(documents,cipher,gateway,transactions);
    }
}
