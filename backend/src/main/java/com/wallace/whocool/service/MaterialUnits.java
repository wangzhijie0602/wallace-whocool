package com.wallace.whocool.service;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Set;

/** 返回一个来源单位所含的目标单位数量；仅接受明确的相同单位及质量、体积换算。 */
public final class MaterialUnits {
    private MaterialUnits() { }
    public static BigDecimal factor(String from,String to) {
        if(from==null || to==null || from.isBlank() || to.isBlank()) return null;
        String a=from.strip(),b=to.strip();
        if(a.equals(b)) return BigDecimal.ONE;
        a=a.toLowerCase(Locale.ROOT);b=b.toLowerCase(Locale.ROOT);
        Set<String> mass=Set.of("克","g","千克","kg"),volume=Set.of("毫升","ml","升","l");
        if(!(mass.contains(a)&&mass.contains(b)) && !(volume.contains(a)&&volume.contains(b))) return null;
        var large=Set.of("千克","kg","升","l");
        BigDecimal source=large.contains(a)?new BigDecimal("1000"):BigDecimal.ONE;
        BigDecimal target=large.contains(b)?new BigDecimal("1000"):BigDecimal.ONE;
        return source.divide(target);
    }
}
