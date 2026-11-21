package com.wallace.whocool;

import com.wallace.whocool.service.DemandSummaryCalculator;
import com.wallace.whocool.vo.DemandModels;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class DemandSummaryCalculatorTests {
    final DemandSummaryCalculator calculator=new DemandSummaryCalculator();
    BigDecimal decimal(String value){return value==null?null:new BigDecimal(value);}
    DemandModels.Line priced(String id,String unit,String quantity,String price,String amount) {
        return new DemandModels.Line(id,"D1","货物","规格",unit,decimal(quantity),null,decimal(price),decimal(amount));
    }
    @Test void individualPriceUsesConvertedPieceQuantityAndActualAmount() {
        var chicken=new DemandModels.Conversion("D1","M1","西装鸡","只","箱",decimal("18"),"只");
        var result=calculator.summarize(List.of(source("1",true,priced("a","箱","3","141.93","425.79"))),List.of(chicken)).goods().getFirst();
        assertThat(result.mapping().quantity()).isEqualByComparingTo("54");
        assertThat(result.unitPrice()).isEqualByComparingTo("7.885");
        var mixed=calculator.summarize(List.of(source("1",true,priced("a","箱","1","100","100"),priced("b","箱","3","120","360"))),
            List.of(new DemandModels.Conversion("D1","M1","物品","个","箱",decimal("10"),"个"))).goods().getFirst();
        assertThat(mixed.unitPrice()).isEqualByComparingTo("11.5");
    }
    @Test void individualPriceRequiresKnownNonzeroStandardQuantityAndCompleteCost() {
        var chicken=new DemandModels.Conversion("D1","M1","西装鸡","只","箱",decimal("18"),"只");
        assertThat(calculator.summarize(List.of(source("1",true,priced("a","箱","1","100","100"))),List.of()).goods().getFirst().unitPrice()).isNull();
        assertThat(calculator.summarize(List.of(source("1",true,priced("a","箱","0","100","0"))),List.of(chicken)).goods().getFirst().unitPrice()).isNull();
        assertThat(calculator.summarize(List.of(source("1",true,priced("a","箱","1",null,null))),List.of(chicken)).goods().getFirst().unitPrice()).isNull();
        assertThat(calculator.summarize(List.of(source("1",true,priced("a","箱","1","0","0"))),List.of(chicken)).goods().getFirst().unitPrice()).isEqualByComparingTo("0");
    }
    @Test void individualPriceUsesRestoredQuantityForRoundedDeliveryFractions() {
        var relation=new DemandModels.Conversion("D1","M1","糖浆","克","箱",decimal("6000"),"克");
        var line=new DemandModels.Line("a","D1","糖浆","1L/瓶*6瓶/箱","箱",decimal("0.3333"),null,decimal("88.08880888"),decimal("29.36"));
        var result=calculator.summarize(List.of(source("1",true,line)),List.of(relation)).goods().getFirst();
        assertThat(result.mapping().quantity()).isEqualByComparingTo("2000");
        assertThat(result.unitPrice()).isEqualByComparingTo("0.01468");
    }
    @Test void commonNativePriceAndActualAmountRetainExactDecimals() {
        var result=calculator.summarize(List.of(source("1",true,
            priced("a","箱","0.3333","88.08880888","29.3600"),
            priced("b","箱","0.3333","88.08880888","29.3600"))),List.of()).goods().getFirst();
        assertThat(result.price()).isEqualByComparingTo("88.08880888");
        assertThat(result.amount()).isEqualByComparingTo("58.7200");
        assertThat(result.priceVaries()).isFalse();
    }
    @Test void mixedPricesUseWeightedAmountAndNeverMixDeliveryUnits() {
        var result=calculator.summarize(List.of(source("1",true,priced("a","箱","1","100","100")),
            source("2",true,priced("b","箱","3","120","360"),priced("c","包","1","5","5"))),List.of());
        var box=result.goods().stream().filter(row->row.unit().equals("箱")).findFirst().orElseThrow();
        assertThat(box.price()).isEqualByComparingTo("115");
        assertThat(box.amount()).isEqualByComparingTo("460");assertThat(box.priceVaries()).isTrue();
        assertThat(result.goods().stream().filter(row->row.unit().equals("包")).findFirst().orElseThrow().price()).isEqualByComparingTo("5");
    }
    @Test void missingPriceCanUseAmountAndMissingAmountCanUseExactPriceTimesQuantity() {
        var derived=calculator.summarize(List.of(source("1",true,priced("a","箱","3",null,"1"))),List.of()).goods().getFirst();
        assertThat(derived.price()).isEqualByComparingTo("0.33333333");
        var amount=calculator.summarize(List.of(source("1",true,priced("a","箱","0.1","0.2",null))),List.of()).goods().getFirst();
        assertThat(amount.amount()).isEqualByComparingTo("0.02");
    }
    @Test void missingMoneyIsNotAPartialSumAndZeroQuantityNeverDividesByZero() {
        var unknown=calculator.summarize(List.of(source("1",true,priced("a","箱","1","10","10"),priced("b","箱","1",null,null))),List.of()).goods().getFirst();
        assertThat(unknown.price()).isNull();assertThat(unknown.amount()).isNull();
        var zero=calculator.summarize(List.of(source("1",true,priced("a","箱","0",null,"0"))),List.of()).goods().getFirst();
        assertThat(zero.price()).isNull();assertThat(zero.amount()).isEqualByComparingTo("0");
    }
    DemandModels.Line line(String id,String code,String unit,String quantity){return new DemandModels.Line(id,code,"货物"+code,"规格",unit,decimal(quantity),null,null,null);}
    DemandModels.Source source(String id,boolean cached,DemandModels.Line... lines){
        var info=new DemandModels.Delivery(id,"101","门店","PS"+id,"YH001",LocalDate.of(2026,10,27),"9","供应商","YQS");
        return new DemandModels.Source(info,OffsetDateTime.now(),cached,List.of(lines));
    }
    @Test void exactDecimalSumsRemainSeparatedByCodeAndUnitAndIncludeAllSelectedSources(){
        var result=calculator.summarize(List.of(source("1",false,line("a","D1","箱","0.1")),source("2",true,line("b","D1","箱","0.2"),line("c","D1","袋","7"))),List.of());
        assertThat(result.orderCount()).isEqualTo(1);assertThat(result.deliveryCount()).isEqualTo(2);assertThat(result.lineCount()).isEqualTo(3);
        assertThat(result.cachedCount()).isEqualTo(1);assertThat(result.fetchedCount()).isEqualTo(1);
        assertThat(result.goods()).hasSize(2);
        assertThat(result.goods().stream().filter(row->row.unit().equals("箱")).findFirst().orElseThrow().quantity()).isEqualByComparingTo("0.3");
        assertThat(result.goods()).allSatisfy(row->assertThat(row.mapping().status()).isEqualTo("配送编码未匹配"));
    }
    @Test void deliveryFactorsConvertMassButNeverGuessCountUnits(){
        var relations=List.of(new DemandModels.Conversion("D1","M1","鸡肉","克","箱",decimal("2.5"),"千克"),
            new DemandModels.Conversion("D2","M1","鸡肉","克","袋",decimal("500"),"克"),
            new DemandModels.Conversion("D3","M2","计数物料","个","箱",decimal("10"),"片"));
        var result=calculator.summarize(List.of(source("1",false,line("a","D1","箱","2"),line("b","D2","袋","3"),line("c","D3","箱","1"))),relations);
        assertThat(result.stock().stream().filter(row->row.code().equals("M1")).findFirst().orElseThrow().quantity()).isEqualByComparingTo("6500");
        var missing=result.stock().stream().filter(row->row.code().equals("M2")).findFirst().orElseThrow();
        assertThat(missing.quantity()).isNull();assertThat(missing.issueLines()).isEqualTo(1);
    }
    @Test void missingQuantitiesAndUnitMismatchesNeverBecomePartialOrInventedZeroTotals(){
        var relation=new DemandModels.Conversion("D1","M1","物料","克","箱",decimal("10"),"克");
        var result=calculator.summarize(List.of(source("1",false,line("a","D1","箱","2"),line("b","D1","箱",null),line("c","D1","袋","3"))),List.of(relation));
        var box=result.goods().stream().filter(row->row.unit().equals("箱")).findFirst().orElseThrow();
        assertThat(box.quantity()).isNull();assertThat(box.missingQuantityLines()).isEqualTo(1);
        assertThat(result.stock().getFirst().quantity()).isNull();assertThat(result.stock().getFirst().issueLines()).isEqualTo(2);
    }
    @Test void sameCodeMatchesEachDeliveryUnitIndependentlyAndBothConvertToStock() {
        var relations=List.of(new DemandModels.Conversion("D1","M1","腿肉","片","箱",decimal("150"),"片"),
            new DemandModels.Conversion("D1","M1","腿肉","片","包",decimal("25"),"片"));
        var result=calculator.summarize(List.of(source("1",true,line("a","D1","箱","2"),line("b","D1","包","3"))),relations);
        assertThat(result.goods()).hasSize(2);
        assertThat(result.goods()).allSatisfy(row->assertThat(row.mapping().status()).isEqualTo("已匹配"));
        assertThat(result.goods().stream().filter(row->row.unit().equals("箱")).findFirst().orElseThrow().mapping().quantity()).isEqualByComparingTo("300");
        assertThat(result.goods().stream().filter(row->row.unit().equals("包")).findFirst().orElseThrow().mapping().quantity()).isEqualByComparingTo("75");
        assertThat(result.stock().getFirst().quantity()).isEqualByComparingTo("375");
        var absent=calculator.summarize(List.of(source("2",true,line("c","D1","袋","1"))),relations);
        assertThat(absent.goods().getFirst().mapping().status()).startsWith("配送单位不一致：");
    }
    @Test
    void unmatchedUnitDoesNotAssignStockWhenExistingUnitsReferToDifferentMaterials() {
        var relations = List.of(
                new DemandModels.Conversion("D1", "M1", "腿肉", "片", "箱", decimal("150"), "片"),
                new DemandModels.Conversion("D1", "M2", "鸡肉", "片", "包", decimal("25"), "片"));
        var input = source("1", false, line("a", "D1", "袋", "1"));
        var result = calculator.summarize(List.of(input), relations);

        var mapping = result.goods().getFirst().mapping();
        assertThat(mapping.status()).startsWith("配送单位不一致：");
        assertThat(mapping.materialCode()).isEmpty();
        assertThat(mapping.quantity()).isNull();
        assertThat(result.stock()).isEmpty();
    }

    DemandModels.Line packed(String id,String code,String specification,String quantity) {
        return new DemandModels.Line(id,code,"货物",specification,"箱",decimal(quantity),null,null,null);
    }
    @Test void roundedBoxFractionsRestoreIntegerPackagesWithoutChangingSourceQuantities() {
        var syrup=new DemandModels.Conversion("221113","221113","糖浆","克","箱",decimal("6000"),"克");
        var book=new DemandModels.Conversion("281351","281351","便签本","本","箱",decimal("360"),"本");
        var result=calculator.summarize(List.of(source("1",true,packed("a","221113","1L/瓶*6瓶/箱","0.3333"),
            packed("b","281351","15本/盒，24盒/箱","0.0417"))),List.of(syrup,book));
        var sugar=result.goods().stream().filter(row->row.code().equals("221113")).findFirst().orElseThrow();
        assertThat(sugar.quantity()).isEqualByComparingTo("0.3333");
        assertThat(sugar.mapping().quantity()).isEqualByComparingTo("2000");
        assertThat(sugar.mapping().correction()).contains("2瓶");
        assertThat(result.goods().stream().filter(row->row.code().equals("281351")).findFirst().orElseThrow().mapping().quantity()).isEqualByComparingTo("15");
        assertThat(result.sources().getFirst().lines().getFirst().quantity()).isEqualByComparingTo("0.3333");
    }
    @Test void perLinePackagingCorrectionAddsExactlyAcrossSelectedBillsAndStock() {
        var relation=new DemandModels.Conversion("D1","M1","糖浆","克","箱",decimal("6000"),"克");
        var result=calculator.summarize(List.of(source("1",true,packed("a","D1","1L/瓶*6瓶/箱","0.3333")),
            source("2",true,packed("b","D1","1L/瓶*6瓶/箱","0.3333"))),List.of(relation));
        assertThat(result.goods().getFirst().quantity()).isEqualByComparingTo("0.6666");
        assertThat(result.goods().getFirst().mapping().quantity()).isEqualByComparingTo("4000");
        assertThat(result.stock().getFirst().quantity()).isEqualByComparingTo("4000");
    }
    @Test void noPackagingGuessWhenFractionIsRealCoarseUnknownOrOutsideRoundingTolerance() {
        var relation=new DemandModels.Conversion("D1","M1","糖浆","克","箱",decimal("6000"),"克");
        for(var line:List.of(packed("a","D1","未知规格","0.3333"),packed("b","D1","7瓶/箱","0.3333"),
                packed("c","D1","6瓶/箱","0.33331"),packed("d","D1","6瓶/箱","0.3"),
                packed("e","D1","50000张/箱","0.3333"),packed("f","D1","6瓶/箱；12瓶/箱","0.3333"),
                packed("g","D1","6瓶/箱","0.33330000"))) {
            var mapping=calculator.summarize(List.of(source("1",true,line)),List.of(relation)).goods().getFirst().mapping();
            assertThat(mapping.quantity()).isEqualByComparingTo(line.quantity().multiply(decimal("6000")));
            assertThat(mapping.correction()).isEmpty();
        }
    }
}
