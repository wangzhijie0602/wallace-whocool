package com.wallace.whocool.service;

import com.wallace.whocool.vo.ScrapModels;
import java.math.BigDecimal;
import java.time.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class ScrapSummaryTests {
    ScrapModels.Line line(String material,String unit,String qty,String price,String amount) {
        return new ScrapModels.Line("1",material,"M1","鸡肉",unit,new BigDecimal(qty),price==null?null:new BigDecimal(price),amount==null?null:new BigDecimal(amount));
    }
    ScrapModels.Source source(boolean cached,ScrapModels.Line... lines) {
        return new ScrapModels.Source(new ScrapModels.Bill("1","101","门店","BF1",LocalDate.of(2026,10,29),"approved","",null),List.of(lines),OffsetDateTime.now(),cached);
    }
    @Test void categoryIdsAndUnitsSeparateQuantitiesAndMissingMoneyDoesNotBecomeZero() {
        var result=ScrapService.summarizeSources(List.of(source(true,line("1","份","0.1","2",null),line("1","份","0.2",null,"0.4")),
            source(false,line("1","箱","3",null,null),line("2","份","1",null,"5"))));
        assertThat(result.goods()).hasSize(3);
        assertThat(result.goods().getFirst().quantity()).isEqualByComparingTo("0.3");
        assertThat(result.goods().getFirst().amount()).isEqualByComparingTo("0.6");
        assertThat(result.goods().get(1).amount()).isNull();
        assertThat(result.goods().get(1).missingAmountLines()).isEqualTo(1);
        assertThat(result.cachedCount()).isEqualTo(1);assertThat(result.fetchedCount()).isEqualTo(1);
        assertThat(result.lineCount()).isEqualTo(4);
    }
    @Test void aMissingAmountHidesTheIncompleteGroupTotalAndSourceMoneyTakesPrecedence() {
        var result=ScrapService.summarizeSources(List.of(source(false,line("1","份","1","9","2"),line("1","份","1",null,null))));
        assertThat(result.goods().getFirst().amount()).isNull();
        var complete=ScrapService.summarizeSources(List.of(source(false,line("1","份","1","9","2"))));
        assertThat(complete.goods().getFirst().amount()).isEqualByComparingTo("2");
    }
    @Test void pendingMoneyCannotBecomeZeroOrBeInferredAndApprovedZeroRemainsValid() {
        var pending=new ScrapModels.Bill("2","101","门店","BF2",LocalDate.of(2026,10,29),"approving","",BigDecimal.ZERO);
        assertThat(pending.amount()).isNull();
        assertThat(ScrapModels.Bill.awaitingAmounts("审核中")).isTrue();
        assertThat(ScrapModels.Bill.awaitingAmounts("督导审批中")).isFalse();
        var pendingDetail=new ScrapModels.Detail(pending,List.of(line("1","份","1","5","0")),null);
        var pendingSource=new ScrapModels.Source(pending,pendingDetail.lines(),OffsetDateTime.now(),false);
        assertThat(pendingSource.lines().getFirst().price()).isNull();
        var mixed=ScrapService.summarizeSources(List.of(source(true,line("1","份","2","3","6")),pendingSource));
        assertThat(mixed.goods().getFirst().quantity()).isEqualByComparingTo("3");
        assertThat(mixed.goods().getFirst().amount()).isNull();
        assertThat(mixed.goods().getFirst().missingAmountLines()).isEqualTo(1);
        var approvedZero=ScrapService.summarizeSources(List.of(source(false,line("1","份","1","0","0"))));
        assertThat(approvedZero.goods().getFirst().amount()).isEqualByComparingTo("0");
    }
}
