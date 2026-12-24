package com.wallace.whocool.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import java.io.IOException;
import java.util.Map;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.io.Resources;
import org.junit.jupiter.api.Test;

/** 离线检查盘点精度和备注更新条件。 */
class InventoryDialectTests {
    @Test
    void mysqlBindsDecimalTextAndOnlyUpdatesSuppliedRemarks() throws IOException {
        var config = load();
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

    private static MybatisConfiguration load() throws IOException {
        var config = new MybatisConfiguration();
        config.addMapper(ManyibaoBusinessCacheMapper.class);
        String path = "mapper/InventoryMapper.xml";
        try (var stream = Resources.getResourceAsStream(path)) {
            new XMLMapperBuilder(stream, config, path, config.getSqlFragments()).parse();
        }
        return config;
    }
}
