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
    @Test void onlyRecordedProductsConsumeWhileLabelsCountOnceWithoutRecipes() {
        var products=Map.of(
            "recorded",new SalesUsageCalculator.Product("已记录",List.of(ingredient("M1","原料","克","2"))),
            "gift",new SalesUsageCalculator.Product("_礼品",List.of()),
            "retired",new SalesUsageCalculator.Product("_已下架",List.of(ingredient("M1","原料","克","100"))),
            "bag",new SalesUsageCalculator.Product("_料包",List.of(ingredient("M1","原料",null,"3"))),
            "unrecorded",new SalesUsageCalculator.Product("未记录",List.of(ingredient("M1","原料","克","100"))),
            "empty",new SalesUsageCalculator.Product(null,List.of()),
            "unit",new SalesUsageCalculator.Product(null,List.of(ingredient("M1","原料",null,"1"))));
        var rows=List.of(row("recorded","3"),row("gift","3.25"),row("gift","-0.25"),row("retired","4"),row("bag","7"),row("unrecorded","2"),row("empty","1"),row("unit","1"),row("unknown","1"));
        var result=SalesUsageCalculator.calculate(rows,products);
        assertThat(result.materials()).hasSize(1);
        assertThat(result.materials().getFirst().quantity()).isEqualByComparingTo("6");
        assertThat(result.details()).extracting(SalesModels.Consumption::productCode).containsExactly("recorded");
        assertThat(result.categories()).extracting(SalesModels.Category::label).containsExactlyInAnyOrder("礼品","已下架","料包");
        var gift=result.categories().stream().filter(category->category.label().equals("礼品")).findFirst().orElseThrow();
        assertThat(gift.rows()).hasSize(1);assertThat(gift.rows().getFirst().quantity()).isEqualByComparingTo("3");
        assertThat(result.issues()).extracting(SalesModels.Issue::code).containsExactly("unrecorded","empty","unit","unknown");
        assertThat(result.issues()).extracting(SalesModels.Issue::reason).containsExactly("未填写原料配方","未填写原料配方","配方原材料单位待完善","商品编码未匹配");
        assertThat(rows).hasSize(9);
    }
    @Test void everySpecialStatusBypassesRecipeValidationAndConsumption() {
        var products=new HashMap<String,SalesUsageCalculator.Product>();
        var rows=new ArrayList<SalesModels.Row>();
        for(String label:CatalogTables.SPECIAL_STATUSES) {
            products.put(label,new SalesUsageCalculator.Product(label,null));
            rows.add(row(label,"0"));
        }
        var result=SalesUsageCalculator.calculate(rows,products);
        assertThat(result.categories()).hasSize(CatalogTables.SPECIAL_STATUSES.size());
        assertThat(result.categories()).allSatisfy(category->assertThat(category.rows().getFirst().quantity()).isZero());
        assertThat(result.materials()).isEmpty();assertThat(result.details()).isEmpty();assertThat(result.issues()).isEmpty();
    }

    @Test void emptySalesAndZeroQuantityRemainValid() {
        assertThat(SalesUsageCalculator.calculate(List.of(),Map.of()).materials()).isEmpty();
        var result=SalesUsageCalculator.calculate(List.of(row("001","0")),Map.of("001",new SalesUsageCalculator.Product(null,List.of(ingredient("M1","原料","克","2")))));
        assertThat(result.materials().getFirst().quantity()).isZero();assertThat(result.issues()).isEmpty();
    }

    @Test
    void fixedScaleRecipePreservesSignificantDigitsAndSalesScale() {
        var products = Map.of("001", new SalesUsageCalculator.Product(null, List.of(
            ingredient("M1", "原料", "克", "100.00000000000000000000"),
            ingredient("M2", "辅料", "克", "0.12345678901234567890"),
            ingredient("M3", "调料", "克", "0.00000000000000000001"))));
        var result = SalesUsageCalculator.calculate(List.of(row("001", "2.50")), products);
        assertThat(result.details().getFirst().recipeQuantity().toPlainString()).isEqualTo("100");
        assertThat(result.details().getFirst().quantity().toPlainString()).isEqualTo("250.00");
        assertThat(result.details().get(1).recipeQuantity().toPlainString()).isEqualTo("0.1234567890123456789");
        assertThat(result.details().get(2).recipeQuantity().toPlainString()).isEqualTo("0.00000000000000000001");
    }
}
