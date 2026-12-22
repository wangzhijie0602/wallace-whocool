package com.wallace.whocool.service;

import com.wallace.whocool.service.InventoryService.AnalysisSnapshot;
import com.wallace.whocool.vo.AnalysisReport.Facts;
import com.wallace.whocool.vo.AnalysisReport.InventoryReview;
import com.wallace.whocool.vo.InventoryModels.Ledger;
import com.wallace.whocool.vo.InventoryModels.LedgerRow;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import static com.wallace.whocool.service.AnalysisFacts.label;
import static com.wallace.whocool.service.AnalysisFacts.number;

/** 月盘复核只比较已保存输入重算的 N。历史数量与本地金额分开生成，避免模型和历史接触价格。 */
final class InventoryComparison {
    private static final int MAX_EXAMPLES = 10;

    private InventoryComparison() { }

    private record Key(String code, String unit) { }

    static Facts facts(AnalysisSnapshot snapshot) {
        var current = snapshot.current();
        var facts = AnalysisFacts.inventory(current);
        var month = YearMonth.from(current.inventoryDate());
        var prior = previous(snapshot, month.minusMonths(1));
        var older = previous(snapshot, month.minusMonths(2));
        var last = quantities(prior);
        var before = quantities(older);
        var now = quantities(current);
        var signals = new ArrayList<String>();
        int compared = 0;
        int flagged = 0;
        for (var row : current.rows()) {
            var key = key(row);
            var n = now.get(key);
            var prev = last.get(key);
            if (n == null || prev == null) continue;
            compared++;
            var earlier = before.get(key);
            var reasons = new ArrayList<String>();
            if (n.signum() < 0 && prev.signum() < 0) {
                reasons.add(earlier != null && earlier.signum() < 0 ? "连续 3 期负差异" : "连续 2 期负差异");
            }
            // 零基期不算倍数。异号或同向绝对值至少翻倍才标为突变，不推断损失原因。
            if (n.signum() != 0 && prev.signum() != 0) {
                if (n.signum() != prev.signum()) reasons.add("突变（正负反转）");
                else if (n.abs().compareTo(prev.abs().multiply(BigDecimal.TWO)) >= 0) reasons.add("突变（幅度至少翻倍）");
            }
            if (reasons.isEmpty()) continue;
            flagged++;
            if (flagged > MAX_EXAMPLES) continue;
            String series = (earlier == null ? "" : number(earlier) + " → ") + number(prev) + " → " + number(n);
            signals.add("%s（%s）· %s，调整后差异 %s".formatted(label(row.source().name()),
                    label(key.unit()), String.join("、", reasons), series));
        }
        String basis;
        if (prior == null) {
            basis = "本期 %s。缺少上月台账，无法判断连续负差异或突变。".formatted(current.inventoryDate());
        } else {
            basis = "盘点日 %s%s → %s。与上期可比 %d 行，其中 %d 行需复核。".formatted(
                    older == null ? "" : older.inventoryDate() + " → ", prior.inventoryDate(), current.inventoryDate(), compared, flagged);
        }
        if (flagged > MAX_EXAMPLES) basis += "按台账顺序展示前 10 行。";
        var review = new InventoryReview(basis, signals, checks(current));
        return new Facts(facts.topic(), facts.period(), facts.metrics(), facts.details(), review);
    }

    private static Ledger previous(AnalysisSnapshot snapshot, YearMonth month) {
        return snapshot.previous().stream().filter(ledger -> month.equals(YearMonth.from(ledger.inventoryDate())))
                .findFirst().orElse(null);
    }

    private static Key key(LedgerRow row) {
        return new Key(row.source().code(), row.source().unit());
    }

    // 编码或单位缺失、同一期重复键、无法计算均不能当作零，也不能任选其中一行对齐。
    private static Map<Key, BigDecimal> quantities(Ledger ledger) {
        var result = new HashMap<Key, BigDecimal>();
        if (ledger == null) return result;
        var seen = new HashSet<Key>();
        for (var row : ledger.rows()) {
            var key = key(row);
            if (key.code() == null || key.code().isBlank() || key.unit() == null || key.unit().isBlank()) continue;
            if (!seen.add(key)) {
                result.remove(key);
            } else if (row.calculated().get("N") != null) {
                result.put(key, row.calculated().get("N"));
            }
        }
        return result;
    }

    private static List<String> checks(Ledger current) {
        var checks = new ArrayList<String>();
        checks.add("核对原始盘点单、进货验收单和销售耗用记录，确认期间、数量与单位一致。");
        if (current.rows().stream().anyMatch(row -> row.inputs().containsKey("transferIn")
                || row.inputs().containsKey("transferOut"))) checks.add("按调拨单核对调入、调出方向及数量。");
        if (current.rows().stream().anyMatch(row -> row.inputs().containsKey("I"))) {
            checks.add("按报废单核对报废数量，调整后差异已加回报废，不再扣减。");
        }
        if (current.rows().stream().anyMatch(row -> row.inputs().containsKey("K") || row.inputs().containsKey("L"))) {
            checks.add("按盘点复核记录核对绝对调整和相对调整。");
        }
        return checks;
    }

    /** 仅供有单价权限的本地展示。复用台账 P 的未舍入值排序，缺价不按零金额参与排名。 */
    static List<String> amounts(Ledger current) {
        var negative = current.rows().stream().filter(row -> row.calculated().get("N") != null
                && row.calculated().get("N").signum() < 0).toList();
        var priced = negative.stream().filter(row -> row.calculated().get("P") != null)
                .sorted(Comparator.comparing((LedgerRow row) -> row.calculated().get("P").abs()).reversed()).toList();
        var lines = new ArrayList<String>();
        for (var row : priced.stream().limit(MAX_EXAMPLES).toList()) {
            var price = row.inputs().get("O");
            String source = price == null ? "参考价" : "手填价";
            if (price == null) price = row.referencePrice();
            lines.add("%s · %s%s × %s 元/%s（%s）= %s 元".formatted(label(row.source().name()),
                    number(row.calculated().get("N")), label(row.source().unit()), number(price),
                    label(row.source().unit()), source, row.calculated().get("P").setScale(2, RoundingMode.HALF_UP).toPlainString()));
        }
        int missing = negative.size() - priced.size();
        if (missing > 0) lines.add("另有 " + missing + " 行负差异缺少单价，未计入排名，请核对进货单及计价单位。");
        return List.copyOf(lines);
    }
}
