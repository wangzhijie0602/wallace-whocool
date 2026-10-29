package com.wallace.whocool.service;

import com.wallace.whocool.vo.DemandModels;
import com.wallace.whocool.vo.ScrapModels;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MaterialPriceService {
    public record Price(String code,String unit,BigDecimal value) { }
    private record Observation(String code,String unit,BigDecimal value,LocalDate day,OffsetDateTime observedAt,String source) { }
    private final JdbcTemplate jdbc;
    private final DemandSummaryCalculator calculator;
    public MaterialPriceService(JdbcTemplate jdbc,DemandSummaryCalculator calculator) { this.jdbc=jdbc;this.calculator=calculator; }

    public Map<String,Price> prices() {
        Map<String,Price> prices=new HashMap<>();
        jdbc.query("SELECT code,standard_unit,unit_price FROM catalog_materials WHERE unit_price IS NOT NULL AND unit_price_unit=standard_unit",
            (org.springframework.jdbc.core.RowCallbackHandler)row->prices.put(row.getString(1),new Price(row.getString(1),row.getString(2),row.getBigDecimal(3))));
        return prices;
    }
    public static BigDecimal inUnit(Price price,String unit) {
        if(price==null) return null;
        var factor=MaterialUnits.factor(unit,price.unit());
        if(factor==null) return null;
        var value=price.value().multiply(factor).setScale(8,RoundingMode.HALF_UP);
        return value.signum()>0 && value.compareTo(new BigDecimal("1000000000000"))<=0?value:null;
    }
    private Map<String,String> units() {
        Map<String,String> units=new HashMap<>();
        jdbc.query("SELECT code,standard_unit FROM catalog_materials WHERE NULLIF(btrim(standard_unit),'') IS NOT NULL",
            (org.springframework.jdbc.core.RowCallbackHandler)row->units.put(row.getString(1),row.getString(2)));
        return units;
    }
    @Transactional
    public void observeDemand(long owner,long account,List<DemandModels.Source> sources,List<DemandModels.Conversion> conversions) {
        List<Observation> observations=new ArrayList<>();
        // 按单据计算标准单位价格，不能把不同日期所选单据的均价误认为最新单据价格。
        for(var source:sources) {
            for(var goods:calculator.summarize(List.of(source),conversions).goods()) {
                if(goods.mapping().quantity()==null || goods.mapping().quantity().signum()<=0 || goods.unitPrice()==null) continue;
                observations.add(new Observation(goods.mapping().materialCode(),goods.mapping().standardUnit(),goods.unitPrice(),
                    source.info().deliverDate(),source.fetchedAt(),"demand:"+owner+":"+account+":"+source.info().id()+":"+goods.code()+":"+goods.unit()));
            }
        }
        save(observations);
    }
    @Transactional
    public void observeScrap(long owner,long account,List<ScrapModels.Source> sources) {
        var units=units();
        List<Observation> observations=new ArrayList<>();
        for(var source:sources) {
            if(source.info().awaitingAmounts()) continue;
            for(var line:source.lines()) {
                String unit=units.get(line.code());
                var factor=MaterialUnits.factor(line.unit(),unit);
                if(factor==null) continue;
                BigDecimal price=line.price();
                if(price==null && line.amount()!=null && line.quantity()!=null && line.quantity().signum()>0)
                    price=line.amount().divide(line.quantity(),16,RoundingMode.HALF_UP);
                if(price==null) continue;
                observations.add(new Observation(line.code(),unit,price.divide(factor,8,RoundingMode.HALF_UP),source.info().billDate(),
                    source.fetchedAt(),"scrap:"+owner+":"+account+":"+source.info().id()+":"+line.id()));
            }
        }
        save(observations);
    }
    private void save(List<Observation> observations) {
        // 固定物料顺序写入，减少不同账号并发更新共享资料时的锁竞争。
        observations.sort(Comparator.comparing(Observation::code).thenComparing(Observation::day)
            .thenComparing(item->Objects.requireNonNullElse(item.observedAt(),OffsetDateTime.MIN)).thenComparing(Observation::source));
        for(var item:observations) {
            BigDecimal value=item.value().setScale(8,RoundingMode.HALF_UP);
            if(value.signum()<=0 || value.compareTo(new BigDecimal("1000000000000"))>0 || item.code().isBlank() || item.unit().isBlank() || item.observedAt()==null) continue;
            jdbc.update("""
                UPDATE catalog_materials SET unit_price=?,unit_price_unit=?,unit_price_date=?,unit_price_observed_at=?,unit_price_source=?
                WHERE code=? AND standard_unit=? AND (unit_price IS NULL OR unit_price_date IS NULL
                    OR (unit_price_date,unit_price_observed_at,unit_price_source) < (CAST(? AS date),CAST(? AS timestamptz),CAST(? AS text)))
                """,value,item.unit(),item.day(),item.observedAt(),item.source(),item.code(),item.unit(),item.day(),item.observedAt(),item.source());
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
