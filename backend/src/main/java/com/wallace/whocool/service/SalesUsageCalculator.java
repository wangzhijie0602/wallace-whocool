package com.wallace.whocool.service;

import java.math.BigDecimal;
import java.util.*;
import com.wallace.whocool.vo.SalesModels;

/** 商品编码精确匹配；不混合不同物料编码或单位，不将缺配方默认为零。 */
public final class SalesUsageCalculator {
    private SalesUsageCalculator() { }
    public record Ingredient(String code,String name,String unit,BigDecimal quantity) { }
    public record Product(String status,List<Ingredient> ingredients) { }
    private record Key(String code,String name,String unit) { }
    public static SalesModels.Usage calculate(List<SalesModels.Row> rows,Map<String,Product> products) {
        var totals=new LinkedHashMap<Key,BigDecimal>();
        var details=new ArrayList<SalesModels.Consumption>();
        var issues=new ArrayList<SalesModels.Issue>();
        for(var row:rows) {
            var product=products.get(row.code());
            String reason=null;
            if(product==null) reason="商品编码未匹配";
            else if(product.status()!=null && !product.status().isBlank()) reason="特殊分类："+product.status().replaceFirst("^_","")+"，不计耗用";
            else if(product.ingredients().isEmpty()) reason="未填写原料配方";
            else if(product.ingredients().stream().anyMatch(line->line.unit()==null || line.unit().isBlank())) reason="配方原材料单位待完善";
            if(reason!=null) { issues.add(new SalesModels.Issue(row.code(),row.name(),row.quantity(),reason));continue; }
            for(var line:product.ingredients()) {
                BigDecimal quantity=row.quantity().multiply(line.quantity());
                totals.merge(new Key(line.code(),line.name(),line.unit()),quantity,BigDecimal::add);
                details.add(new SalesModels.Consumption(row.code(),row.name(),row.quantity(),line.code(),line.name(),line.unit(),line.quantity(),quantity));
            }
        }
        var materials=totals.entrySet().stream().sorted(Comparator.comparing((Map.Entry<Key,BigDecimal> entry)->entry.getKey().code()).thenComparing(entry->entry.getKey().unit()))
            .map(entry->new SalesModels.Material(entry.getKey().code(),entry.getKey().name(),entry.getKey().unit(),entry.getValue())).toList();
        return new SalesModels.Usage(materials,List.copyOf(details),List.copyOf(issues));
    }
}
