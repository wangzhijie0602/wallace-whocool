package com.wallace.whocool.service;

import com.wallace.whocool.mapper.OperatingAlertMapper;
import com.wallace.whocool.mapper.OperatingAlertMapper.Period;
import com.wallace.whocool.mapper.SalesRecordMapper;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/** 仅从本店已保存原件和台账提取可比较的数值。缺行和显式零值必须区分。 */
@Service
class OperatingAlertSamples {
    record Item(String code, String unit, String store) {
        Item(String code, String unit) {
            this(code, unit, "");
        }
    }
    record Value(String name, BigDecimal amount) { }
    record Sample(Period period, String salesId, Map<Item, Value> values) { }

    private final OperatingAlertMapper mapper;
    private final SalesRecordMapper salesMapper;
    private final SalesRecordService sales;
    private final ScrapRecordService scrap;
    private final DemandRecordService demand;
    private final InventoryService inventory;

    OperatingAlertSamples(OperatingAlertMapper mapper, SalesRecordMapper salesMapper, SalesRecordService sales,
            ScrapRecordService scrap, DemandRecordService demand, InventoryService inventory) {
        this.mapper = mapper;
        this.salesMapper = salesMapper;
        this.sales = sales;
        this.scrap = scrap;
        this.demand = demand;
        this.inventory = inventory;
    }

    List<Sample> load(long owner, long account, OperatingAlertRules rule, LocalDate today) {
        var periods = rule == OperatingAlertRules.INVENTORY ? mapper.ledgers(owner, account, today)
                : mapper.periods(owner, account, rule.module, today);
        return periods.stream().map(p -> read(owner, account, rule, p, false)).toList();
    }

    // 同一销售原件可以有多个同编码行。只在门店对比中额外按商品汇总，避免改变全店预警口径。
    Sample read(long owner, long account, OperatingAlertRules rule, Period p, boolean products) {
        Map<Item, Value> values = new HashMap<>();
        String salesId = null;
        switch (rule) {
            case SALES -> {
                var rows = sales.analysisRows(salesMapper.detail(owner, account, p.id()));
                if (!rows.isEmpty()) {
                    var total = rows.stream().map(row -> row.quantity()).reduce(BigDecimal.ZERO, BigDecimal::add);
                    values.put(new Item("", "份"), new Value("全店净销量", total));
                    if (products) {
                        for (var row : rows) {
                            if (row.code() == null || row.code().isBlank()) continue;
                            values.merge(new Item(row.code(), "份"), new Value(row.name(), row.quantity()),
                                    (a, b) -> new Value(a.name(), a.amount().add(b.amount())));
                        }
                    }
                }
            }
            case SCRAP -> {
                salesId = salesMapper.latestPeriod(owner, account, p.startDate(), p.endDate());
                if (salesId == null) break;
                var summary = scrap.get(owner, account, Long.parseLong(p.id()));
                var report = ScrapAnalysis.summarize(summary, p.startDate(), p.endDate(), true, sales.get(owner, account, salesId));
                for (var rate : report.rates()) {
                    values.put(new Item(rate.code(), rate.unit()), new Value(rate.name(), rate.percent()));
                }
            }
            case DEMAND -> {
                var summary = demand.get(owner, account, Long.parseLong(p.id())).summary();
                for (var price : DemandAnalysis.alertPrices(summary)) {
                    values.put(new Item(price.code(), price.unit()), new Value(price.name(), price.value()));
                }
            }
            case INVENTORY -> {
                // 同编码多行无法唯一定位，不能把不同盘点行相加或任取一行。
                var seen = new HashSet<String>();
                var duplicates = new HashSet<String>();
                var ledger = inventory.quantityLedger(owner, account, p.id());
                for (var row : ledger.rows()) {
                    var material = row.source();
                    if (material.code() == null || material.code().isBlank()) continue;
                    if (!seen.add(material.code())) duplicates.add(material.code());
                    var difference = row.calculated().get("N");
                    if (difference == null || material.unit() == null || material.unit().isBlank()) continue;
                    values.put(new Item(material.code(), material.unit(), ledger.info().storeId()), new Value(material.name(), difference.abs()));
                }
                values.keySet().removeIf(item -> duplicates.contains(item.code()));
            }
        }
        return new Sample(p, salesId, values);
    }
}
