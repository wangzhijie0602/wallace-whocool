package com.wallace.whocool.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.wallace.whocool.config.UuidTypeHandler;
import java.io.IOException;
import java.util.Map;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.io.Resources;
import org.junit.jupiter.api.Test;

/** 同时验证应用使用的 MyBatis-Plus 对注解方言和动态 XML 的选择。 */
class AiDialectTests {
    @Test
    void mysqlUsesNativeJsonAndCalendarDays() throws IOException {
        var db = load("mysql");
        assertThat(sql(db, "AiConversationMapper.page")).contains("$.topic", "INTERVAL 30 DAY");
        assertThat(sql(db, "AiConversationMapper.create")).contains("AS JSON");
        assertThat(sql(db, "AiConversationMapper.interruptStale")).contains("INTERVAL 5 MINUTE");
        assertThat(sql(db, "AiUsageMapper.recover")).contains("INTERVAL 5 MINUTE");
        assertThat(sql(db, "BusinessActionMapper.lock")).contains("CURRENT_TIMESTAMP(6)", "FOR UPDATE");
        assertThat(sql(db, "OperatingAlertMapper.previous")).contains("DATEDIFF", "sales_records");
        assertThat(sql(db, "OperatingAlertMapper.ledgers")).contains("ROW_NUMBER()");
        assertThat(sql(db, "OperatingAlertMapper.change")).contains("AS JSON");
    }

    @Test
    void defaultKeepsPostgresSyntax() throws IOException {
        var db = load(null);
        assertThat(sql(db, "AiConversationMapper.page")).contains("facts->>'topic'", "INTERVAL '30 days'");
        assertThat(sql(db, "AiConversationMapper.create")).contains("AS jsonb");
        assertThat(sql(db, "AiUsageMapper.recover")).contains("INTERVAL '5 minutes'");
        assertThat(sql(db, "BusinessActionMapper.lock")).contains("clock_timestamp()", "FOR UPDATE");
        assertThat(sql(db, "OperatingAlertMapper.previous")).contains("end_date-start_date");
        assertThat(sql(db, "OperatingAlertMapper.ledgers")).contains("DISTINCT ON");
    }

    private static MybatisConfiguration load(String dialect) throws IOException {
        var db = new MybatisConfiguration();
        db.setDatabaseId(dialect);
        db.getTypeHandlerRegistry().register(new UuidTypeHandler());
        db.addMapper(AiConversationMapper.class);
        db.addMapper(AiUsageMapper.class);
        db.addMapper(BusinessActionMapper.class);
        String path = "mapper/OperatingAlertMapper.xml";
        try (var stream = Resources.getResourceAsStream(path)) {
            new XMLMapperBuilder(stream, db, path, db.getSqlFragments()).parse();
        }
        return db;
    }

    private static String sql(MybatisConfiguration db, String method) {
        return db.getMappedStatement(AiUsageMapper.class.getPackageName() + "." + method)
                .getBoundSql(Map.of("module", "sales", "span", 0)).getSql();
    }
}
