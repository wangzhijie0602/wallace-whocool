package com.wallace.whocool.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import java.io.IOException;
import java.util.Map;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.executor.keygen.Jdbc3KeyGenerator;
import org.apache.ibatis.io.Resources;
import org.junit.jupiter.api.Test;

/** 离线验证要货的范围约束和日期索引条件。 */
class DemandDialectTests {
    @Test
    void mysqlChecksDocumentScopeAndUsesIndexedSpan() throws IOException {
        var config = load();
        assertThat(sql(config, "DemandMapper.conversions")).contains("CAST(conversion_factor AS CHAR)");
        assertThat(sql(config, "DemandMapper.writeDocument")).contains("ON DUPLICATE KEY", "incoming.supplier_id");
        assertThat(sql(config, "DemandMapper.cache")).contains("raw_detail_json IS NULL").doesNotContain("jsonb");
        assertThat(sql(config, "DemandRecordMapper.insertRecord")).doesNotContain("jsonb", "RETURNING");
        assertThat(sql(config, "DemandRecordMapper.previous")).contains("period_days", "end_date <", "$.summary");
        assertThat(sql(config, "DemandRecordMapper.history")).contains("$.summary.sources[*].info.deliverDate");
        assertThat(sql(config, "DailyReportMapper.demandPeriod")).contains("CAST(id AS CHAR)");
    }

    private static MybatisConfiguration load() throws IOException {
        var config = new MybatisConfiguration();
        config.addMapper(DailyReportMapper.class);
        for (String path : new String[]{"mapper/DemandMapper.xml", "mapper/DemandRecordMapper.xml"}) {
            try (var stream = Resources.getResourceAsStream(path)) {
                new XMLMapperBuilder(stream, config, path, config.getSqlFragments()).parse();
            }
        }
        var insert = config.getMappedStatement(DemandRecordMapper.class.getName() + ".insertRecord");
        assertThat(insert.getKeyGenerator()).isInstanceOf(Jdbc3KeyGenerator.class);
        assertThat(insert.getKeyColumns()).containsExactly("id");
        assertThat(insert.getKeyProperties()).containsExactly("key.id");
        return config;
    }

    private static String sql(MybatisConfiguration config, String method) {
        return config.getMappedStatement(DemandMapper.class.getPackageName() + "." + method)
                .getBoundSql(Map.of()).getSql();
    }
}
