package com.wallace.whocool.service;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Set;

/** 返回一个来源单位所含的目标单位数量；仅接受明确的相同单位及质量、体积换算。 */
public final class MaterialUnits {
    private static final Set<String> MASS_UNITS = Set.of("克", "g", "千克", "kg");
    private static final Set<String> VOLUME_UNITS = Set.of("毫升", "ml", "升", "l");
    private static final Set<String> LARGE_UNITS = Set.of("千克", "kg", "升", "l");
    private static final BigDecimal THOUSAND = BigDecimal.valueOf(1_000);

    private MaterialUnits() { }
    /** 单位为空、计数单位不同，或跨质量和体积时返回 {@code null}。 */
    public static BigDecimal factor(String from, String to) {
        if (from == null || to == null || from.isBlank() || to.isBlank()) {
            return null;
        }
        String sourceUnit = from.strip();
        String targetUnit = to.strip();
        if (sourceUnit.equals(targetUnit)) {
            return BigDecimal.ONE;
        }
        sourceUnit = sourceUnit.toLowerCase(Locale.ROOT);
        targetUnit = targetUnit.toLowerCase(Locale.ROOT);
        boolean sameMass = MASS_UNITS.contains(sourceUnit) && MASS_UNITS.contains(targetUnit);
        boolean sameVolume = VOLUME_UNITS.contains(sourceUnit) && VOLUME_UNITS.contains(targetUnit);
        if (!sameMass && !sameVolume) {
            return null;
        }
        BigDecimal source = LARGE_UNITS.contains(sourceUnit) ? THOUSAND : BigDecimal.ONE;
        BigDecimal target = LARGE_UNITS.contains(targetUnit) ? THOUSAND : BigDecimal.ONE;
        return source.divide(target);
    }
}
