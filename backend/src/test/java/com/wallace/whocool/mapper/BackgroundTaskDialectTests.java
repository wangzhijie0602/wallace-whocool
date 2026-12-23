package com.wallace.whocool.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.wallace.whocool.config.UuidTypeHandler;
import java.io.IOException;
import java.util.Map;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.io.Resources;
import org.junit.jupiter.api.Test;

class BackgroundTaskDialectTests {
    @Test
    void mysqlUsesRowLocksAndNativeJson() throws IOException {
        var config = load("mysql");
        assertThat(sql(config, "lockCapacity")).contains("application_locks", "FOR UPDATE");
        assertThat(sql(config, "start")).contains("INTERVAL 3 MINUTE");
        assertThat(sql(config, "succeed")).contains("AS JSON", "lease_until >= CURRENT_TIMESTAMP");
        assertThat(sql(config, "activeId")).contains("AS JSON");
    }

    @Test
    void defaultKeepsPostgresDialect() throws IOException {
        var config = load(null);
        assertThat(sql(config, "lockCapacity")).contains("pg_advisory_xact_lock");
        assertThat(sql(config, "start")).contains("INTERVAL '3 minutes'");
        assertThat(sql(config, "succeed")).contains("AS jsonb", "lease_until >= CURRENT_TIMESTAMP");
        assertThat(sql(config, "activeId")).contains("AS jsonb");
    }

    private static MybatisConfiguration load(String databaseId) throws IOException {
        var config = new MybatisConfiguration();
        config.setDatabaseId(databaseId);
        config.getTypeHandlerRegistry().register(new UuidTypeHandler());
        String path = "mapper/BackgroundTaskMapper.xml";
        try (var stream = Resources.getResourceAsStream(path)) {
            new XMLMapperBuilder(stream, config, path, config.getSqlFragments()).parse();
        }
        assertThat(sql(config, "lockNext")).contains("FOR UPDATE OF waiting SKIP LOCKED");
        assertThat(sql(config, "fail")).contains("execution_token=?", "lease_until >= CURRENT_TIMESTAMP");
        return config;
    }

    private static String sql(MybatisConfiguration config, String method) {
        return config.getMappedStatement(BackgroundTaskMapper.class.getName() + "." + method)
                .getBoundSql(Map.of()).getSql().replaceAll("\\s+", " ");
    }
}
