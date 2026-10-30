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
        var categoryRows=new TreeMap<String,List<SalesModels.Row>>();
        var categoryTotals=new TreeMap<String,Map<Key,BigDecimal>>();
        var categoryDetails=new TreeMap<String,List<SalesModels.Consumption>>();
        for(var row:rows) {
            var product=products.get(row.code());
            String label=product==null || product.status()==null ? "" : product.status().strip().replaceFirst("^_","");
            // 标签与配方完整性相互独立；缺配方也保留分类销量，耗用问题统一进入待完善。
            if(!label.isBlank()) categoryRows.computeIfAbsent(label,key->new ArrayList<>()).add(row);
            String reason=null;
            if(product==null) reason="商品编码未匹配";
            else if(product.ingredients().isEmpty()) reason="未填写原料配方";
            else if(product.ingredients().stream().anyMatch(line->line.unit()==null || line.unit().isBlank())) reason="配方原材料单位待完善";
            if(reason!=null) { issues.add(new SalesModels.Issue(row.code(),row.name(),row.quantity(),reason));continue; }
            for(var line:product.ingredients()) {
                BigDecimal quantity=row.quantity().multiply(line.quantity());
                totals.merge(new Key(line.code(),line.name(),line.unit()),quantity,BigDecimal::add);
                var detail=new SalesModels.Consumption(row.code(),row.name(),row.quantity(),line.code(),line.name(),line.unit(),line.quantity(),quantity);
                details.add(detail);
                if(!label.isBlank()) {
                    categoryTotals.computeIfAbsent(label,key->new LinkedHashMap<>()).merge(new Key(line.code(),line.name(),line.unit()),quantity,BigDecimal::add);
                    categoryDetails.computeIfAbsent(label,key->new ArrayList<>()).add(detail);
                }
            }
        }
        var categories=categoryRows.entrySet().stream().map(entry->new SalesModels.Category(entry.getKey(),List.copyOf(entry.getValue()),
                materials(categoryTotals.getOrDefault(entry.getKey(),Map.of())),List.copyOf(categoryDetails.getOrDefault(entry.getKey(),List.of())))).toList();
        return new SalesModels.Usage(materials(totals),List.copyOf(details),List.copyOf(issues),categories);
    }
    private static List<SalesModels.Material> materials(Map<Key,BigDecimal> totals) {
        return totals.entrySet().stream().sorted(Comparator.comparing((Map.Entry<Key,BigDecimal> entry)->entry.getKey().code()).thenComparing(entry->entry.getKey().unit()))
            .map(entry->new SalesModels.Material(entry.getKey().code(),entry.getKey().name(),entry.getKey().unit(),entry.getValue())).toList();
    }
}
