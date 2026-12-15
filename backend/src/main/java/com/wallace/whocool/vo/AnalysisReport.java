package com.wallace.whocool.vo;

import java.util.List;
import java.util.UUID;

/** 本地统计与模型解读分开展示。未生成解读时 analysis 为空，notice 说明原因。 */
public record AnalysisReport(Facts facts, String analysis, String notice, boolean retryable, UUID conversationId) {
    /** 生成阶段尚未完成持久化，返回客户端之前由会话服务补充会话标识。 */
    public AnalysisReport(Facts facts, String analysis, String notice, boolean retryable) {
        this(facts, analysis, notice, retryable, null);
    }

    /** 只允许这些汇总字段进入模型，不传原始单据、身份、价格或用户备注。 */
    public record Facts(String topic, String period, List<Metric> metrics, List<String> details) { }

    /** 指标值由业务代码计算，客户端直接展示。 */
    public record Metric(String label, int value) { }
}
