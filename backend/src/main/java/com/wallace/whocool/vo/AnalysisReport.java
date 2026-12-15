package com.wallace.whocool.vo;

import java.util.List;

/** 本地统计与模型解读分开展示。未生成解读时 analysis 为空，notice 说明原因。 */
public record AnalysisReport(Facts facts, String analysis, String notice, boolean retryable) {
    /** 只允许这些汇总字段进入模型，不传原始单据、身份、价格或用户备注。 */
    public record Facts(String topic, String period, List<Metric> metrics, List<String> details) { }

    /** 指标值由业务代码计算，客户端直接展示。 */
    public record Metric(String label, int value) { }
}
