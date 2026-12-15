package com.wallace.whocool.service;

import com.wallace.whocool.vo.AnalysisReport.Facts;
import com.wallace.whocool.vo.AnalysisReport.Metric;
import com.wallace.whocool.vo.InventoryModels;
import com.wallace.whocool.vo.MarinadeModels;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** 按页面相同的计算口径提取只读摘要，不比较不同单位的绝对数量。 */
final class AnalysisFacts {
    private static final int EXAMPLES_PER_SIGN = 5;

    private AnalysisFacts() { }

    static Facts inventory(InventoryModels.Ledger ledger) {
        int missing = 0, negative = 0, positive = 0;
        var rows = new ArrayList<String>();
        for (var row : ledger.rows()) {
            // N 已包含调拨、报废与调整。缺少必要输入时不能视为零差异。
            var difference = row.calculated().get("N");
            if (difference == null) {
                missing++;
                continue;
            }
            if (difference.signum() == 0) continue;
            int count = difference.signum() < 0 ? ++negative : ++positive;
            if (count > EXAMPLES_PER_SIGN) continue;
            var unit = label(row.source().unit());
            rows.add("%s · 应存 %s%s，调整后现存 %s%s，报废 %s%s，调整后差异 %s%s".formatted(
                    label(row.source().name()), number(row.calculated().get("F")), unit,
                    number(row.calculated().get("M")), unit, number(java.util.Objects.requireNonNullElse(row.inputs().get("I"), BigDecimal.ZERO)),
                    unit, number(difference), unit));
        }
        var metrics = List.of(new Metric("物料行数", ledger.rows().size()), new Metric("负差异", negative),
                new Metric("正差异", positive), new Metric("无法计算", missing));
        if (negative > EXAMPLES_PER_SIGN || positive > EXAMPLES_PER_SIGN) {
            rows.add("按台账顺序各展示前 5 条正、负差异，未按金额或数量排名。");
        }
        return new Facts("盘点台账 · 调整后差异", ledger.inventoryDate().toString(), metrics, rows);
    }

    static Facts marinade(MarinadeModels.SavedReport saved) {
        var report = saved.report();
        // 无销售记录的日期不计入日均分母；真实零值与退货带来的负值保留。
        var days = report.days().stream().filter(day -> day.quantities() != null).toList();
        var details = new ArrayList<String>();
        if (!days.isEmpty()) {
            for (int i = 0; i < report.items().size(); i++) {
                var item = report.items().get(i);
                BigDecimal total = BigDecimal.ZERO;
                BigDecimal peak = null;
                LocalDate peakDay = null;
                int negatives = 0;
                for (var day : days) {
                    var value = new BigDecimal(day.quantities().get(i));
                    total = total.add(value);
                    if (value.signum() < 0) negatives++;
                    if (peak == null || value.compareTo(peak) > 0) {
                        peak = value;
                        peakDay = day.date();
                    }
                }
                if (peak.signum() == 0 && negatives == 0) continue;
                var average = total.divide(BigDecimal.valueOf(days.size()), 2, RoundingMode.HALF_UP);
                details.add("%s（%s）· 合计 %s，日均 %s，最高 %s（%s）%s".formatted(label(item.name()), label(item.unit()),
                        number(total), number(average), number(peak), peakDay, negatives == 0 ? "" : "，负值 " + negatives + " 天"));
            }
        }
        var metrics = List.of(new Metric("有销售天数", days.size()), new Metric("无销售天数", report.days().size() - days.size()),
                new Metric("非零品类", details.size()), new Metric("待核对销售", report.issues().size()));
        return new Facts("腌制消耗 · 按当前配方折算，日均仅计有销售的日期",
                saved.record().startDate() + " 至 " + saved.record().endDate(), metrics, details);
    }

    private static String number(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    // 业务名称和模型输出均可能夹带类似 API 密钥的文本，进入统计或历史前先遮盖。
    static String maskCredentials(String text) {
        return text.replaceAll("(?i)sk-[a-z0-9_-]{16,}", "[已隐藏]").replace("\0", "");
    }

    private static String label(String value) {
        if (value == null) return "";
        String text = maskCredentials(value).replaceAll("[\\p{Cntrl}\\p{Cf}]", "").strip();
        return text.substring(0, Math.min(text.length(), 64));
    }
}
