package com.wallace.whocool.vo;

import jakarta.validation.constraints.NotBlank;
import java.time.OffsetDateTime;
import java.util.List;

/** 共享配送草稿与正式物料的匹配结果，无门店或货单原文。 */
public final class MaterialMatch {
    private MaterialMatch() { }

    /** 原草稿的配送单位和换算单位分开保留，未知字段为空串。 */
    public record Draft(String version, String code, String name, String specification, String unit,
            String materialCode, String conversionUnit) { }

    /** 同一物料只展示一次，列出相关规格和必须人工复核的风险。 */
    public record Candidate(String code, String name, String unit, List<String> reasons, List<String> warnings,
            List<String> references) { }

    /** 指纹仅用于并发检测，不能作为授权依据。 */
    public record Preview(Draft draft, List<Candidate> candidates, String fingerprint) { }

    /** 物料必须在服务器候选内，换算系数和单位由用户核实。 */
    public record Choice(@NotBlank String fingerprint, @NotBlank String materialCode,
            @NotBlank String factor, @NotBlank String unit, Boolean confirmed) { }

    /** 已确认的历史快照，不跟随正式资料的后续修改。 */
    public record History(String deliveryCode, String deliveryName, String specification, String deliveryUnit,
            String materialCode, String materialName, String standardUnit, String factor, String conversionUnit,
            String basis, String actorId, OffsetDateTime confirmedAt) { }
}
