package com.wallace.whocool.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/** 仅用明确的整数包装关系，在上游小数的半个末位误差内还原包装数。 */
final class DeliveryPackagingQuantity {
    private static final String UNITS="瓶|包|袋|盒|条|卷|托|本|支|个|只|片|串|箱|件|桶|罐|杯|套|张";
    private static final Pattern PACK=Pattern.compile("(?<![0-9.])([0-9]+) *("+UNITS+") *[/／] *("+UNITS+")");
    private record Edge(String unit,BigDecimal count) {}
    record Result(BigDecimal quantity,String note) {}
    static Result restore(BigDecimal source,BigDecimal factor,String specification,String deliveryUnit) {
        BigDecimal original=source.multiply(factor);
        // 粗粒度小数可能就是实际散装数量，不进行包装推断。
        int scale=source.scale();
        if(scale<4 || scale>8 || specification==null || specification.isBlank())return new Result(original,"");
        Map<String,List<Edge>> graph=new HashMap<>();
        Map<String,BigDecimal> definitions=new HashMap<>();
        var matches=PACK.matcher(specification);
        while(matches.find()) {
            BigDecimal count=new BigDecimal(matches.group(1));
            if(count.compareTo(BigDecimal.ONE)<=0 || count.precision()>9)continue;
            String key=matches.group(3)+":"+matches.group(2);
            BigDecimal previous=definitions.putIfAbsent(key,count);
            if (previous == null) {
                // 同一规格可能重复列出相同关系，每条换算边只需遍历一次。
                graph.computeIfAbsent(matches.group(3), ignored -> new ArrayList<>())
                        .add(new Edge(matches.group(2), count));
            } else if (previous.compareTo(count) != 0) {
                return new Result(original, "");
            }
        }
        BigDecimal tolerance=BigDecimal.ONE.scaleByPowerOfTen(-scale).divide(BigDecimal.valueOf(2));
        Map<BigDecimal,String> candidates=new TreeMap<>();
        explore(deliveryUnit,BigDecimal.ONE,new HashSet<>(),graph,source,factor,tolerance,candidates,0);
        // 有相互矛盾的候选结果时保留原数值。
        if(candidates.size()!=1)return new Result(original,"");
        var candidate=candidates.entrySet().iterator().next();
        if(candidate.getKey().compareTo(original)==0)return new Result(original,"");
        return new Result(candidate.getKey(),"按包装规格还原："+source.toPlainString()+deliveryUnit+" ≈ "+candidate.getValue());
    }
    private static void explore(String parent,BigDecimal ratio,Set<String> visited,Map<String,List<Edge>> graph,
            BigDecimal source,BigDecimal factor,BigDecimal tolerance,Map<BigDecimal,String> candidates,int depth) {
        if(depth>=8 || !visited.add(parent))return;
        for(var edge:graph.getOrDefault(parent,List.of())) {
            if(visited.contains(edge.unit()))continue;
            BigDecimal count=ratio.multiply(edge.count());
            if(count.precision()>9)continue;
            BigDecimal approximate=source.multiply(count);
            BigDecimal packages=approximate.setScale(0,RoundingMode.HALF_UP);
            BigDecimal packageTolerance=tolerance.multiply(count);
            // 若误差范围覆盖多个整包装数，不能唯一还原。
            if(packageTolerance.compareTo(new BigDecimal("0.5"))<0
                    && approximate.subtract(packages).abs().compareTo(packageTolerance)<=0) {
                try {candidates.putIfAbsent(packages.multiply(factor).divide(count),packages.toPlainString()+edge.unit());}
                catch(ArithmeticException ignored) { /* 不引入新的除法舍入。 */ }
            }
            explore(edge.unit(),count,new HashSet<>(visited),graph,source,factor,tolerance,candidates,depth+1);
        }
    }
    private DeliveryPackagingQuantity() {}
}
