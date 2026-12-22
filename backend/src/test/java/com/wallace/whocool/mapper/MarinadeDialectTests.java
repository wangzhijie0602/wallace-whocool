package com.wallace.whocool.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.wallace.whocool.config.UuidTypeHandler;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 只生成 SQL，验证默认部署与 MySQL 的逐日缓存冲突处理。 */
class MarinadeDialectTests {
    @Test
    void defaultDialectKeepsJsonbAndUniqueDateConflict() {
        var config = load(null);
        assertThat(sql(config, "create")).contains("AS jsonb");
        assertThat(sql(config, "cacheDay")).contains("ON CONFLICT (account_id, owner_id, sales_date) DO NOTHING");
    }

    @Test
    void mysqlSkipsExistingRowsAndLocksTheWinningDay() {
        var config = load("mysql");
        assertThat(sql(config, "create")).doesNotContain("jsonb");
        assertThat(sql(config, "cacheDay")).contains("c.owner_id=a.owner_id", "c.sales_date=?", "c.account_id IS NULL")
                .doesNotContain("ON CONFLICT", "IGNORE", "jsonb");
        assertThat(sql(config, "lockedDay")).contains("FOR UPDATE");
        assertThat(sql(config, "rename")).contains("version=version+1", "AND version=?").doesNotContain("RETURNING");
        assertThat(sql(config, "summary")).doesNotContain("daily_sales_json");
    }

    private static MybatisConfiguration load(String database) {
        var config = new MybatisConfiguration();
        config.setDatabaseId(database);
        config.getTypeHandlerRegistry().register(new UuidTypeHandler());
        config.addMapper(MarinadeMapper.class);
        return config;
    }

    private static String sql(MybatisConfiguration config, String method) {
        return config.getMappedStatement(MarinadeMapper.class.getName() + "." + method)
                .getBoundSql(Map.of()).getSql();
    }
}
