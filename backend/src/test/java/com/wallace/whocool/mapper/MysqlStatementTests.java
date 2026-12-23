package com.wallace.whocool.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.wallace.whocool.config.UuidTypeHandler;
import com.wallace.whocool.service.CatalogTables;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/** 不连接数据库，逐条检查 MySQL 方言实际渲染的 SQL，允许默认 PostgreSQL 分支保留。 */
class MysqlStatementTests {
    private static final Pattern POSTGRES = Pattern.compile(
            "(?i)::[a-z]|\\b(ILIKE|jsonb\\w*|xmin|pg_\\w+|date_trunc|clock_timestamp|unnest|array_agg|"
            + "string_agg|generate_series|to_char|nextval|bool_or|bool_and)\\b|ON CONFLICT|DISTINCT ON|"
            + "NULLS (FIRST|LAST)|IS (NOT )?DISTINCT FROM|FILTER *\\(|AT TIME ZONE|INTERVAL '[^']+ [a-z]+'|"
            + "RETURNING (?!CHAR\\()|->>? *'(?!\\$)");

    @Test
    void allMysqlStatementsUseCompatibleSyntax() throws Exception {
        var db = new MybatisConfiguration();
        db.setDatabaseId("mysql");
        db.getTypeHandlerRegistry().register(new UuidTypeHandler());
        var resources = new PathMatchingResourcePatternResolver();
        for (var resource : resources.getResources("classpath*:mapper/*.xml")) {
            try (var input = resource.getInputStream()) {
                new XMLMapperBuilder(input, db, resource.toString(), db.getSqlFragments()).parse();
            }
        }
        for (var file : resources.getResources("classpath*:com/wallace/whocool/mapper/*Mapper.class")) {
            var type = Class.forName(getClass().getPackageName() + "." + file.getFilename().replace(".class", ""));
            if (type.isInterface() && !db.hasMapper(type)) db.addMapper(type);
        }
        var failures = new ArrayList<String>();
        var statements = db.getMappedStatementNames().stream().filter(name -> name.contains("."))
                .map(db::getMappedStatement).toList();
        assertThat(statements).isNotEmpty();
        for (var statement : statements) {
            for (String module : List.of("sales", "scrap", "demand")) {
                var sql = statement.getBoundSql(parameters(module)).getSql().replaceAll("\\s+", " ");
                var match = POSTGRES.matcher(sql);
                if (match.find()) failures.add(statement.getId() + " " + match.group());
            }
        }
        System.out.println("MySQL 映射语句数 " + statements.size());
        assertThat(failures).isEmpty();
    }

    private static Map<String, Object> parameters(String module) {
        var params = new HashMap<String, Object>();
        for (var name : List.of("codes", "ids", "kinds", "products", "rows", "tokens")) {
            params.put(name, List.of(name.equals("rows") || name.equals("products") ? Map.of() : "sample"));
        }
        boolean sales = module.equals("sales");
        params.put("module", module);
        params.put("table", CatalogTables.require(sales ? "catalog_products" : "catalog_materials"));
        params.put("values", sales ? Map.of("name", "测试") : Map.of("standard_unit", "克"));
        params.put("kind", sales ? "products" : "materials");
        params.put("retry", sales);
        params.put("status", sales ? "MISSING" : "");
        params.put("target", sales ? "products" : "");
        if (!sales) {
            params.put("pattern", "%");
            params.put("span", 0);
            params.put("remarks", "{}");
            params.put("snapshot", "{}");
        }
        return params;
    }
}
