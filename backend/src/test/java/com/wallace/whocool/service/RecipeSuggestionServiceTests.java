package com.wallace.whocool.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RecipeSuggestionServiceTests {
    private int score(String name, String other) {
        var key = CatalogNames.normalize(name);
        return CatalogNames.similarity(key, CatalogNames.pairs(key), CatalogNames.normalize(other));
    }

    @Test
    void normalizesWidthAndPunctuationButKeepsSizeAndFlavour() {
        assertThat(score("Ａ 香辣鸡腿堡", "a（香辣鸡腿堡）")).isEqualTo(100);
        assertThat(score("香辣鸡腿堡", "香辣鸡腿堡双层")).isBetween(40, 99);
        assertThat(score("可乐500ml", "可乐300ml")).isLessThan(100);
        assertThat(score("鸡腿堡", "鸡米花")).isZero();
        assertThat(score("！", "！")).isZero();
    }
}
