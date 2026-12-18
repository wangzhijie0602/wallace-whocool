package com.wallace.whocool.service;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

/** 规则与核对文案共用同一份定义。阈值按业务单位比较，模型不参与触发与恢复。 */
enum OperatingAlertRules {
    SALES("sales", "净销量", "偏离中位数至少 30% 且相差至少 10，零基线仅看绝对差",
            "核对营业天数、退货、促销和销售原件是否完整。", Set.of("sales:access")),
    SCRAP("scrap", "报废率", "高于中位数至少 5 个百分点",
            "核对督导审批状态、报废数量、同期销售和当前配方，确认所选单据是否齐全。",
            Set.of("scrap:access", "sales:access")),
    DEMAND("demand", "标准进价", "高于中位数至少 20%",
            "核对配送规格、换算系数、金额和标准数量，再核对供货单价。",
            Set.of("demand:access", "goods:price:view")),
    INVENTORY("inventory", "盘点差异绝对值", "达到中位数的 2 倍且至少增加 1 个物料单位",
            "复核盘点台账的调拨、报废、实盘和调整记录，差异 N 已包含调整与报废。",
            Set.of("inventory:access"));

    final String module;
    final String title;
    final String rule;
    final String check;
    final Set<String> permissions;

    OperatingAlertRules(String module, String title, String rule, String check, Set<String> permissions) {
        this.module = module;
        this.title = title;
        this.rule = rule;
        this.check = check;
        this.permissions = permissions;
    }

    static OperatingAlertRules of(String module) {
        for (var rule : values()) {
            if (rule.module.equals(module)) return rule;
        }
        throw new IllegalArgumentException("未知预警类型");
    }

    boolean allowed(List<String> permissions) {
        return permissions.contains("ai:use") && permissions.containsAll(this.permissions);
    }

    // 至少三份可比历史才评估。偶数样本取中间两项的平均，不把当前值混入历史。
    static BigDecimal median(List<BigDecimal> previous) {
        if (previous.size() < 3) return null;
        var sorted = previous.stream().sorted().toList();
        int middle = sorted.size() / 2;
        return sorted.get(middle).add(sorted.get((sorted.size() - 1) / 2)).divide(BigDecimal.TWO);
    }

    String direction(BigDecimal current, BigDecimal baseline) {
        var delta = current.subtract(baseline);
        boolean abnormal = switch (this) {
            case SALES -> delta.abs().compareTo(BigDecimal.TEN) >= 0
                    && delta.abs().movePointRight(2).compareTo(baseline.abs().multiply(BigDecimal.valueOf(30))) >= 0;
            case SCRAP -> delta.compareTo(BigDecimal.valueOf(5)) >= 0;
            case DEMAND -> baseline.signum() > 0 && delta.movePointRight(2).compareTo(baseline.multiply(BigDecimal.valueOf(20))) >= 0;
            case INVENTORY -> delta.compareTo(BigDecimal.ONE) >= 0 && current.compareTo(baseline.multiply(BigDecimal.TWO)) >= 0;
        };
        if (!abnormal) return "NORMAL";
        return delta.signum() > 0 ? "HIGH" : "LOW";
    }
}
