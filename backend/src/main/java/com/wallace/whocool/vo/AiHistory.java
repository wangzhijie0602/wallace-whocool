package com.wallace.whocool.vo;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 仅公开业务摘要和问答，不包含账号凭据、原始单据或模型请求正文。 */
public final class AiHistory {
    private AiHistory() { }

    /** 列表显示最近一轮的状态，记录标识用于重新打开对应的业务页面。 */
    public record Summary(UUID id, String recordId, long version, String topic, String period,
                          String status, OffsetDateTime updatedAt) { }

    /** 一轮问答，生成中回答为空。本地降级和失败时只展示安全提示。 */
    public record Turn(String question, String answer, String status, OffsetDateTime createdAt) { }

    /** 消息按最新一轮优先分页。 */
    public record Detail(AnalysisReport.Facts facts, PageView<Turn> messages) { }
}
