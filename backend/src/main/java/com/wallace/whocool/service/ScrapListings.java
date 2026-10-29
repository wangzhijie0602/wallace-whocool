package com.wallace.whocool.service;

import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.vo.ScrapModels;
import java.time.Instant;
import java.util.*;
import org.springframework.stereotype.Component;

/** 审核中单据的选择身份只短期保留在内存，账号凭据变更后立即失效。 */
@Component
public class ScrapListings {
    private record Key(long owner,long account,String id) { }
    private record Entry(String username,String credentials,ScrapModels.Bill bill,Instant expires) { }
    private final Map<Key,Entry> entries=new LinkedHashMap<>(128,.75f,true);
    public synchronized void remember(ManyibaoAccount account,List<ScrapModels.Bill> bills) {
        var now=Instant.now();
        entries.values().removeIf(entry->!entry.expires().isAfter(now));
        for(var bill:bills) entries.put(new Key(account.ownerId(),account.id(),bill.id()),
            new Entry(account.username(),account.passwordCiphertext(),bill,now.plusSeconds(43200)));
        while(entries.size()>50000) entries.remove(entries.keySet().iterator().next());
    }
    public synchronized ScrapModels.Bill get(ManyibaoAccount account,String id) {
        var key=new Key(account.ownerId(),account.id(),id);
        var entry=entries.get(key);
        if(entry==null) return null;
        if(!entry.expires().isAfter(Instant.now()) || !entry.username().equals(account.username())
                || !entry.credentials().equals(account.passwordCiphertext())) { entries.remove(key);return null; }
        return entry.bill();
    }
}
