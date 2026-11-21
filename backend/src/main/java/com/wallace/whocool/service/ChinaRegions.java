package com.wallace.whocool.service;

import com.wallace.whocool.common.ApiException;
import java.io.IOException;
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
    private final Map<String, Set<String>> provinces;
    private final Map<String, String> names;

    public ChinaRegions(JsonMapper json) {
        Map<String, Set<String>> provinceCities = new HashMap<>();
        Map<String, String> regionNames = new HashMap<>();
        try (var input = ChinaRegions.class.getResourceAsStream("/china-regions.json")) {
            if (input == null) {
                throw new IllegalStateException("Missing china-regions.json");
            }
            for (var province : json.readTree(input)) {
                String provinceCode = province.path("code").asString();
                regionNames.put(provinceCode, province.path("name").asString());
                var cities = new HashSet<String>();
                for (var city : province.path("children")) {
                    String cityCode = city.path("code").asString();
                    cities.add(cityCode);
                    regionNames.put(cityCode, city.path("name").asString());
                }
                provinceCities.put(provinceCode, Set.copyOf(cities));
            }
        } catch (IOException error) {
            throw new IllegalStateException("Cannot load china-regions.json", error);
        }
        provinces = Map.copyOf(provinceCities);
        names = Map.copyOf(regionNames);
    }

    /** 仅接受已知省份及其下属城市。城市为 null 时校验省级选项。 */
    public void validate(String province, String city) {
        Set<String> cities = province == null ? null : provinces.get(province);
        if (cities != null && (city == null || cities.contains(city))) {
            return;
        }
        throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ACCOUNT_REGION", "请选择有效的省份及其下属城市");
    }

    public String name(String province, String city) {
        validate(province, city);
        return names.get(city == null ? province : city);
    }
}
