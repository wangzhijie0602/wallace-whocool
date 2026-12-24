package com.wallace.whocool;

import java.sql.Statement;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;

/** 测试数据中的 UUID 按 MySQL CHAR(36) 绑定，插入时通过 JDBC 读取自增主键。 */
final class MysqlFixtures extends JdbcTemplate {
    MysqlFixtures(DataSource source) {
        super(source);
    }

    private static Object[] params(Object[] values) {
        return Arrays.stream(values).map(v -> v instanceof UUID ? v.toString() : v).toArray();
    }

    @Override
    public int update(String query, Object... args) {
        return super.update(query, params(args));
    }

    @Override
    public <T> T queryForObject(String query, Class<T> type, Object... args) {
        return super.queryForObject(query, type, params(args));
    }

    static long insert(JdbcTemplate jdbc, String sql, Object... args) {
        var key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var ps = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            int index = 1;
            for (var value : params(args)) {
                ps.setObject(index++, value);
            }
            return ps;
        }, key);
        return key.getKey().longValue();
    }

    @Override
    public Map<String, Object> queryForMap(String query, Object... args) {
        return super.queryForMap(query, params(args));
    }

    @Override
    public List<Map<String, Object>> queryForList(String query, Object... args) {
        return super.queryForList(query, params(args));
    }

    @Override
    public <T> List<T> queryForList(String query, Class<T> type, Object... args) {
        return super.queryForList(query, type, params(args));
    }
}
