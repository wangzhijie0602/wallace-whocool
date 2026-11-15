package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.mapper.ScrapMapper;
import com.wallace.whocool.service.ManyibaoBusinessCache.Kind;
import com.wallace.whocool.vo.PageView;
import com.wallace.whocool.vo.ScrapModels;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ScrapService {
    private final ManyibaoAccountMapper accounts;
    private final ScrapMapper documents;
    private final ManyibaoClient client;
    private final ManyibaoBusinessCache sharedCache;
    private final ManyibaoPasswordCipher cipher;
    private final ScrapGateway gateway;
    private final TransactionTemplate transactions;
    private final MaterialPriceService prices;
    private final ManyibaoResponseParser parser;
    private final ScrapListings listings;
    private final Object[] locks=java.util.stream.IntStream.range(0,64).mapToObj(ignored->new Object()).toArray();
    public ScrapService(ManyibaoAccountMapper accounts,ScrapMapper documents,ManyibaoPasswordCipher cipher,
            ScrapGateway gateway,TransactionTemplate transactions,MaterialPriceService prices,
            ManyibaoResponseParser parser,ScrapListings listings,
            ManyibaoClient client,ManyibaoBusinessCache sharedCache) {
        this.client=client;
        this.sharedCache=sharedCache;
        this.accounts=accounts;this.documents=documents;this.cipher=cipher;this.gateway=gateway;
        this.transactions=transactions;this.prices=prices;this.parser=parser;this.listings=listings;
    }
    private ManyibaoAccount account(long owner,long id) {
        var account=accounts.find(owner,id);
        if(account==null) throw missing();
        return account;
    }
    private Object lock(ManyibaoAccount account) {
        return locks[Math.floorMod(account.username().hashCode(),locks.length)];
    }
    public PageView<ScrapModels.Bill> query(long owner,long accountId,int page) {
        var account=account(owner,accountId);
        // 列表状态发布和明细获取使用同一账号锁，防止旧明细在审核中清理之后回写。
        synchronized(lock(account)) {
            DemandService.unchanged(account,accounts.find(owner,accountId));
            String password=cipher.decrypt(owner,account.username(),account.passwordCiphertext());
            var result=gateway.page(account,password,page);
            var identity=result.items().stream().filter(ScrapModels.Bill::awaitingAmounts).findFirst()
                .map(bill->client.cacheIdentity(account,password,bill.storeId())).orElse(null);
            transactions.executeWithoutResult(status->{
                DemandService.unchanged(account,accounts.lock(owner,accountId));
                for(var bill:result.items()) {
                    if(bill.awaitingAmounts()) {
                        sharedCache.delete(Kind.SCRAP,identity,cacheKey(bill));
                        documents.delete(owner,accountId,bill.id());
                    }
                    else if(documents.upsert(owner,accountId,bill)==null) throw mismatch();
                }
            });
            listings.remember(account,result.items());
            return result;
        }
    }
    public ScrapModels.Summary summarize(long owner,long accountId,List<String> requested) {
        if(requested==null || requested.isEmpty() || requested.size()>15000
                || requested.stream().anyMatch(id->id==null || !id.matches("[0-9]{1,32}"))
                || new HashSet<>(requested).size()!=requested.size())
            throw new ApiException(HttpStatus.BAD_REQUEST,"INVALID_SCRAP_SELECTION","请选择不重复的已获取报废单");
        var account=account(owner,accountId);
        // 全部身份先校验，再开始外部请求；审核中身份只从当前账号内存列表取得。
        var bills=new ArrayList<ScrapModels.Bill>();
        for(String id:requested) {
            var bill=listings.get(account,id);
            if(bill==null) {
                var cached=documents.cached(owner,accountId,id);
                if(cached!=null) bill=cached.info();
            }
            if(bill==null) throw missing();
            bills.add(bill);
        }
        var sources=new ArrayList<ScrapModels.Source>();
        for(var bill:bills) sources.add(enrich(account,detail(account,bill)));
        transactions.executeWithoutResult(status->{
            DemandService.unchanged(account,accounts.lock(owner,accountId));
            prices.observeScrap(sources);
        });
        return summarizeSources(prices.fillScrap(sources));
    }
    private ScrapModels.Source enrich(ManyibaoAccount account,ScrapModels.Source source) {
        if(source.lines().stream().noneMatch(line->line.code().isEmpty() || line.name().isEmpty() || line.unit().isEmpty())) return source;
        String raw=documents.catalog(account.ownerId(),account.id());
        if(raw==null) {
            String password=cipher.decrypt(account.ownerId(),account.username(),account.passwordCiphertext());
            var identity=client.cacheIdentity(account,password,source.info().storeId());
            var shared=sharedCache.find(Kind.SCRAP_CATALOG,identity);
            raw=shared!=null ? shared.raw() : gateway.catalog(account,password).rawResponseJson();
            if(shared==null) client.confirmCacheIdentity(account,password,identity);
            parser.scrapCatalog(raw);
            if(shared==null && !source.info().awaitingAmounts()) {
                String original=raw;
                transactions.executeWithoutResult(status->{
                    DemandService.unchanged(account,accounts.lock(account.ownerId(),account.id()));
                    documents.saveCatalog(account.ownerId(),account.id(),original);
                    sharedCache.save(Kind.SCRAP_CATALOG,identity,original);
                });
            }
        }
        var materials=new HashMap<String,ScrapModels.Material>();
        for(var material:parser.scrapCatalog(raw).items()) materials.put(material.id(),material);
        return new ScrapModels.Source(source.info(),source.lines().stream().map(line->{
            var material=materials.get(line.materialId());
            if(material==null) return line;
            return new ScrapModels.Line(line.id(),line.materialId(),line.code().isEmpty()?material.code():line.code(),
                line.name().isEmpty()?material.name():line.name(),line.unit().isEmpty()?material.unit():line.unit(),
                line.quantity(),line.price(),line.amount());
        }).toList(),source.fetchedAt(),source.previouslyCached());
    }
    private ScrapModels.Source source(ScrapModels.Cached cached,boolean previouslyCached) {
        var detail=parser.scrap(cached.rawDetailJson(),cached.info());
        return new ScrapModels.Source(detail.info(),detail.lines(),cached.fetchedAt(),previouslyCached);
    }
    private ScrapModels.Source detail(ManyibaoAccount account,ScrapModels.Bill bill) {
        if(!bill.awaitingAmounts()) {
            var cached=documents.cached(account.ownerId(),account.id(),bill.id());
            if(cached!=null && cached.rawDetailJson()!=null) return source(cached,true);
        }
        synchronized(lock(account)) {
            DemandService.unchanged(account,accounts.find(account.ownerId(),account.id()));
            var latest=listings.get(account,bill.id());
            if(latest!=null) bill=latest;
            if(!bill.awaitingAmounts()) {
                var cached=documents.cached(account.ownerId(),account.id(),bill.id());
                if(cached!=null && cached.rawDetailJson()!=null) return source(cached,true);
            }
            String password=cipher.decrypt(account.ownerId(),account.username(),account.passwordCiphertext());
            var identity=client.cacheIdentity(account,password,bill.storeId());
            if(!bill.awaitingAmounts()) {
                var shared=sharedCache.find(Kind.SCRAP,identity,cacheKey(bill));
                if(shared!=null) {
                    var detail=parser.scrap(shared.raw(),bill);
                    return new ScrapModels.Source(detail.info(),detail.lines(),shared.fetchedAt(),true);
                }
            }
            return fetch(account,bill,password,identity);
        }
    }
    private static Object[] cacheKey(ScrapModels.Bill bill) {
        return new Object[]{bill.id(),bill.billNo(),bill.billDate().toString()};
    }
    private ScrapModels.Source fetch(ManyibaoAccount account,ScrapModels.Bill bill,String password,ManyibaoClient.CacheIdentity identity) {
        var fetched=gateway.detail(account,password,bill);
        client.confirmCacheIdentity(account,password,identity);
        if(fetched==null) throw mismatch();
        var detail=parser.scrap(fetched.rawResponseJson(),bill);
        return transactions.execute(status->{
            DemandService.unchanged(account,accounts.lock(account.ownerId(),account.id()));
            if(bill.awaitingAmounts() || detail.info().awaitingAmounts()) {
                sharedCache.delete(Kind.SCRAP,identity,cacheKey(bill));
                documents.delete(account.ownerId(),account.id(),bill.id());
                return new ScrapModels.Source(detail.info(),detail.lines(),OffsetDateTime.now(),false);
            }
            if(documents.upsert(account.ownerId(),account.id(),detail.info())==null) throw mismatch();
            if(documents.cache(account.ownerId(),account.id(),bill.id(),fetched.rawResponseJson())!=1) throw mismatch();
            sharedCache.save(Kind.SCRAP,identity,fetched.rawResponseJson(),cacheKey(bill));
            return source(documents.cached(account.ownerId(),account.id(),bill.id()),false);
        });
    }
    static ScrapModels.Summary summarizeSources(List<ScrapModels.Source> sources) {
        record Key(String materialId,String unit) { }
        var groups=new LinkedHashMap<Key,List<ScrapModels.Line>>();
        int lineCount=0,cachedCount=0;
        for (var source:sources) {
            if (source.previouslyCached()) cachedCount++;
            for (var line:source.lines()) {
                groups.computeIfAbsent(new Key(line.materialId(),line.unit()),ignored->new ArrayList<>()).add(line);
                lineCount++;
            }
        }
        var goods=new ArrayList<ScrapModels.Goods>();
        groups.forEach((key,lines)->{
            BigDecimal quantity=BigDecimal.ZERO,amount=BigDecimal.ZERO;
            int missing=0;
            for (var line:lines) {
                quantity=quantity.add(line.quantity());
                BigDecimal value=line.amount();
                if (value==null && line.price()!=null) value=line.price().multiply(line.quantity());
                if (value==null) missing++; else amount=amount.add(value);
            }
            var first=lines.getFirst();
            goods.add(new ScrapModels.Goods(key.materialId(),first.code(),first.name(),key.unit(),quantity,missing==0 ? amount:null,missing));
        });
        return new ScrapModels.Summary(sources.size(),lineCount,cachedCount,sources.size()-cachedCount,goods,sources);
    }
    private static ApiException missing() { return new ApiException(HttpStatus.NOT_FOUND,"SCRAP_NOT_FOUND","满意堡账号或报废单不存在，请重新查询"); }
    private static ApiException mismatch() { return new ApiException(HttpStatus.BAD_GATEWAY,"SCRAP_SCOPE_MISMATCH","报废明细与当前账号或单据不一致，请刷新后重试"); }
}
