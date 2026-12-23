package com.wallace.whocool.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import java.io.IOException;
import java.util.Map;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.io.Resources;
import org.junit.jupiter.api.Test;

/** 不连接数据库，检查两套方言实际生成的 SQL，避免新语法进入原有部署。 */
class InventoryDialectTests {
    @Test
    void originalDialectRetainsJsonbAndScopedUpsert() throws IOException {
        var config = load(null);
        assertThat(sql(config, "writeDocument")).contains("ON CONFLICT", "EXCLUDED.store_id");
        assertThat(sql(config, "ledger")).contains("TO_CHAR").doesNotContain("DATE_FORMAT");
        assertThat(sql(config, "saveLedger")).contains("AS jsonb", "remarks_json=");
        assertThat(cacheSql(config)).contains("ON CONFLICT", "jsonb");
    }

    @Test
    void mysqlBindsDecimalTextAndOnlyUpdatesSuppliedRemarks() throws IOException {
        var config = load("mysql");
        assertThat(sql(config, "writeDocument")).contains("ON DUPLICATE KEY", "inventory_documents.store_id");
        assertThat(sql(config, "ledger")).contains("DATE_FORMAT").doesNotContain("TO_CHAR");
        assertThat(sql(config, "saveLedger")).contains("remarks_json=", "version=version+1").doesNotContain("jsonb");
        var omitted = config.getMappedStatement(InventoryMapper.class.getName() + ".saveLedger")
                .getBoundSql(Map.of()).getSql();
        assertThat(omitted).contains("inputs_json=?", "owner_id=?", "account_id=?", "AND version=?")
                .doesNotContain("remarks_json");
        assertThat(cacheSql(config)).contains("ON DUPLICATE KEY").doesNotContain("jsonb");
    }

    private static String sql(MybatisConfiguration config, String method) {
        return config.getMappedStatement(InventoryMapper.class.getName() + "." + method)
                .getBoundSql(Map.of("remarks", "{}")).getSql();
    }

    private static String cacheSql(MybatisConfiguration config) {
        return config.getMappedStatement(ManyibaoBusinessCacheMapper.class.getName() + ".save")
                .getBoundSql(Map.of()).getSql();
    }

    private static MybatisConfiguration load(String id) throws IOException {
        var config = new MybatisConfiguration();
        config.setDatabaseId(id);
        config.addMapper(ManyibaoBusinessCacheMapper.class);
        String path = "mapper/InventoryMapper.xml";
        try (var stream = Resources.getResourceAsStream(path)) {
            new XMLMapperBuilder(stream, config, path, config.getSqlFragments()).parse();
        }
        return config;
    }
}
