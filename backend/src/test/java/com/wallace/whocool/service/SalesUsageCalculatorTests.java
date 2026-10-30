package com.wallace.whocool.service;

import java.math.BigDecimal;
import java.util.*;
import com.wallace.whocool.vo.SalesModels;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class SalesUsageCalculatorTests {
    SalesModels.Row row(String code,String quantity) {return new SalesModels.Row(code,"销售名称",new BigDecimal(quantity));}
    SalesUsageCalculator.Ingredient ingredient(String code,String name,String unit,String amount) {
        return new SalesUsageCalculator.Ingredient(code,name,unit,new BigDecimal(amount));
    }
    @Test void exactMultiplicationIncludesDuplicateRowsReturnsAndSeparatesCodesAndUnits() {
        var products=Map.of("001",new SalesUsageCalculator.Product(null,List.of(ingredient("M1","同名物料","克","0.12345678"),ingredient("M2","同名物料","个","2"))));
        var result=SalesUsageCalculator.calculate(List.of(row("001","3"),row("001","-0.5")),products);
        assertThat(result.materials()).hasSize(2);
        assertThat(result.materials().getFirst().quantity()).isEqualByComparingTo("0.30864195");
        assertThat(result.materials().get(1).quantity()).isEqualByComparingTo("5");
        assertThat(result.details()).hasSize(4);assertThat(result.issues()).isEmpty();
    }
    @Test void missingRecipesAreUnifiedWhileTaggedRecipesStillConsume() {
        var products=Map.of("empty",new SalesUsageCalculator.Product(null,List.of()),
            "unit",new SalesUsageCalculator.Product(null,List.of(ingredient("M1","物料","克","1"),ingredient("M2","物料",null,"1"))),
            "gift",new SalesUsageCalculator.Product("_礼品",List.of(ingredient("M1","物料","克","1"))));
        var result=SalesUsageCalculator.calculate(List.of(row("missing","3"),row("empty","2"),row("unit","1"),row("gift","4")),products);
        assertThat(result.materials().getFirst().quantity()).isEqualByComparingTo("4");
        assertThat(result.details()).hasSize(1);
        assertThat(result.categories()).extracting(SalesModels.Category::label).containsExactly("礼品");
        assertThat(result.categories().getFirst().materials().getFirst().quantity()).isEqualByComparingTo("4");
        assertThat(result.issues()).extracting(SalesModels.Issue::reason).containsExactly("商品编码未匹配","未填写原料配方","配方原材料单位待完善");
    }
    @Test void labelsHaveIndependentSalesAndConsumptionWithoutDoubleCountingTotals() {
        var products=Map.of("gift",new SalesUsageCalculator.Product("_礼品",List.of(ingredient("M1","原料","克","1.5"))),
            "bag",new SalesUsageCalculator.Product("_包材",List.of(ingredient("M1","原料","克","0.25"))),
            "normal",new SalesUsageCalculator.Product(null,List.of(ingredient("M1","原料","克","2"))));
        var result=SalesUsageCalculator.calculate(List.of(row("gift","3"),row("gift","-1"),row("bag","4"),row("normal","1")),products);
        assertThat(result.materials().getFirst().quantity()).isEqualByComparingTo("6");
        assertThat(result.categories()).extracting(SalesModels.Category::label).containsExactlyInAnyOrder("礼品","包材");
        var gift=result.categories().stream().filter(category->category.label().equals("礼品")).findFirst().orElseThrow();
        assertThat(gift.rows()).hasSize(2);assertThat(gift.details()).hasSize(2);
        assertThat(gift.materials().getFirst().quantity()).isEqualByComparingTo("3");
        assertThat(result.details()).hasSize(4);assertThat(result.issues()).isEmpty();
    }
    @Test void unrecognizedAndUnconfiguredRecipesIncludingTaggedOnesShareOneIssuesList() {
        var products=Map.of("empty",new SalesUsageCalculator.Product(null,List.of()),
            "gift",new SalesUsageCalculator.Product("_礼品",List.of()),
            "unrecorded",new SalesUsageCalculator.Product("_无需记录",List.of()));
        var result=SalesUsageCalculator.calculate(List.of(row("unknown","1"),row("empty","2"),row("gift","3"),row("unrecorded","4")),products);
        assertThat(result.categories()).extracting(SalesModels.Category::label).containsExactlyInAnyOrder("礼品","无需记录");
        assertThat(result.categories()).allSatisfy(category->{
            assertThat(category.rows()).hasSize(1);
            assertThat(category.materials()).isEmpty();assertThat(category.details()).isEmpty();
        });
        assertThat(result.materials()).isEmpty();
        assertThat(result.issues()).extracting(SalesModels.Issue::code).containsExactly("unknown","empty","gift","unrecorded");
    }

    @Test void taggedCategoryKeepsMissingAndIncompleteRecipesAlongsideValidConsumption() {
        var products=Map.of("gift",new SalesUsageCalculator.Product("_礼品",List.of()),
            "incomplete",new SalesUsageCalculator.Product("_礼品",List.of(ingredient("M1","原料",null,"2"))),
            "complete",new SalesUsageCalculator.Product("_礼品",List.of(ingredient("M1","原料","个","2"))),
            "bag",new SalesUsageCalculator.Product("_料包",List.of()));
        var result=SalesUsageCalculator.calculate(List.of(row("gift","7"),row("incomplete","3"),row("complete","4"),row("bag","5")),products);
        assertThat(result.categories()).extracting(SalesModels.Category::label).containsExactlyInAnyOrder("礼品","料包");
        var gift=result.categories().stream().filter(category->category.label().equals("礼品")).findFirst().orElseThrow();
        assertThat(gift.rows()).hasSize(3);assertThat(gift.details()).hasSize(1);
        assertThat(gift.materials().getFirst().quantity()).isEqualByComparingTo("8");
        assertThat(result.materials().getFirst().quantity()).isEqualByComparingTo("8");
        assertThat(result.issues()).extracting(SalesModels.Issue::code).containsExactly("gift","incomplete","bag");
    }

    @Test void emptySalesAndZeroQuantityRemainValid() {
        assertThat(SalesUsageCalculator.calculate(List.of(),Map.of()).materials()).isEmpty();
        var result=SalesUsageCalculator.calculate(List.of(row("001","0")),Map.of("001",new SalesUsageCalculator.Product(null,List.of(ingredient("M1","原料","克","2")))));
        assertThat(result.materials().getFirst().quantity()).isZero();assertThat(result.issues()).isEmpty();
    }
}
