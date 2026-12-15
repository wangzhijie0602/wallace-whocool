package com.wallace.whocool.service;

import com.wallace.whocool.vo.DemandModels;
import com.wallace.whocool.vo.ScrapModels;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import com.wallace.whocool.mapper.MaterialPriceMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MaterialPriceService {
    private static final int PRICE_SCALE = 8;
    private static final BigDecimal MAX_UNIT_PRICE = new BigDecimal("1000000000000");
    public record Price(String code,String unit,BigDecimal value) { }
    private record Observation(String code,String unit,BigDecimal value,LocalDate day,OffsetDateTime observedAt) { }
    private final MaterialPriceMapper mapper;
    private final DemandSummaryCalculator calculator;
    public MaterialPriceService(MaterialPriceMapper mapper,DemandSummaryCalculator calculator) { this.mapper=mapper;this.calculator=calculator; }

    public Map<String,Price> prices() {
        Map<String,Price> prices=new HashMap<>();
        mapper.prices().forEach(price -> prices.put(price.code(), price));
        return prices;
    }
    /** 将标准单位价格换算为指定单位，无法换算或超出台账范围时返回 {@code null}。 */
    public static BigDecimal inUnit(Price price,String unit) {
        if(price==null) return null;
        var factor=MaterialUnits.factor(unit,price.unit());
        if(factor==null) return null;
        var value = price.value().multiply(factor).setScale(PRICE_SCALE, RoundingMode.HALF_UP);
        return validPrice(value) ? value : null;
    }
    private Map<String,String> units() {
        Map<String,String> units=new HashMap<>();
        mapper.units().forEach(row -> units.put(row.code(), row.unit()));
        return units;
    }
    @Transactional
    public void observeDemand(List<DemandModels.Source> sources,List<DemandModels.Conversion> conversions) {
        List<Observation> observations=new ArrayList<>();
        // 按单据计算标准单位价格，不能把不同日期所选单据的均价误认为最新单据价格。
        for(var source:sources) {
            for(var goods:calculator.summarize(List.of(source),conversions).goods()) {
                if(goods.mapping().quantity()==null || goods.mapping().quantity().signum()<=0 || goods.unitPrice()==null) continue;
                observations.add(new Observation(goods.mapping().materialCode(),goods.mapping().standardUnit(),goods.unitPrice(),
                    source.info().deliverDate(),source.fetchedAt()));
            }
        }
        save(observations);
    }
    /** 只从非审核中单据的原始明细学习单价，金额反算以标准单位的数量为分母。 */
    @Transactional
    public void observeScrap(List<ScrapModels.Source> sources) {
        var units=units();
        List<Observation> observations=new ArrayList<>();
        for(var source:sources) {
            if(source.info().awaitingAmounts()) continue;
            for(var line:source.lines()) {
                String unit=units.get(line.code());
                var factor=MaterialUnits.factor(line.unit(),unit);
                if(factor==null) continue;
                BigDecimal price = standardPrice(line, factor);
                if (price != null) {
                    observations.add(new Observation(line.code(), unit, price, source.info().billDate(),
                            source.fetchedAt()));
                }
            }
        }
        save(observations);
    }
    private static BigDecimal standardPrice(ScrapModels.Line line, BigDecimal factor) {
        if (line.price() != null) {
            return line.price().divide(factor, PRICE_SCALE, RoundingMode.HALF_UP);
        }
        if (line.amount() == null || line.quantity() == null || line.quantity().signum() <= 0) {
            return null;
        }
        // 先算标准数量，只在最后一步舍入，避免中间价格跨过半个末位的边界。
        return line.amount().divide(line.quantity().multiply(factor), PRICE_SCALE, RoundingMode.HALF_UP);
    }

    private static boolean validPrice(BigDecimal price) {
        return price.signum() > 0 && price.compareTo(MAX_UNIT_PRICE) <= 0;
    }

    private void save(List<Observation> observations) {
        // 固定物料顺序写入，减少不同账号并发更新共享资料时的锁竞争。
        observations.sort(Comparator.comparing(Observation::code).thenComparing(Observation::day)
            .thenComparing(item->Objects.requireNonNullElse(item.observedAt(),OffsetDateTime.MIN)));
        for(var item:observations) {
            BigDecimal value = item.value().setScale(PRICE_SCALE, RoundingMode.HALF_UP);
            if (!validPrice(value) || item.code().isBlank() || item.unit().isBlank() || item.observedAt() == null) {
                continue;
            }
            mapper.updatePrice(value, item.day(), item.observedAt(), item.code(), item.unit());
        }
    }
    public List<ScrapModels.Source> fillScrap(List<ScrapModels.Source> sources) {
        var stored=prices();
        // 同批原始价格优先；同一编号存在多个价格时，优先使用日期及获取时间较新的单据。
        var batch=sources.stream().filter(source->!source.info().awaitingAmounts())
            .sorted(Comparator.comparing((ScrapModels.Source source)->source.info().billDate()).reversed()
                .thenComparing(ScrapModels.Source::fetchedAt,Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(source->source.info().id())).toList();
        Map<String,Map<String,BigDecimal>> batchPrices=new HashMap<>();
        for(var original:batch) for(var line:original.lines()) if(line.price()!=null)
            batchPrices.computeIfAbsent(line.materialId(),ignored->new LinkedHashMap<>()).putIfAbsent(line.unit(),line.price());
        return sources.stream().map(source->{
            if(!source.info().awaitingAmounts()) return source;
            var lines=source.lines().stream().map(line->{
                BigDecimal price=null;
                for(var original:batchPrices.getOrDefault(line.materialId(),Map.of()).entrySet()) {
                    var factor=MaterialUnits.factor(line.unit(),original.getKey());
                    if(factor!=null) { price=original.getValue().multiply(factor);break; }
                }
                if(price==null) price=inUnit(stored.get(line.code()),line.unit());
                return price==null?line:new ScrapModels.Line(line.id(),line.materialId(),line.code(),line.name(),line.unit(),
                    line.quantity(),price,line.quantity()==null?null:price.multiply(line.quantity()));
            }).toList();
            return new ScrapModels.Source(source.info(),lines,source.fetchedAt(),source.previouslyCached());
        }).toList();
    }
}
