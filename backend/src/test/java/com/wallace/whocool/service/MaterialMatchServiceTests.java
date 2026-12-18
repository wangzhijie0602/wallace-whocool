package com.wallace.whocool.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.wallace.whocool.mapper.MaterialMatchMapper.Reference;
import com.wallace.whocool.vo.MaterialMatch.Draft;
import java.util.List;
import org.junit.jupiter.api.Test;

class MaterialMatchServiceTests {
    private static final Draft DRAFT = new Draft("v", "001", "蓝莓果汁", "1.5L×6", "箱", "", "毫升");

    @Test
    void prioritizesCodeThenAliasAndSpecificationAndKeepsConflicts() {
        var items = MaterialMatchService.match(DRAFT, List.of(
                new Reference("C", "蓝莓果汁", "克", "x", "蓝莓果汁", "15L×6", "箱", "克"),
                new Reference("A", "饮品", "升", "001", "果汁", "6瓶", "包", "毫升"),
                new Reference("B", "果汁", "毫升", "y", "蓝莓果汁", "１.５L * 6", "箱", "升"),
                new Reference("B", "果汁", "毫升", "z", "蓝莓果汁", "一瓶", "瓶", "升"),
                new Reference("1", "面包", "个", "1", "面包", "1.5L×6", "箱", "个")));
        assertThat(items).extracting(item -> item.code()).containsExactly("A", "B", "C");
        assertThat(items.get(0).reasons()).contains("已有同配送编码");
        assertThat(items.get(1).reasons()).contains("正式配送别名一致", "包装规格一致");
        assertThat(items.get(1).references()).hasSize(2);
        assertThat(items.get(2).warnings()).contains("已有不同包装规格，请核实换算系数", "草稿换算单位与标准单位不兼容");
        assertThat(items.get(2).reasons()).doesNotContain("包装规格一致");
    }

    @Test
    void exactDraftMaterialSuppressesSimilarNamesAndKeepsLeadingZeros() {
        var draft = new Draft("v", "supplier", "蓝莓果汁", "", "箱", "001", "");
        var coded = new Reference("001", "饮料", "升", "", "", "", "", "");
        var fuzzy = new Reference("1", "蓝莓果汁浓缩", "升", "", "", "", "", "");
        var items = MaterialMatchService.match(draft, List.of(fuzzy, coded));
        assertThat(items).hasSize(1);
        assertThat(items.getFirst().code()).isEqualTo("001");
        assertThat(items.getFirst().reasons()).contains("草稿物料编码一致");
    }

    @Test
    void fallsBackToSimilarNamesButNeverPackagingAlone() {
        var unrelated = new Reference("2", "面包", "个", "1", "面包", "1.5L×6", "箱", "个");
        assertThat(MaterialMatchService.match(DRAFT, List.of(unrelated))).isEmpty();
        var similar = new Reference("3", "蓝莓果汁浓缩", "", "", "", "", "", "");
        var matches = MaterialMatchService.match(DRAFT, List.of(unrelated, similar));
        assertThat(matches).hasSize(1);
        assertThat(matches.getFirst().reasons().getFirst()).contains("相似度");
        assertThat(matches.getFirst().warnings()).contains("缺少物料标准单位，请先维护");
    }
}
