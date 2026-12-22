package com.wallace.whocool.vo;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;

/** 要货试算只接收数量和配送编码。单位、配方与包装系数由服务端核定。 */
public final class Replenishment {
    private Replenishment() { }

    /** 每配送单位对应的物料标准数量。 */
    public record Pack(String code, String unit, String size) { }

    /** 日耗只供展示，缺配方或净消耗为负时需要人工填写预期日耗。 */
    public record Item(String code, String name, String unit, String daily, List<Pack> packs) { }

    /** 标识覆盖销售版本、消耗与可用规格，资料变化后须重新选择。 */
    public record Basis(String fingerprint, String period, int days, int issues, int categories, List<Item> items) { }

    /** 空值表示未知。保质天数为到货后可用天数，0 表示到货即过期。 */
    public record Input(@NotBlank String code, String pack,
            @PositiveOrZero @Digits(integer = 12, fraction = 8) BigDecimal daily,
            @PositiveOrZero @Digits(integer = 12, fraction = 8) BigDecimal safety,
            @PositiveOrZero @Digits(integer = 12, fraction = 8) BigDecimal stock,
            @PositiveOrZero @Digits(integer = 12, fraction = 8) BigDecimal transit,
            @Min(0) @Max(36500) Integer life) { }

    /** 周期按完整自然日输入，默认仅本地试算，显式请求才解读。 */
    public record Request(@NotBlank String fingerprint, @Min(1) @Max(365) int cycle,
            @NotEmpty @Size(max = 2000) List<@NotNull @Valid Input> rows, Boolean explain) { }

    /** 建议包装数为空表示无法计算，零表示无需补货。 */
    public record Line(String code, String expected, String gap, String packs, String quantity, List<String> warnings) { }

    /** 完整清单仅返回本次请求，模型解读可为空。 */
    public record Result(List<Line> lines, String analysis, String notice) { }
}
