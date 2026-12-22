package com.wallace.whocool.service;

import static com.wallace.whocool.service.AnalysisFacts.label;
import static com.wallace.whocool.service.AnalysisFacts.number;

import com.wallace.whocool.mapper.SalesRecordMapper;
import com.wallace.whocool.vo.AnalysisReport.Facts;
import com.wallace.whocool.vo.AnalysisReport.Metric;
import com.wallace.whocool.vo.InventoryModels.Ledger;
import com.wallace.whocool.vo.InventoryModels.LedgerRow;
import com.wallace.whocool.vo.SalesModels;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 关联台账数量与销售按当前配方计算的耗用，不回填台账或读取单价。 */
@Service
public class InventorySalesAnalysis {
    private static final int LIMIT = 10;
    private final InventoryService inventory;
    private final SalesRecordService sales;
    private final SalesRecordMapper records;

    public InventorySalesAnalysis(InventoryService inventory, SalesRecordService sales, SalesRecordMapper records) {
        this.inventory = inventory;
        this.sales = sales;
        this.records = records;
    }

    /** 会话只保存脱敏后的数量依据，归属和版本来自所选台账。 */
    public record Snapshot(String id, long version, Facts facts) { }

    /** 台账月份由来源盘点日期推导。只用同账号完整自然月的最新销售，不拆分跨月原件。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Snapshot snapshot(long owner, long account, String id) {
        var ledger = inventory.quantityLedger(owner, account, id);
        var month = YearMonth.parse(ledger.period());
        var salesId = records.latestPeriod(owner, account, month.atDay(1), month.atEndOfMonth());
        var usage = salesId == null ? null : sales.get(owner, account, salesId).usage();
        return new Snapshot(ledger.id(), ledger.version(), compare(ledger, usage));
    }

    /** 缺整月原件时 usage 为空；缺配方时无法确认受影响物料，不以部分合计推断偏差。 */
    static Facts compare(Ledger ledger, SalesModels.Usage usage) {
        var month = YearMonth.parse(ledger.period());
        String period = month.atDay(1) + " 至 " + month.atEndOfMonth();
        var details = new ArrayList<String>();
        details.add("来源盘点日 " + ledger.inventoryDate() + "。按台账月份匹配最新整月销售，请核实手填及导入数据也覆盖该月。");
        details.add("库存推算耗用 = 昨存 + 进货 + 调入 − 调出 − 调整后现存 − 报废。差额 = 库存推算耗用 − 当前配方理论耗用。");
        var materials = new LinkedHashMap<String, List<SalesModels.Material>>();
        int issues = 0;
        if (usage == null) {
            details.add("缺少完整销售，请在销售页获取 " + period + " 的记录。");
        } else {
            issues = (int) usage.issues().stream().filter(i -> i.quantity().signum() != 0).count();
            if (issues > 0) details.add("非零销量商品存在未匹配或配方不完整的明细，本次不计算差额。");
            if (!usage.categories().isEmpty()) details.add("分类直计商品不参与配方折算。");
            for (var material : usage.materials()) {
                materials.computeIfAbsent(material.code(), ignored -> new ArrayList<>()).add(material);
            }
        }

        var codes = new HashSet<String>();
        var duplicates = new HashSet<String>();
        for (var row : ledger.rows()) {
            if (!codes.add(row.source().code())) duplicates.add(row.source().code());
        }
        var examples = new ArrayList<String>();
        var matched = new ArrayList<String>();
        var skipped = new ArrayList<String>();
        int comparable = 0;
        int above = 0;
        int below = 0;
        if (usage != null && issues == 0) {
            for (var row : ledger.rows()) {
                var item = row.source();
                String name = label(item.name());
                BigDecimal actual = consumption(row);
                var sources = materials.get(item.code());
                if (item.code() == null || item.code().isBlank() || duplicates.contains(item.code())) {
                    skipped.add(name + "：台账物料编码为空或重复");
                } else if (actual == null) {
                    skipped.add(name + "：缺少昨存、进货或现存");
                } else if (sources == null) {
                    skipped.add(name + "：销售耗用未列出该物料，不能按零计算");
                } else {
                    var theory = convert(sources, item.unit());
                    if (theory == null) {
                        skipped.add(name + "：单位不兼容或数量缺失");
                        continue;
                    }
                    comparable++;
                    var difference = actual.subtract(theory);
                    if (difference.signum() > 0) above++;
                    if (difference.signum() < 0) below++;
                    if (difference.signum() != 0) {
                        if (examples.size() < LIMIT) examples.add(evidence(row, actual, theory, difference));
                    } else if (matched.size() < LIMIT) {
                        matched.add(evidence(row, actual, theory, difference));
                    }
                }
            }
            materials.forEach((code, rows) -> {
                if (!codes.contains(code)) skipped.add(label(rows.getFirst().name()) + "：台账未列出该物料");
            });
            if (comparable > 0 && examples.isEmpty()) details.add("可比物料的推算耗用与理论耗用一致。");
            if (comparable > 0) details.add("数量关联（差额非零优先，最多列 10 项，单位见物料名）");
            details.addAll(examples);
            matched.stream().limit(LIMIT - examples.size()).forEach(details::add);
            if (!skipped.isEmpty()) details.add("未比较项（最多列 10 项）");
            skipped.stream().limit(LIMIT).forEach(details::add);
        }
        details.add("待核实：核对配方版本、调拨、报废单和盘点调整。数量差额不能证明损耗或责任归属。");
        var metrics = List.of(new Metric("台账物料行", ledger.rows().size()), new Metric("可比行", comparable),
                new Metric("推算偏高", above), new Metric("推算偏低", below),
                new Metric("未比较行", ledger.rows().size() - comparable), new Metric("配方待核行", issues));
        return new Facts("跨模块关联 · 销售与库存耗用", period, metrics, List.copyOf(details));
    }

    // M 已含绝对调整替换和相对调整。E 是台账销售耗用，不能再从库存变化中减去，I 只扣一次。
    private static BigDecimal consumption(LedgerRow row) {
        var opening = row.calculated().get("B");
        var purchases = row.inputs().get("C");
        var closing = row.calculated().get("M");
        if (opening == null || purchases == null || closing == null) return null;
        return opening.add(purchases).add(optional(row, "transferIn")).subtract(optional(row, "transferOut"))
                .subtract(closing).subtract(optional(row, "I"));
    }

    private static BigDecimal optional(LedgerRow row, String key) {
        var value = row.inputs().get(key);
        return value == null ? BigDecimal.ZERO : value;
    }

    // 与销售导入一致，同编码全部来源换算完成后再舍入，避免重复舍入或只计部分来源。
    private static BigDecimal convert(List<SalesModels.Material> sources, String unit) {
        BigDecimal total = BigDecimal.ZERO;
        for (var source : sources) {
            var factor = MaterialUnits.factor(source.unit(), unit);
            if (factor == null || source.quantity() == null) return null;
            total = total.add(source.quantity().multiply(factor));
        }
        return total.setScale(8, RoundingMode.HALF_UP);
    }

    private static String evidence(LedgerRow row, BigDecimal actual, BigDecimal theory, BigDecimal difference) {
        return label(row.source().name()) + "（" + label(row.source().unit()) + "）：昨存 "
                + number(row.calculated().get("B")) + "，进货 " + number(row.inputs().get("C"))
                + "，调入 " + number(optional(row, "transferIn")) + "，调出 " + number(optional(row, "transferOut"))
                + "，调整后现存 " + number(row.calculated().get("M")) + "，报废 " + number(optional(row, "I"))
                + "，推算 " + number(actual) + "，理论 " + number(theory) + "，差额 " + number(difference);
    }
}
