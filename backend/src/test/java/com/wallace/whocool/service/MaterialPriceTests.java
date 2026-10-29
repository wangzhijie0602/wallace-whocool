package com.wallace.whocool.service;

import com.wallace.whocool.vo.InventoryModels;
import com.wallace.whocool.vo.ScrapModels;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.mock;

class MaterialPriceTests {
    @Test void cachedLinesReadWithoutAnEstimateFlagAndIgnoreTheRetiredField() {
        var json=tools.jackson.databind.json.JsonMapper.builder().build();
        for(String extra:List.of("",",\"estimated\":false")) {
            var line=json.readValue("{\"id\":\"1\",\"materialId\":\"110\",\"code\":\"M1\",\"name\":\"鸡肉\",\"unit\":\"千克\",\"quantity\":\"2\",\"price\":\"3\",\"amount\":\"6\""+extra+"}",ScrapModels.Line.class);
            assertThat(line.price()).isEqualByComparingTo("3");
            assertThat(json.writeValueAsString(line)).doesNotContain("estimated");
        }
    }
    @Test void pricesConvertOnlyCompatibleUnitsAndRemainWithinLedgerPrecision() {
        var price=new MaterialPriceService.Price("M1","克",new BigDecimal("0.012"));
        assertThat(MaterialPriceService.inUnit(price,"千克")).isEqualByComparingTo("12");
        assertThat(MaterialPriceService.inUnit(price,"g")).isEqualByComparingTo("0.012");
        assertThat(MaterialPriceService.inUnit(price,"箱")).isNull();
        assertThat(MaterialUnits.factor("ml","升")).isEqualByComparingTo("0.001");
        assertThat(MaterialUnits.factor("片","个")).isNull();
        assertThat(MaterialPriceService.inUnit(new MaterialPriceService.Price("M1","千克",new BigDecimal("0.00000001")),"克")).isNull();
    }
    MaterialPriceService service() {
        return new MaterialPriceService(mock(JdbcTemplate.class),new DemandSummaryCalculator()) {
            @Override public Map<String,Price> prices() {return Map.of("M1",new Price("M1","克",new BigDecimal("0.012")));}
        };
    }
    ScrapModels.Source source(String status,BigDecimal price,BigDecimal amount,String unit) {
        var detail=new ScrapModels.Detail(new ScrapModels.Bill("1","101","门店","BF1",LocalDate.of(2026,10,29),status,"",null),
            List.of(new ScrapModels.Line("1","110","M1","鸡肉",unit,new BigDecimal("2"),price,amount)),null);
        return new ScrapModels.Source(detail.info(),detail.lines(),OffsetDateTime.now(),false);
    }
    @Test void pendingEstimatesUseReferencePricesWithoutChangingOriginalLines() {
        var original=source("approving",BigDecimal.ZERO,BigDecimal.ZERO,"千克");
        var result=service().fillScrap(List.of(original)).getFirst();
        assertThat(original.lines().getFirst().price()).isNull();
        assertThat(result.lines().getFirst().price()).isEqualByComparingTo("12");
        assertThat(result.lines().getFirst().amount()).isEqualByComparingTo("24");
        assertThat(ScrapService.summarizeSources(List.of(result)).goods().getFirst().amount()).isEqualByComparingTo("24");
    }
    @Test void originalAmountsAndZeroPricesTakePrecedenceAndUnknownUnitsRemainEmpty() {
        var actual=service().fillScrap(List.of(source("approved",null,new BigDecimal("10"),"千克"))).getFirst().lines().getFirst();
        assertThat(actual.price()).isEqualByComparingTo("5");
        var zero=service().fillScrap(List.of(source("approved",BigDecimal.ZERO,BigDecimal.ZERO,"千克"))).getFirst().lines().getFirst();
        assertThat(zero.price()).isZero();
        assertThat(service().fillScrap(List.of(source("approving",null,null,"箱"))).getFirst().lines().getFirst().price()).isNull();
    }
    @Test void ledgerUsesFallbackWithoutWritingItIntoManualInputsAndHonorsManualZero() {
        var material=new InventoryModels.Material(0,"M1","鸡肉","千克",new BigDecimal("10"),null,null,null);
        var inputs=Map.of("C",BigDecimal.ZERO,"E",BigDecimal.ZERO,"G",new BigDecimal("8"));
        var row=new InventoryCalculator().row(material,inputs,new BigDecimal("12"));
        assertThat(row.calculated().get("P")).isEqualByComparingTo("-24");assertThat(row.inputs()).doesNotContainKey("O");
        var manual=new HashMap<>(inputs);manual.put("O",BigDecimal.ZERO);
        assertThat(new InventoryCalculator().row(material,manual,new BigDecimal("12")).calculated().get("P")).isZero();
    }
    @Test void onlyNonPendingDetailsWithOriginalPricesAreCacheable() {
        var priced=source("approved",new BigDecimal("3"),null,"千克");
        assertThat(new ScrapModels.Detail(priced.info(),priced.lines(),null).cacheable()).isTrue();
        var missing=source("approved",null,new BigDecimal("6"),"千克");
        assertThat(new ScrapModels.Detail(missing.info(),missing.lines(),null).cacheable()).isFalse();
        var pending=source("approving",new BigDecimal("3"),null,"千克");
        assertThat(new ScrapModels.Detail(pending.info(),pending.lines(),null).cacheable()).isFalse();
    }
}
