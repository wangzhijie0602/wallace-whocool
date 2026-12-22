package com.wallace.whocool.vo;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** 单份已保存记录的次日预测。所有数量使用对应腌制品类的单位。 */
public final class MarinadeForecast {
    private MarinadeForecast() { }

    /** 手填需求优先，空库存表示未知，明确的零库存参与扣减。 */
    public record Input(@PositiveOrZero @Digits(integer = 10, fraction = 2) BigDecimal demand,
            @PositiveOrZero @Digits(integer = 10, fraction = 2) BigDecimal stock) { }

    /** 首次试算传空表，补录时按品类名称提交。解读必须显式开启。 */
    public record Request(@NotNull @PositiveOrZero Long version, String fingerprint,
            @NotNull @Size(max = 50) Map<String, @NotNull @Valid Input> inputs, Boolean explain) { }

    /** 两种基准在相同历史日期回测，误差为平均绝对误差，无可比样本时为空。 */
    public record Baseline(int count, String average, String error) { }

    /** 预测与人工需求分别展示。缺需求或库存时不生成新增腌制量。 */
    public record Line(String name, String unit, Baseline recent, Baseline weekday, int tests,
            String method, String prediction, String demand, String stock, String suggestion) { }

    /** 目标日为记录结束日次日，历史记录不会自动推算至今天。 */
    public record Plan(LocalDate target, String fingerprint, int incompleteDays, int issueDays,
            List<Line> lines, String analysis, String notice) { }
}
