package com.wallace.whocool.vo;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

/** 全站 AI 调用限制。重置时间为北京时间零点起的分钟数，版本 0 表示尚未保存过。 */
public record AiSettings(
        @NotNull @Positive Integer dailyLimit,
        @NotNull @Positive Integer userConcurrency,
        @NotNull @Min(1) @Max(128) Integer instanceConcurrency,
        @NotNull @Min(1) @Max(8192) Integer maxTokens,
        @NotNull @Min(0) @Max(1439) Integer resetMinute,
        @NotNull @PositiveOrZero Long version) {
}
