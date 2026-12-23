package com.wallace.whocool.service;

import java.math.BigDecimal;
import java.util.*;
import com.wallace.whocool.vo.SalesModels;

/** 商品编码精确匹配；不混合不同物料编码或单位，不将缺配方默认为零。 */
public final class SalesUsageCalculator {
    private SalesUsageCalculator() { }
    /** 配方数量去除定点列填充的尾零，保留销量原有精度，避免耗用明细展示多余小数位。 */
    public record Ingredient(String code, String name, String unit, BigDecimal quantity) {
        public Ingredient {
            BigDecimal exact = quantity.stripTrailingZeros();
            quantity = exact.scale() < 0 ? exact.setScale(0) : exact;
        }
    }
    public record Product(String status,List<Ingredient> ingredients) { }
    private record Key(String code,String name,String unit) { }
    public static SalesModels.Usage calculate(List<SalesModels.Row> rows,Map<String,Product> products) {
        var totals=new LinkedHashMap<Key,BigDecimal>();
        var details=new ArrayList<SalesModels.Consumption>();
        var issues=new ArrayList<SalesModels.Issue>();
        var categoryRows=new TreeMap<String,Map<String,SalesModels.Row>>();
        for(var row:rows) {
            var product=products.get(row.code());
            String label=product==null || product.status()==null ? "" : product.status().strip().replaceFirst("^_","");
            // 每个商品只走一个统计分支：有标签直接汇总销量，不读取配方。
            if(!label.isBlank() && !Set.of("已记录","未记录").contains(label)) {
                categoryRows.computeIfAbsent(label,key->new LinkedHashMap<>()).merge(row.code(),row,
                    (previous,current)->new SalesModels.Row(previous.code(),previous.name(),previous.quantity().add(current.quantity())));
                continue;
            }
            String reason=null;
            if(product==null) reason="商品编码未匹配";
            else if(label.equals("未记录") || product.ingredients().isEmpty()) reason="未填写原料配方";
            else if(product.ingredients().stream().anyMatch(line->line.unit()==null || line.unit().isBlank())) reason="配方原材料单位待完善";
            if(reason!=null) { issues.add(new SalesModels.Issue(row.code(),row.name(),row.quantity(),reason));continue; }
            for(var line:product.ingredients()) {
                BigDecimal quantity=row.quantity().multiply(line.quantity());
                totals.merge(new Key(line.code(),line.name(),line.unit()),quantity,BigDecimal::add);
                var detail=new SalesModels.Consumption(row.code(),row.name(),row.quantity(),line.code(),line.name(),line.unit(),line.quantity(),quantity);
                details.add(detail);
            }
        }
        var categories=categoryRows.entrySet().stream().map(entry->new SalesModels.Category(entry.getKey(),List.copyOf(entry.getValue().values()))).toList();
        return new SalesModels.Usage(materials(totals),List.copyOf(details),List.copyOf(issues),categories);
    }
    private static List<SalesModels.Material> materials(Map<Key,BigDecimal> totals) {
        return totals.entrySet().stream().sorted(Comparator.comparing((Map.Entry<Key,BigDecimal> entry)->entry.getKey().code()).thenComparing(entry->entry.getKey().unit()))
            .map(entry->new SalesModels.Material(entry.getKey().code(),entry.getKey().name(),entry.getKey().unit(),entry.getValue())).toList();
    }
}
