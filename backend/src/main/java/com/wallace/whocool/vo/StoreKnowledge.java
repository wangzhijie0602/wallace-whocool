package com.wallace.whocool.vo;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** 门店知识库的文档、出处和检索结果。 */
public final class StoreKnowledge {
    private StoreKnowledge() { }

    /** 有效期包含截止日，空值表示长期有效。版本从 1 开始。 */
    public record Document(UUID id, String title, String source, String content, LocalDate expiresOn,
            long version, OffsetDateTime updatedAt) { }

    /** 新建不传版本，编辑须携带当前版本。 */
    public record Edit(String title, String source, String content, LocalDate expiresOn, Long version) { }

    /** 不传指纹只做本地检索，提交上次指纹才允许使用模型。 */
    public record Query(String question, String fingerprint) { }

    /** 行号从 1 开始，长行可能只返回其中的一段。 */
    public record Citation(UUID id, String title, String source, long version, LocalDate expiresOn,
            int line, String excerpt) { }

    /** answer 为选中的原文编号，从 1 开始。为空时不能把候选内容当作答案。 */
    public record Result(List<Citation> citations, String fingerprint, Integer answer, String notice) { }
}
