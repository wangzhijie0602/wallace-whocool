package com.wallace.whocool.service;

import com.wallace.whocool.entity.DemandDocument;
import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.mapper.DemandMapper;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.service.ManyibaoBusinessCache.Kind;
import com.wallace.whocool.vo.DemandModels;
import java.util.stream.IntStream;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class DemandCacheService {
    private static final int FETCH_LOCK_COUNT = 64;
    private final ManyibaoAccountMapper accounts;
    private final DemandMapper documents;
    private final ManyibaoClient client;
    private final ManyibaoBusinessCache sharedCache;
    private final ManyibaoPasswordCipher cipher;
    private final DemandGateway gateway;
    private final TransactionTemplate transactions;
    private final ManyibaoResponseParser parser;
    private final Object[] locks = IntStream.range(0, FETCH_LOCK_COUNT).mapToObj(ignored -> new Object()).toArray();
    public DemandCacheService(ManyibaoAccountMapper accounts,DemandMapper documents,ManyibaoPasswordCipher cipher,
            DemandGateway gateway,TransactionTemplate transactions,ManyibaoResponseParser parser,
            ManyibaoClient client,ManyibaoBusinessCache sharedCache) {
        this.client=client;
        this.sharedCache=sharedCache;
        this.accounts=accounts;this.documents=documents;this.cipher=cipher;this.gateway=gateway;this.transactions=transactions;this.parser=parser;
    }
    /** 账号内缓存可直接读取。跨账号复用前校验远端身份，写入前再次校验绑定。 */
    public DemandModels.CachedDetail detail(long owner,long accountId,String id) {
        // 本地命中先返回，不进入远端请求防重锁，更不等待满意堡的随机间隔或重试窗口。
        var binding=accounts.find(owner,accountId);
        if (binding==null) throw DemandService.missing();
        var initialDocument=documents.document(owner,accountId,id);
        if (initialDocument==null) throw DemandService.missing();
        if (initialDocument.rawDetailJson()!=null) return cached(initialDocument);
        synchronized (locks[Math.floorMod(binding.username().hashCode(),locks.length)]) {
            ManyibaoAccount account=accounts.find(owner,accountId);
            DemandService.unchanged(binding,account);
            var document=documents.document(owner,accountId,id);
            if (document==null) throw DemandService.missing();
            // 未命中时等待其他获取完成后再次查缓存，防止重复发送远端请求。
            if (document.rawDetailJson()!=null) return cached(document);
            String password=cipher.decrypt(owner,account.username(),account.passwordCiphertext());
            var identity=client.cacheIdentity(account,password,document.storeId());
            var shared=sharedCache.find(Kind.DEMAND,identity,cacheKey(document.info()));
            if (shared!=null) {
                DemandService.unchanged(account,accounts.find(owner,accountId));
                return new DemandModels.CachedDetail(parse(shared.raw(),document.info()),shared.fetchedAt(),true);
            }
            var fetched=gateway.demandDetails(account,password,document.info());
            client.confirmCacheIdentity(account,password,identity);
            if (fetched==null || fetched.stream().noneMatch(item->item.info().id().equals(id))) throw DemandService.mismatch();
            // 校验整份回复后才加数据库锁，避免在短事务中反复解析合并单正文。
            for (var item : fetched) {
                if (!sameGroup(document.info(), item.info()) || item.lines() == null || item.lines().isEmpty()) {
                    throw DemandService.mismatch();
                }
                parse(item.rawResponseJson(), item.info());
            }
            transactions.executeWithoutResult(status -> {
                DemandService.unchanged(account,accounts.lock(owner,accountId));
                for (var item:fetched) {
                    var saved=documents.upsert(owner,accountId,item.info());
                    if (saved==null) throw DemandService.mismatch();
                    parse(item.rawResponseJson(),item.info());
                    sharedCache.save(Kind.DEMAND,identity,item.rawResponseJson(),cacheKey(item.info()));
                    documents.cache(owner,accountId,item.info().id(),item.rawResponseJson());
                }
            });
            var saved=documents.document(owner,accountId,id);
            if (saved==null || saved.rawDetailJson()==null) throw DemandService.mismatch();
            return cached(saved);
        }
    }
    private DemandModels.CachedDetail cached(DemandDocument document) {
        return new DemandModels.CachedDetail(parse(document.rawDetailJson(),document.info()),document.detailFetchedAt(),false);
    }
    private DemandModels.Detail parse(String raw,DemandModels.Delivery info) {
        if (info.usesDriverDetails()) return parser.driverDetail(raw,info);
        return parser.demand(raw,info).stream().filter(item->item.info().id().equals(info.id()))
            .findFirst().orElseThrow(DemandService::mismatch);
    }
    private static Object[] cacheKey(DemandModels.Delivery info) {
        return new Object[]{info.id(),info.billNo(),info.upBillNo(),info.deliverDate().toString(),info.supplierId(),info.billType()};
    }

    private boolean sameGroup(DemandModels.Delivery a,DemandModels.Delivery b) {
        return a.storeId().equals(b.storeId()) && a.upBillNo().equals(b.upBillNo()) && a.deliverDate().equals(b.deliverDate())
            && a.supplierId().equals(b.supplierId()) && (a.usesMergedDetails() || a.id().equals(b.id()));
    }
}
