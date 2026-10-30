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
    @Test void missingProductRecipeUnitAndSpecialStatusAreExplicitAndNeverPartiallyCounted() {
        var products=Map.of("empty",new SalesUsageCalculator.Product(null,List.of()),
            "unit",new SalesUsageCalculator.Product(null,List.of(ingredient("M1","物料","克","1"),ingredient("M2","物料",null,"1"))),
            "gift",new SalesUsageCalculator.Product("_礼品",List.of(ingredient("M1","物料","克","1"))));
        var result=SalesUsageCalculator.calculate(List.of(row("missing","3"),row("empty","2"),row("unit","1"),row("gift","4")),products);
        assertThat(result.materials()).isEmpty();assertThat(result.details()).isEmpty();
        assertThat(result.issues()).extracting(SalesModels.Issue::reason).containsExactly("商品编码未匹配","未填写原料配方","配方原材料单位待完善","特殊分类：礼品，不计耗用");
    }
    @Test void emptySalesAndZeroQuantityRemainValid() {
        assertThat(SalesUsageCalculator.calculate(List.of(),Map.of()).materials()).isEmpty();
        var result=SalesUsageCalculator.calculate(List.of(row("001","0")),Map.of("001",new SalesUsageCalculator.Product(null,List.of(ingredient("M1","原料","克","2")))));
        assertThat(result.materials().getFirst().quantity()).isZero();assertThat(result.issues()).isEmpty();
    }
}
