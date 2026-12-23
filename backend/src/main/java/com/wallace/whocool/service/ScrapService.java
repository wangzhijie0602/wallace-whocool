package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.mapper.ManyibaoAccountMapper;
import com.wallace.whocool.mapper.ScrapMapper;
import com.wallace.whocool.service.ManyibaoBusinessCache.Kind;
import com.wallace.whocool.vo.PageView;
import com.wallace.whocool.vo.ScrapModels;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ScrapService {
    private static final int FETCH_LOCK_COUNT = 64;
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
    private final ScrapRecordService records;
    private final Object[] locks = IntStream.range(0, FETCH_LOCK_COUNT).mapToObj(ignored -> new Object()).toArray();
    public ScrapService(ManyibaoAccountMapper accounts,ScrapMapper documents,ManyibaoPasswordCipher cipher,
            ScrapGateway gateway,TransactionTemplate transactions,MaterialPriceService prices,
            ManyibaoResponseParser parser,ScrapListings listings,
            ManyibaoClient client,ManyibaoBusinessCache sharedCache,ScrapRecordService records) {
        this.client=client;
        this.sharedCache=sharedCache;
        this.records=records;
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
    /** 发布本页单据身份供明细和汇总使用。起止日均为 {@code null} 时查询全部记录。 */
    public PageView<ScrapModels.Bill> query(long owner, long accountId, int page, LocalDate startDate, LocalDate endDate) {
        var account=account(owner,accountId);
        // 列表状态发布和明细获取使用同一账号锁，防止旧明细在审核中清理之后回写。
        synchronized(lock(account)) {
            DemandService.unchanged(account,accounts.find(owner,accountId));
            String password=cipher.decrypt(owner,account.username(),account.passwordCiphertext());
            var result=gateway.page(account, password, page, startDate, endDate);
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
    /** 汇总已在本账号获取的单据。价格学习使用原件，展示补充字段只用于本次结果。 */
    public ScrapModels.Summary summarize(long owner,long accountId,List<String> requested) {
        return summarize(owner, accountId, requested, false).summary();
    }

    record SavedSummary(ScrapModels.Summary summary, Long recordId) { }

    /** 查看或汇总成功后按报废状态选择是否保存历史，原有单据缓存规则仍由汇总流程处理。 */
    public ScrapModels.Summary summarizeAndSave(long owner, long accountId, List<String> requested) {
        return summarize(owner, accountId, requested, true).summary();
    }

    SavedSummary summarize(long owner, long accountId, List<String> requested, boolean save) {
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
        var originalSources = bills.stream().map(bill -> detail(account, bill)).toList();
        // 同一汇总只读取一次目录。有非审核中单据需要目录时，沿用该单据的缓存规则。
        var catalogSource = originalSources.stream().filter(ScrapService::needsCatalog)
                .min(Comparator.comparing(source -> source.info().awaitingAmounts()))
                .orElse(null);
        var sources = catalogSource == null ? originalSources
                : enrich(originalSources, catalog(account, catalogSource));
        transactions.executeWithoutResult(status->{
            DemandService.unchanged(account,accounts.lock(owner,accountId));
            // 目录补齐的编码和单位只用于展示，不能用来建立正式物料单价。
            prices.observeScrap(originalSources);
        });
        var summary = summarizeSources(prices.fillScrap(sources));
        Long recordId = null;
        if (save) {
            // 与列表发布共用账号锁，防止将已经标为审核中的单据写入历史。
            synchronized (lock(account)) {
                boolean pending = summary.sources().stream().anyMatch(source -> {
                    var latest = listings.get(account, source.info().id());
                    return latest != null && latest.awaitingAmounts();
                });
                if (!pending) recordId = records.save(account, summary);
            }
        }
        return new SavedSummary(summary, recordId);
    }

    private static boolean needsCatalog(ScrapModels.Source source) {
        return source.lines().stream()
                .anyMatch(line -> line.code().isEmpty() || line.name().isEmpty() || line.unit().isEmpty());
    }

    private ScrapModels.Catalog catalog(ManyibaoAccount account, ScrapModels.Source source) {
        long owner = account.ownerId();
        long accountId = account.id();
        String cached = documents.catalog(owner, accountId);
        if (cached != null) {
            return parser.scrapCatalog(cached);
        }
        synchronized (lock(account)) {
            DemandService.unchanged(account, accounts.find(owner, accountId));
            // 进入远端队列后复查缓存，避免并发读取缺字段明细时重复下载目录。
            cached = documents.catalog(owner, accountId);
            if (cached != null) {
                return parser.scrapCatalog(cached);
            }
            String password = cipher.decrypt(owner, account.username(), account.passwordCiphertext());
            var identity = client.cacheIdentity(account, password, source.info().storeId());
            var shared = sharedCache.find(Kind.SCRAP_CATALOG, identity);
            if (shared != null) {
                return parser.scrapCatalog(shared.raw());
            }
            var fetched = gateway.catalog(account, password);
            client.confirmCacheIdentity(account, password, identity);
            if (fetched == null) {
                throw mismatch();
            }
            var catalog = parser.scrapCatalog(fetched.rawResponseJson());
            var latest = listings.get(account, source.info().id());
            if (!source.info().awaitingAmounts() && (latest == null || !latest.awaitingAmounts())) {
                transactions.executeWithoutResult(status -> {
                    DemandService.unchanged(account, accounts.lock(owner, accountId));
                    documents.saveCatalog(owner, accountId, catalog.rawResponseJson());
                    sharedCache.save(Kind.SCRAP_CATALOG, identity, catalog.rawResponseJson());
                });
            }
            return catalog;
        }
    }

    private static List<ScrapModels.Source> enrich(List<ScrapModels.Source> sources, ScrapModels.Catalog catalog) {
        var materials = new HashMap<String, ScrapModels.Material>();
        catalog.items().forEach(material -> materials.put(material.id(), material));
        return sources.stream().map(source -> {
            if (!needsCatalog(source)) {
                return source;
            }
            var lines = source.lines().stream().map(line -> completeMetadata(line, materials)).toList();
            return new ScrapModels.Source(source.info(), lines, source.fetchedAt(), source.previouslyCached());
        }).toList();
    }

    private static ScrapModels.Line completeMetadata(
            ScrapModels.Line line, Map<String, ScrapModels.Material> materials) {
        var material = materials.get(line.materialId());
        if (material == null) {
            return line;
        }
        return new ScrapModels.Line(line.id(), line.materialId(),
                line.code().isEmpty() ? material.code() : line.code(),
                line.name().isEmpty() ? material.name() : line.name(),
                line.unit().isEmpty() ? material.unit() : line.unit(),
                line.quantity(), line.price(), line.amount());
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
                    // 共享键不含审批状态。旧状态不能用于当前报废率，店名变化时也需重新获取并校验原件。
                    try {
                        var detail = parser.scrap(shared.raw(), bill);
                        if (bill.status().equals(detail.info().status())) {
                            return new ScrapModels.Source(detail.info(), detail.lines(), shared.fetchedAt(), true);
                        }
                    } catch (ApiException error) {
                        if (!"MANYIBAO_INVALID_SCRAP_DATA".equals(error.code())) throw error;
                    }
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
            int inserted = documents.cache(account.ownerId(), account.id(), bill.id(), fetched.rawResponseJson());
            var saved = documents.cached(account.ownerId(), account.id(), bill.id());
            if (saved == null || saved.rawDetailJson() == null) {
                throw mismatch();
            }
            if (inserted == 0) {
                // 其他进程可能先完成同一条明细，使用已保存原件，避免把竞争误报为上游错误。
                return source(saved, true);
            }
            sharedCache.save(Kind.SCRAP,identity,fetched.rawResponseJson(),cacheKey(bill));
            return source(saved, false);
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
