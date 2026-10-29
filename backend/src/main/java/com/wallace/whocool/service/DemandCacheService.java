package com.wallace.whocool.service;

import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.mapper.DemandMapper;
import com.wallace.whocool.vo.DemandModels;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class DemandCacheService {
    private final ManyibaoAccountMapper accounts;
    private final DemandMapper documents;
    private final ManyibaoPasswordCipher cipher;
    private final DemandGateway gateway;
    private final TransactionTemplate transactions;
    private final ManyibaoResponseParser parser;
    private final Object[] locks=java.util.stream.IntStream.range(0,64).mapToObj(ignored->new Object()).toArray();
    public DemandCacheService(ManyibaoAccountMapper accounts,DemandMapper documents,ManyibaoPasswordCipher cipher,
            DemandGateway gateway,TransactionTemplate transactions,ManyibaoResponseParser parser) {
        this.accounts=accounts;this.documents=documents;this.cipher=cipher;this.gateway=gateway;this.transactions=transactions;this.parser=parser;
    }
    public DemandModels.CachedDetail detail(long owner,long accountId,String id) {
        // 本地命中先返回，不进入远端请求防重锁，更不等待满意堡的随机间隔或重试窗口。
        if (accounts.find(owner,accountId)==null) throw DemandService.missing();
        var initialDocument=documents.document(owner,accountId,id);
        if (initialDocument==null) throw DemandService.missing();
        if (initialDocument.rawDetailJson()!=null) return cached(initialDocument);
        synchronized (locks[Math.floorMod(Objects.hash(owner,accountId),locks.length)]) {
            ManyibaoAccount account=accounts.find(owner,accountId);
            if (account==null) throw DemandService.missing();
            var document=documents.document(owner,accountId,id);
            if (document==null) throw DemandService.missing();
            // 未命中时等待其他获取完成后再次查缓存，防止重复发送远端请求。
            if (document.rawDetailJson()!=null) return cached(document);
            var fetched=gateway.demandDetails(account,cipher.decrypt(owner,account.username(),account.passwordCiphertext()),document.info());
            if (fetched==null || fetched.stream().noneMatch(item->item.info().id().equals(id))) throw DemandService.mismatch();
            transactions.executeWithoutResult(status -> {
                DemandService.unchanged(account,accounts.lock(owner,accountId));
                for (var item:fetched) {
                    if (!sameGroup(document.info(),item.info()) || item.lines()==null || item.lines().isEmpty()) throw DemandService.mismatch();
                    var saved=documents.upsert(owner,accountId,item.info());
                    if (saved==null) throw DemandService.mismatch();
                    // 缓存前用同一解析器校验原始回复；只保存原件，不保存整理结果。
                    var original=parser.demand(item.rawResponseJson(),item.info());
                    if(original.stream().noneMatch(detail->detail.info().id().equals(item.info().id()))) throw DemandService.mismatch();
                    documents.cache(owner,accountId,item.info().id(),item.rawResponseJson());
                }
            });
            var saved=documents.document(owner,accountId,id);
            if (saved==null || saved.rawDetailJson()==null) throw DemandService.mismatch();
            return cached(saved);
        }
    }
    private DemandModels.CachedDetail cached(com.wallace.whocool.entity.DemandDocument document) {
        var detail=parser.demand(document.rawDetailJson(),document.info()).stream()
            .filter(item->item.info().id().equals(document.remoteId())).findFirst().orElseThrow(DemandService::mismatch);
        return new DemandModels.CachedDetail(detail,document.detailFetchedAt());
    }
    private boolean sameGroup(DemandModels.Delivery a,DemandModels.Delivery b) {
        return a.storeId().equals(b.storeId()) && a.upBillNo().equals(b.upBillNo()) && a.deliverDate().equals(b.deliverDate())
            && a.supplierId().equals(b.supplierId()) && (a.upBillNo().startsWith("YH") || a.id().equals(b.id()));
    }
}
