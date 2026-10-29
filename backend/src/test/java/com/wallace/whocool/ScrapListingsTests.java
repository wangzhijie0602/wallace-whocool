package com.wallace.whocool;

import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.service.ScrapListings;
import com.wallace.whocool.vo.ScrapModels;
import java.time.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class ScrapListingsTests {
    private ManyibaoAccount account(long owner,long id,String username,String credentials) {
        return new ManyibaoAccount(id,owner,username,credentials,"",OffsetDateTime.now(),OffsetDateTime.now());
    }
    @Test void transientSelectionsAreIsolatedByOwnerAccountAndCurrentCredentials() {
        var listings=new ScrapListings();
        var original=account(1,11,"store-a","encrypted-a");
        var bill=new ScrapModels.Bill("1001","101","门店","BF1001",LocalDate.of(2026,10,29),"approving","",null);
        listings.remember(original,List.of(bill));
        assertThat(listings.get(original,"1001")).isEqualTo(bill);
        assertThat(listings.get(account(2,11,"store-a","encrypted-a"),"1001")).isNull();
        assertThat(listings.get(account(1,12,"store-a","encrypted-a"),"1001")).isNull();
        assertThat(listings.get(account(1,11,"store-a","encrypted-b"),"1001")).isNull();
        assertThat(listings.get(original,"1001")).isNull();
        listings.remember(original,List.of(bill));
        assertThat(listings.get(account(1,11,"store-b","encrypted-a"),"1001")).isNull();
        assertThat(new ScrapListings().get(original,"1001")).isNull();
    }
}
