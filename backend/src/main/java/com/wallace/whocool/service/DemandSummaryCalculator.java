package com.wallace.whocool.service;

import com.wallace.whocool.vo.DemandModels;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.springframework.stereotype.Component;

/** 按配送编码和单位汇总，转换质量/体积单位，不猜测计数单位。 */
@Component
public class DemandSummaryCalculator {
    private record Key(String code,String unit) { }
    private static class MoneyTotal {
        BigDecimal amount=BigDecimal.ZERO,weightedAmount=BigDecimal.ZERO,quantity=BigDecimal.ZERO;
        boolean amountComplete=true,weightedComplete=true,pricesComplete=true;
        Set<BigDecimal> prices=new TreeSet<>();
        void add(DemandModels.Line line) {
            var price=line.price();var qty=line.quantity();
            if(price==null && line.amount()!=null && qty!=null && qty.signum()!=0)
                price=line.amount().divide(qty,8,RoundingMode.HALF_UP);
            if(price==null)pricesComplete=false;else prices.add(price);
            var cost=line.amount()!=null?line.amount():(price!=null && qty!=null?price.multiply(qty):null);
            if(cost==null)amountComplete=false;else amount=amount.add(cost);
            if(qty==null || cost==null)weightedComplete=false;
            else {quantity=quantity.add(qty);weightedAmount=weightedAmount.add(cost);}
        }
        BigDecimal price() {
            // 同价时保留接口原单价；不同价格按金额/配送数量计算加权均价。
            if(pricesComplete && prices.size()==1)return prices.iterator().next();
            return weightedComplete && quantity.signum()!=0?weightedAmount.divide(quantity,8,RoundingMode.HALF_UP):null;
        }
    }
    private static class Total {
        String name,specification;
        BigDecimal quantity=BigDecimal.ZERO;
        int issues;
        Set<String> corrections=new LinkedHashSet<>();
        Total(String name,String specification) { this.name=name;this.specification=specification; }
        void add(BigDecimal value) { if(value==null)issues++;else quantity=quantity.add(value); }
        BigDecimal value() { return issues==0?quantity:null; }
    }
    public DemandModels.Summary summarize(List<DemandModels.Source> sources,List<DemandModels.Conversion> conversions) {
        Map<Key,DemandModels.Conversion> relations=new HashMap<>();
        Map<String,DemandModels.Conversion> knownCodes=new TreeMap<>();
        Set<String> ambiguousCodes = new HashSet<>();
        for(var relation:conversions.stream().sorted(Comparator.comparing(DemandModels.Conversion::deliveryCode)
                .thenComparing(DemandModels.Conversion::deliveryUnit,Comparator.nullsFirst(Comparator.naturalOrder()))).toList()) {
            String code = relation.deliveryCode().strip();
            String unit = Objects.requireNonNullElse(relation.deliveryUnit(), "").strip();
            if (!unit.isEmpty()) {
                relations.put(new Key(code, unit), relation);
            }
            var existing = knownCodes.putIfAbsent(code, relation);
            if (existing != null && !existing.materialCode().equals(relation.materialCode())) {
                ambiguousCodes.add(code);
            }
        }
        Map<Key,Total> goods=new LinkedHashMap<>(),stock=new LinkedHashMap<>(),convertedGoods=new LinkedHashMap<>();
        Map<Key,MoneyTotal> money=new HashMap<>();
        Set<List<String>> orders=new HashSet<>();
        int lineCount=0,cached=0,deliveryCount=0;
        for(var source:sources) {
            var info=source.info();
            orders.add(List.of(info.storeId(),info.upBillNo().isEmpty()?info.billNo():info.upBillNo(),info.deliverDate().toString(),
                info.supplierId().isEmpty()?info.supplierName():info.supplierId(),info.billType(),info.usesMergedDetails()?"":info.id()));
            if(source.previouslyCached())cached++;
            deliveryCount+=info.usesDriverDetails()?(int)source.lines().stream().map(DemandModels.Line::deliveryBillNo).distinct().count():1;
            for(var line:source.lines()) {
                lineCount++;
                var total=goods.computeIfAbsent(new Key(line.code(),line.unit()),ignored->new Total(line.name(),line.specification()));
                if(total.specification.isEmpty() && !line.specification().isEmpty())total.specification=line.specification();
                total.add(line.quantity());
                money.computeIfAbsent(new Key(line.code(),line.unit()),ignored->new MoneyTotal()).add(line);
                var mapping = map(line.code(), line.unit(), line.quantity(), relations, knownCodes,
                        ambiguousCodes, line.specification());
                var converted=convertedGoods.computeIfAbsent(new Key(line.code(),line.unit()),ignored->new Total(line.name(),""));
                converted.add(mapping.quantity());
                if(!mapping.correction().isEmpty())converted.corrections.add(mapping.correction());
                if(!mapping.materialCode().isEmpty())stock.computeIfAbsent(new Key(mapping.materialCode(),mapping.standardUnit()),
                    ignored->new Total(mapping.materialName(),"")).add(mapping.quantity());
            }
        }
        Comparator<Key> order=Comparator.comparing(Key::code).thenComparing(Key::unit);
        var goodsRows=goods.entrySet().stream().sorted(Map.Entry.comparingByKey(order)).map(entry->{
            var key=entry.getKey();var value=entry.getValue();
            var mapping = map(key.code(), key.unit(), value.value(), relations, knownCodes, ambiguousCodes, "");
            var converted=convertedGoods.get(key);
            return new DemandModels.Goods(key.code(),value.name,value.specification,key.unit(),value.value(),value.issues,
                new DemandModels.Mapping(mapping.materialCode(),mapping.materialName(),mapping.standardUnit(),mapping.factor(),
                    mapping.conversionUnit(),converted.value(),mapping.status(),String.join("；",converted.corrections)),
                money.get(key).price(),money.get(key).amountComplete?money.get(key).amount:null,money.get(key).prices.size()>1,
                money.get(key).amountComplete && converted.value()!=null && converted.value().signum()!=0
                    ? money.get(key).amount.divide(converted.value(),8,RoundingMode.HALF_UP):null);
        }).toList();
        var stockRows=stock.entrySet().stream().sorted(Map.Entry.comparingByKey(order)).map(entry->new DemandModels.Stock(
            entry.getKey().code(),entry.getValue().name,entry.getKey().unit(),entry.getValue().value(),entry.getValue().issues)).toList();
        return new DemandModels.Summary(orders.size(),deliveryCount,lineCount,cached,sources.size()-cached,goodsRows,stockRows,List.copyOf(sources));
    }
    private DemandModels.Mapping map(String code, String unit, BigDecimal quantity,
            Map<Key, DemandModels.Conversion> relations, Map<String, DemandModels.Conversion> knownCodes,
            Set<String> ambiguousCodes, String specification) {
        String deliveryCode = code.strip();
        String deliveryUnit = unit.strip();
        var relation = relations.get(new Key(deliveryCode, deliveryUnit));
        if (relation == null) {
            var known = knownCodes.get(deliveryCode);
            if (known == null) {
                return new DemandModels.Mapping("", "", "", null, "", null, "配送编码未匹配");
            }
            String actual = deliveryUnit.isEmpty() ? "空" : deliveryUnit;
            if (ambiguousCodes.contains(deliveryCode)) {
                // 现有规格关联多个物料，未知单位无从归属，避免给某个物料增加错误的缺失量。
                return new DemandModels.Mapping("", "", "", null, "", null, "配送单位不一致：" + actual);
            }
            String expected = Objects.requireNonNullElse(known.deliveryUnit(), "").strip();
            return new DemandModels.Mapping(known.materialCode(), known.materialName(),
                    Objects.requireNonNullElse(known.standardUnit(), ""), known.conversionFactor(),
                    Objects.requireNonNullElse(known.conversionUnit(), ""), null,
                    "配送单位不一致：" + actual + " / " + (expected.isEmpty() ? "空" : expected));
        }
        String status="已匹配",correction="";BigDecimal converted=null;
        if (relation.conversionFactor() == null || relation.conversionFactor().signum() <= 0
                || relation.conversionUnit() == null || relation.conversionUnit().isBlank()) {
            status = "换算系数或换算单位未完善";
        } else {
            var unitFactor = MaterialUnits.factor(relation.conversionUnit(), relation.standardUnit());
            if(unitFactor==null)status="换算单位不一致："+relation.conversionUnit()+" / "+relation.standardUnit();
            else if(quantity==null)status="缺少配送数量";
            else {
                var restored = DeliveryPackagingQuantity.restore(
                        quantity, relation.conversionFactor().multiply(unitFactor), specification, deliveryUnit);
                converted=restored.quantity();correction=restored.note();
            }
        }
        return new DemandModels.Mapping(relation.materialCode(),relation.materialName(),Objects.requireNonNullElse(relation.standardUnit(),""),
            relation.conversionFactor(),Objects.requireNonNullElse(relation.conversionUnit(),""),converted,status,correction);
    }
}
