package com.wallace.whocool.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import java.io.IOException;
import java.util.Map;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.io.Resources;
import org.junit.jupiter.api.Test;

/** 离线核对报废原件、历史和日报的方言选择。 */
class ScrapDialectTests {
    @Test
    void postgresKeepsScopedConflictAndJsonb() throws IOException {
        var config = load(null);
        assertThat(sql(config, "ScrapMapper.writeBill")).contains("ON CONFLICT", "EXCLUDED.store_id");
        assertThat(sql(config, "ScrapMapper.cache")).contains("AS jsonb", "raw_detail_json IS NULL");
        assertThat(sql(config, "ScrapMapper.saveCatalog")).contains("ON CONFLICT", "AS jsonb");
        assertThat(sql(config, "ScrapRecordMapper.insertRecord")).contains("AS jsonb");
        assertThat(sql(config, "ScrapRecordMapper.history")).contains("jsonb_path_query_array");
        assertThat(sql(config, "DailyReportMapper.scrapPeriod")).contains("id::text");
    }

    @Test
    void mysqlResetsDetailBeforeChangingStatus() throws IOException {
        var config = load("mysql");
        assertThat(sql(config, "ScrapMapper.writeBill")).contains("ON DUPLICATE KEY", "incoming.store_id")
                .containsSubsequence("raw_detail_json=IF", "detail_fetched_at=IF", "store_name=IF", "status=IF");
        assertThat(sql(config, "ScrapMapper.cache")).contains("raw_detail_json IS NULL").doesNotContain("jsonb");
        assertThat(sql(config, "ScrapMapper.saveCatalog")).contains("scrap_catalogs.owner_id=incoming.owner_id");
        assertThat(sql(config, "ScrapRecordMapper.insertRecord")).doesNotContain("jsonb", "RETURNING");
        assertThat(sql(config, "ScrapRecordMapper.list")).contains("$.sources[*].info.billDate");
        assertThat(sql(config, "DailyReportMapper.scrapPeriod")).contains("CAST(id AS CHAR)");
    }

    private static MybatisConfiguration load(String id) throws IOException {
        var config = new MybatisConfiguration();
        config.setDatabaseId(id);
        config.addMapper(DailyReportMapper.class);
        for (String path : new String[]{"mapper/ScrapMapper.xml", "mapper/ScrapRecordMapper.xml"}) {
            try (var stream = Resources.getResourceAsStream(path)) {
                new XMLMapperBuilder(stream, config, path, config.getSqlFragments()).parse();
            }
        }
        var insert = config.getMappedStatement(ScrapRecordMapper.class.getName() + ".insertRecord");
        assertThat(insert.getKeyColumns()).containsExactly("id");
        assertThat(insert.getKeyProperties()).containsExactly("key.id");
        return config;
    }

    private static String sql(MybatisConfiguration config, String method) {
        return config.getMappedStatement(ScrapMapper.class.getPackageName() + "." + method)
                .getBoundSql(Map.of()).getSql();
    }
}
