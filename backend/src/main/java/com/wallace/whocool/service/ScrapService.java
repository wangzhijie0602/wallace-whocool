package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.mapper.ScrapMapper;
import com.wallace.whocool.vo.PageView;
import com.wallace.whocool.vo.ScrapModels;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

@Service
public class ScrapService {
    private final ManyibaoAccountMapper accounts;
    private final ScrapMapper documents;
    private final ManyibaoPasswordCipher cipher;
    private final ScrapGateway gateway;
    private final TransactionTemplate transactions;
    private final JsonMapper json;
    private final MaterialPriceService prices;
    private final Object[] locks=java.util.stream.IntStream.range(0,64).mapToObj(ignored->new Object()).toArray();
    public ScrapService(ManyibaoAccountMapper accounts,ScrapMapper documents,ManyibaoPasswordCipher cipher,
            ScrapGateway gateway,TransactionTemplate transactions,JsonMapper json,MaterialPriceService prices) {
        this.accounts=accounts;this.documents=documents;this.cipher=cipher;this.gateway=gateway;this.transactions=transactions;this.json=json;
        this.prices=prices;
    }
    private ManyibaoAccount account(long owner,long id) {
        var account=accounts.find(owner,id);
        if (account==null) throw missing();
        return account;
    }
    public PageView<ScrapModels.Bill> query(long owner,long accountId,int page) {
        var account=account(owner,accountId);
        var result=gateway.page(account,cipher.decrypt(owner,account.username(),account.passwordCiphertext()),page);
        return transactions.execute(status->{
            DemandService.unchanged(account,accounts.lock(owner,accountId));
            for (var bill:result.items()) {
                if (documents.upsert(owner,accountId,bill,json.writeValueAsString(bill),result.rawResponseJson())==null) throw mismatch();
                if (bill.awaitingAmounts()) documents.clearCache(owner,accountId,bill.id());
            }
            return result;
        });
    }
    public ScrapModels.Summary summarize(long owner,long accountId,List<String> requested) {
        if (requested==null || requested.isEmpty() || requested.size()>15000
                || requested.stream().anyMatch(id->id==null || !id.matches("[0-9]{1,32}"))
                || new HashSet<>(requested).size()!=requested.size())
            throw new ApiException(HttpStatus.BAD_REQUEST,"INVALID_SCRAP_SELECTION","请选择不重复的已获取报废单");
        var account=account(owner,accountId);
        // 所有单据先校验归属，再开始任何外部查询。
        for (String id:requested) if (documents.info(owner,accountId,id)==null) throw missing();
        var sources=new ArrayList<ScrapModels.Source>();
        for (String id:requested) sources.add(detail(owner,accountId,id));
        DemandService.unchanged(account,accounts.find(owner,accountId));
        transactions.executeWithoutResult(status->{
            DemandService.unchanged(account,accounts.lock(owner,accountId));
            prices.observeScrap(owner,accountId,sources);
        });
        return summarizeSources(prices.fillScrap(sources));
    }
    private ScrapModels.Source source(ScrapModels.Cached cached,boolean previouslyCached) {
        var detail=json.readValue(cached.detailJson(),ScrapModels.Detail.class);
        return new ScrapModels.Source(detail.info(),detail.lines(),cached.fetchedAt(),previouslyCached);
    }
    private boolean reusable(ScrapModels.Cached cached) {
        return cached.detailJson()!=null && !json.readValue(cached.infoJson(),ScrapModels.Bill.class).awaitingAmounts()
                && json.readValue(cached.detailJson(),ScrapModels.Detail.class).cacheable();
    }
    private ScrapModels.Source detail(long owner,long accountId,String id) {
        account(owner,accountId);
        var cached=documents.cached(owner,accountId,id);
        if (cached==null) throw missing();
        if (reusable(cached)) return source(cached,true);
        synchronized (locks[Math.floorMod(Objects.hash(owner,accountId),locks.length)]) {
            var account=account(owner,accountId);
            cached=documents.cached(owner,accountId,id);
            if (cached==null) throw missing();
            if (reusable(cached)) return source(cached,true);
            // 审核中或缺少原始单价的旧缓存均不可复用，失败重试也需实时读取。
            if (cached.detailJson()!=null) documents.clearCache(owner,accountId,id);
            String rawInfo=documents.info(owner,accountId,id);
            if (rawInfo==null) throw missing();
            var info=json.readValue(rawInfo,ScrapModels.Bill.class);
            var password=cipher.decrypt(owner,account.username(),account.passwordCiphertext());
            String storedCatalog=documents.catalog(owner,accountId);
            var catalog=storedCatalog==null ? gateway.catalog(account,password) : json.readValue(storedCatalog,ScrapModels.Catalog.class);
            var fetched=gateway.detail(account,password,info);
            if (fetched==null || !sameBill(info,fetched.info()) || fetched.lines()==null || fetched.lines().isEmpty()) throw mismatch();
            Map<String,ScrapModels.Material> materials=new HashMap<>();
            for (var material:catalog.items()) materials.put(material.id(),material);
            var lines=new ArrayList<ScrapModels.Line>();
            for (var line:fetched.lines()) {
                var material=materials.get(line.materialId());
                lines.add(new ScrapModels.Line(line.id(),line.materialId(),line.code().isEmpty() && material!=null ? material.code():line.code(),
                        line.name().isEmpty() && material!=null ? material.name():line.name(),
                        line.unit().isEmpty() && material!=null ? material.unit():line.unit(),line.quantity(),line.price(),line.amount()));
            }
            var detail=new ScrapModels.Detail(fetched.info(),lines,fetched.rawResponseJson());
            return transactions.execute(status->{
                DemandService.unchanged(account,accounts.lock(owner,accountId));
                if (storedCatalog==null) documents.saveCatalog(owner,accountId,json.writeValueAsString(catalog),catalog.rawResponseJson());
                if (documents.updateInfo(owner,accountId,id,json.writeValueAsString(detail.info()))!=1) throw mismatch();
                if (!detail.cacheable()) {
                    documents.clearCache(owner,accountId,id);
                    return new ScrapModels.Source(detail.info(),detail.lines(),java.time.OffsetDateTime.now(),false);
                }
                if (documents.cache(owner,accountId,id,json.writeValueAsString(detail),fetched.rawResponseJson())!=1) throw mismatch();
                return source(documents.cached(owner,accountId,id),false);
            });
        }
    }
    private boolean sameBill(ScrapModels.Bill a,ScrapModels.Bill b) {
        return b!=null && a.id().equals(b.id()) && a.storeId().equals(b.storeId()) && a.storeName().equals(b.storeName())
                && a.billNo().equals(b.billNo()) && a.billDate().equals(b.billDate());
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
