package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** 前后端共用同一份离线省市数据，避免任意编码或跨省城市写入账号。 */
@Component
public final class ChinaRegions {
    private final Map<String, Set<String>> provinces = new HashMap<>();
    private final Map<String, String> names = new HashMap<>();

    public ChinaRegions(JsonMapper json) {
        try (var input = ChinaRegions.class.getResourceAsStream("/china-regions.json")) {
            if (input == null) throw new IllegalStateException("Missing china-regions.json");
            for (var province : json.readTree(input)) {
                names.put(province.path("code").asString(), province.path("name").asString());
                var cities = new HashSet<String>();
                for (var city : province.path("children")) {
                    cities.add(city.path("code").asString());
                    names.put(city.path("code").asString(), city.path("name").asString());
                }
                provinces.put(province.path("code").asString(), Set.copyOf(cities));
            }
        } catch (java.io.IOException error) {
            throw new IllegalStateException("Cannot load china-regions.json", error);
        }
    }

    public void validate(String province, String city) {
        if (province != null && provinces.containsKey(province)
                && (city == null || provinces.get(province).contains(city))) return;
        throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ACCOUNT_REGION", "请选择有效的省份及其下属城市");
    }

    public String name(String province, String city) {
        validate(province, city);
        return names.get(city == null ? province : city);
    }
}
