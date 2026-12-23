package com.wallace.whocool;

import java.sql.Statement;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;

/** 只转换共享测试直接构造的夹具 SQL，应用 Mapper 仍由 MyBatis 按真实方言选择。 */
final class MysqlFixtures extends JdbcTemplate {
    MysqlFixtures(DataSource source) {
        super(source);
    }

    private static Object[] params(Object[] values) {
        return Arrays.stream(values).map(v -> v instanceof UUID ? v.toString() : v).toArray();
    }

    private static String sql(String source) {
        // 模拟并发改动时，直接写表也要像正式 Mapper 一样推进版本，才能验证旧凭证被拒绝。
        return source.replaceFirst("^UPDATE (catalog_materials|catalog_products|catalog_recipe_lines) SET ",
                        "UPDATE $1 SET row_version=row_version+1, ")
                .replace("xmin::text", "CAST(row_version AS CHAR)")
                .replace("quantity::text", "TRIM(TRAILING '.' FROM TRIM(TRAILING '0' FROM CAST(quantity AS CHAR)))")
                .replace("::text", "").replace("::date", "").replace("::uuid", "")
                .replace("CAST(? AS jsonb)", "?").replace("::jsonb", "")
                .replace("jsonb_array_length(", "JSON_LENGTH(")
                .replace("jsonb_set(data,'{supplier_name}',", "JSON_SET(data,'$.supplier_name',")
                .replace("'\"人工修订\"'", "'人工修订'")
                .replaceAll("(\\w+)->>'(\\w+)'", "NULLIF(JSON_UNQUOTE(JSON_EXTRACT($1,'\\$.$2')), 'null')")
                .replace("timestamp '2026-10-01' + ? * interval '1 minute'", "TIMESTAMPADD(MINUTE, ?, '2026-10-01')")
                .replace("now() + ? * interval '1 day'", "TIMESTAMPADD(DAY, ?, NOW(6))")
                .replaceAll("interval '(\\d+) (day|minute)s?'", "INTERVAL $1 $2")
                .replace("(now() AT TIME ZONE 'Asia/Shanghai') - 1", "DATE(UTC_TIMESTAMP()+INTERVAL 8 HOUR)-INTERVAL 1 DAY")
                .replace("(now() AT TIME ZONE 'Asia/Shanghai')", "DATE(UTC_TIMESTAMP()+INTERVAL 8 HOUR)")
                .replace("ON CONFLICT(code) DO UPDATE SET", "ON DUPLICATE KEY UPDATE");
    }

    @Override
    public int update(String query, Object... args) {
        return super.update(sql(query), params(args));
    }

    @Override
    public int update(String query) {
        return super.update(sql(query));
    }

    @Override
    public <T> T queryForObject(String query, Class<T> type) {
        return queryForObject(query, type, new Object[0]);
    }

    @Override
    public <T> T queryForObject(String query, Class<T> type, Object... args) {
        String statement = sql(query).strip();
        if (!statement.endsWith(" RETURNING id")) {
            return super.queryForObject(statement, type, params(args));
        }
        var key = new GeneratedKeyHolder();
        super.update(connection -> {
            var ps = connection.prepareStatement(statement.replace(" RETURNING id", ""), Statement.RETURN_GENERATED_KEYS);
            int index = 1;
            for (var value : params(args)) {
                ps.setObject(index++, value);
            }
            return ps;
        }, key);
        return type.cast(key.getKey().longValue());
    }

    @Override
    public Map<String, Object> queryForMap(String query) {
        return super.queryForMap(sql(query));
    }

    @Override
    public Map<String, Object> queryForMap(String query, Object... args) {
        return super.queryForMap(sql(query), params(args));
    }

    @Override
    public List<Map<String, Object>> queryForList(String query, Object... args) {
        return super.queryForList(sql(query), params(args));
    }

    @Override
    public <T> List<T> queryForList(String query, Class<T> type, Object... args) {
        return super.queryForList(sql(query), type, params(args));
    }
}
