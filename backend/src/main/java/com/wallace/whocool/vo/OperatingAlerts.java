package com.wallace.whocool.vo;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** 预警证据只含用于复查的记录标识、日期和指标，不携带原单据。 */
public final class OperatingAlerts {
    private OperatingAlerts() { }

    /** 报废率同时关联销售原件。持久化时进价数值为空。 */
    public record Source(String id, LocalDate start, LocalDate end, String salesId, String value) { }

    /** 当前样本不计入历史中位数。 */
    public record Evidence(String name, String code, String unit, String baseline, Source current, List<Source> history) { }

    /** 本期不可比时保留上次判断，fresh 为 false，不能据此宣称恢复。 */
    public record Alert(UUID id, long version, String state, String direction, LocalDate firstDay,
            boolean fresh, String check, Evidence evidence) { }

    /** 只返回有权限的模块。无可用来源时最新期间为空。 */
    public record Section(String module, String title, String rule, LocalDate latest, int samples,
            int comparable, int currentItems, List<Alert> alerts) { }
}
