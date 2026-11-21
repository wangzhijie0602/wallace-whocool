package com.wallace.whocool.service;

import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.vo.ScrapModels;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** 审核中单据的选择身份只短期保留在内存，账号凭据变更后立即失效。 */
@Component
public class ScrapListings {
    private static final Duration LISTING_TTL = Duration.ofHours(12);
    private static final int MAX_ENTRIES = 50_000;
    private record Key(long owner,long account,String id) { }
    private record Entry(String username,String credentials,ScrapModels.Bill bill,Instant expires) { }
    private final Map<Key, Entry> entries = new LinkedHashMap<>(128, 0.75f, true);

    /** 发布本次获取的选择身份，超出容量时淘汰最久未访问的单据。 */
    public synchronized void remember(ManyibaoAccount account, List<ScrapModels.Bill> bills) {
        var now = Instant.now();
        entries.values().removeIf(entry -> !entry.expires().isAfter(now));
        for (var bill : bills) {
            entries.put(new Key(account.ownerId(), account.id(), bill.id()),
                    new Entry(account.username(), account.passwordCiphertext(), bill, now.plus(LISTING_TTL)));
        }
        while (entries.size() > MAX_ENTRIES) {
            entries.remove(entries.keySet().iterator().next());
        }
    }

    /** 仅返回当前账号和凭据下仍有效的选择身份，未找到或已失效时返回 {@code null}。 */
    public synchronized ScrapModels.Bill get(ManyibaoAccount account,String id) {
        var key=new Key(account.ownerId(),account.id(),id);
        var entry=entries.get(key);
        if(entry==null) return null;
        if(!entry.expires().isAfter(Instant.now()) || !entry.username().equals(account.username())
                || !entry.credentials().equals(account.passwordCiphertext())) { entries.remove(key);return null; }
        return entry.bill();
    }
}
