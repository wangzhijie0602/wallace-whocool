package com.wallace.whocool.service;

import java.text.Normalizer;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** 商品与物料名共用的规范化和相似度计算，不适用于编码和包装规格。 */
final class CatalogNames {
    private CatalogNames() { }

    static String normalize(String name) {
        return Normalizer.normalize(name, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
    }

    // 相邻双字集合保留名称中的口味和规格数字，单个共同字不足以推荐不同商品或物料。
    static Set<String> pairs(String name) {
        var chars = name.codePoints().toArray();
        var result = new HashSet<String>();
        for (int i = 1; i < chars.length; i++) result.add(new String(chars, i - 1, 2));
        return result;
    }

    // Dice 系数仅衡量名称重合度。40 分以下不推荐，分数不能当成匹配正确率。
    static int similarity(String key, Set<String> left, String other) {
        if (key.isEmpty() || other.isEmpty()) return 0;
        if (key.equals(other)) return 100;
        if (left.isEmpty()) return 0;
        var right = pairs(other);
        long common = right.stream().filter(left::contains).count();
        return (int) (200 * common / (left.size() + right.size()));
    }
}
