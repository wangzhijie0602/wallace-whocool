package com.wallace.whocool.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import java.io.IOException;
import java.util.Map;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.io.Resources;
import org.junit.jupiter.api.Test;

/** 离线验证工时计薪和名称版本相互独立，排班更新按用户和版本限定。 */
class StaffDialectTests {
    @Test
    void defaultDatabaseKeepsJsonbRates() throws IOException {
        var config = load(null);
        assertThat(sql(config, "WorkHoursMapper.saveRates")).contains("hourly_rates=?::jsonb");
        verifyVersions(config);
    }

    @Test
    void mysqlBindsRatesWithoutPostgresCasts() throws IOException {
        var config = load("mysql");
        assertThat(sql(config, "WorkHoursMapper.saveRates")).contains("hourly_rates=?,").doesNotContain("::jsonb");
        verifyVersions(config);
    }

    private static void verifyVersions(MybatisConfiguration config) {
        assertThat(sql(config, "WorkHoursMapper.saveRates"))
                .contains("hourly_rates_version=hourly_rates_version+1", "owner_id=? AND id=? AND hourly_rates_version=?")
                .doesNotContain("version=version+1");
        assertThat(sql(config, "WorkHoursMapper.rename")).contains("version=version+1", "owner_id=? AND id=? AND version=?")
                .doesNotContain("hourly_rates", "RETURNING");
        assertThat(sql(config, "WorkHoursMapper.summary")).doesNotContain("source_file,", "calculation_json", "hourly_rates");
        assertThat(sql(config, "ScheduleMapper.save")).contains("version=version+1", "owner_id=? AND id=? AND version=?");
        assertThat(sql(config, "ScheduleMapper.delete")).contains("owner_id=? AND id=? AND version=?");
    }

    private static MybatisConfiguration load(String databaseId) throws IOException {
        var config = new MybatisConfiguration();
        config.setDatabaseId(databaseId);
        config.addMapper(ScheduleMapper.class);
        String path = "mapper/WorkHoursMapper.xml";
        try (var stream = Resources.getResourceAsStream(path)) {
            new XMLMapperBuilder(stream, config, path, config.getSqlFragments()).parse();
        }
        return config;
    }

    private static String sql(MybatisConfiguration config, String method) {
        return config.getMappedStatement(WorkHoursMapper.class.getPackageName() + "." + method)
                .getBoundSql(Map.of()).getSql();
    }
}
