package com.wallace.whocool;

import static org.assertj.core.api.Assertions.*;
import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.service.ChinaRegions;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ChinaRegionsTests {
    @Test void supportsMainlandProvincesMunicipalitiesAndDirectlyAdministeredCities() throws Exception {
        var json = JsonMapper.builder().build();
        var regions = new ChinaRegions(json);
        try (var input = getClass().getResourceAsStream("/china-regions.json")) {
            var data = json.readTree(input);
            assertThat(data.size()).isEqualTo(31);
            for (var province : data) {
                regions.validate(province.path("code").asString(), null);
                for (var city : province.path("children"))
                    regions.validate(province.path("code").asString(), city.path("code").asString());
            }
        }
        assertThatThrownBy(() -> regions.validate(null, null)).isInstanceOf(ApiException.class);
        regions.validate("11", "110100");
        regions.validate("42", "429004");
        regions.validate("65", "659012");
        assertThat(regions.name("13",null)).isEqualTo("河北省");
        assertThat(regions.name("13","130900")).isEqualTo("沧州市");
        assertThat(regions.name("11","110100")).isEqualTo("北京市");
        assertThatThrownBy(() -> regions.validate("11", "130900")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> regions.validate(null, "130900")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> regions.validate("99", null)).isInstanceOf(ApiException.class);
    }
}
