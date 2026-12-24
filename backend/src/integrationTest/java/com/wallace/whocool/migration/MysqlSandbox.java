package com.wallace.whocool.migration;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.AbstractDataSource;

/** 真实 HTTP 测试跨连接运行，只在固定开发库内创建本轮专属的空表和视图。 */
public final class MysqlSandbox extends AbstractDataSource implements AutoCloseable {
    private static final Pattern CREATE = Pattern.compile("^CREATE (?:SQL SECURITY INVOKER )?(TABLE|VIEW) (\\w+)");
    private static final Pattern TOKEN = Pattern.compile("'(?:''|[^'])*'|\\b[a-zA-Z_]\\w*\\b");
    private static final Pattern WRITE = Pattern.compile(
            "(?i)^(?:INSERT(?: IGNORE)? INTO|UPDATE|DELETE FROM|ALTER TABLE)\\s+(\\w+)\\b");
    private static final Pattern DEPENDENCY = Pattern.compile(
            "(?i)\\b(?:REFERENCES|FROM(?!\\s+(?:TRIM|CAST)\\()|JOIN)\\s+([\\w.]+)");
    private static final Pattern CTE_WRITE = Pattern.compile("(?i)\\b(?:DELETE|UPDATE|INSERT|REPLACE)\\b");
    private final String prefix = "it_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16) + "_";
    private final Map<String, String> names = new HashMap<>();
    private final List<String> drops = new ArrayList<>();
    private final HikariDataSource pool;

    /** 复用开发库校验，不创建数据库或修改已有 Flyway 历史。 */
    public MysqlSandbox() throws SQLException, IOException {
        this(jdbc -> { });
    }

    // MySQL 的 V1、V2 合并了旧库结构和授权。用同一套隔离规则在 V3 前装入历史样本。
    MysqlSandbox(Consumer<JdbcTemplate> beforeUpgrade) throws SQLException, IOException {
        var config = new HikariConfig();
        config.setDataSource(MysqlTestDatabase.checkedSource());
        config.setMaximumPoolSize(10);
        config.setMinimumIdle(2);
        config.setTransactionIsolation("TRANSACTION_READ_COMMITTED");
        pool = new HikariDataSource(config);
        System.out.println("MySQL 独立测试前缀 " + prefix);
        try {
            var scripts = new PathMatchingResourcePatternResolver().getResources("classpath:db/mysql/V*.sql");
            Arrays.sort(scripts, Comparator.comparingInt(MysqlSandbox::version));
            if (scripts.length < 13) {
                throw new IllegalStateException("缺少 MySQL 基线");
            }
            try (var c = pool.getConnection(); var st = c.createStatement()) {
                int expected = 1;
                for (var script : scripts) {
                    if (version(script) != expected++) {
                        throw new IllegalStateException("迁移版本重复或不连续");
                    }
                    if (version(script) == 3) {
                        beforeUpgrade.accept(new JdbcTemplate(this));
                    }
                    String source = script.getContentAsString(StandardCharsets.UTF_8).replaceAll("(?m)^\\s*--.*$", "");
                    for (String item : source.split(";\\s*(?:\\R|$)")) {
                        String sql = item.strip();
                        if (!sql.isEmpty()) {
                            install(st, sql);
                        }
                    }
                }
            }
        } catch (Exception failed) {
            try {
                close();
            } catch (SQLException cleanup) {
                failed.addSuppressed(cleanup);
            }
            throw failed;
        }
    }

    private static int version(Resource resource) {
        String name = resource.getFilename();
        return Integer.parseInt(name.substring(1, name.indexOf("__")));
    }

    private void install(Statement st, String sql) throws SQLException {
        var create = CREATE.matcher(sql);
        if (create.find()) {
            String name = create.group(2);
            String physical = prefix + name;
            names.put(name.toLowerCase(Locale.ROOT), physical);
            String ddl = rewrite(sql);
            if (!ddl.startsWith(sql.substring(0, create.start(2)) + physical)) {
                throw new SQLException("拒绝未隔离的建表语句");
            }
            checkDependencies(ddl);
            st.execute(ddl);
            // 不使用 IF NOT EXISTS。只记录本次成功创建的对象，即使重名也不能删除已有对象。
            drops.add("DROP " + create.group(1) + " " + physical);
        } else {
            if (!sql.startsWith("ALTER TABLE ") && !sql.startsWith("INSERT INTO ")) {
                throw new SQLException("未识别的迁移语句");
            }
            String ddl = scoped(sql, true).replace("ADD CONSTRAINT ", "ADD CONSTRAINT " + prefix);
            checkDependencies(ddl);
            st.execute(ddl);
        }
    }

    // 当前基线的外键、视图和初始化查询只能引用本轮已经登记的对象。
    private void checkDependencies(String sql) throws SQLException {
        Matcher dependencies = DEPENDENCY.matcher(sql);
        while (dependencies.find()) {
            if (!names.containsValue(dependencies.group(1))) {
                throw new SQLException("迁移依赖未隔离");
            }
        }
    }

    // 只替换已登记的标识符，保留锁名、JSON 和目标表名等字符串常量。
    private String rewrite(String sql) {
        return TOKEN.matcher(sql).replaceAll(match -> Matcher.quoteReplacement(
                names.getOrDefault(match.group().toLowerCase(Locale.ROOT), match.group())));
    }

    private String scoped(String input, boolean installing) throws SQLException {
        String sql = rewrite(input.strip());
        String normalized = sql.replaceAll("\\s+", " ");
        var write = WRITE.matcher(normalized);
        if (sql.contains(";") || normalized.contains("/*") || sql.contains("--")) {
            throw new SQLException("不支持的测试 SQL");
        }
        if (write.find()) {
            String tail = normalized.substring(write.end()).stripLeading();
            String upper = normalized.toUpperCase(Locale.ROOT);
            if (!names.containsValue(write.group(1)) || tail.startsWith(".")
                    || (!installing && upper.startsWith("ALTER"))
                    || (upper.startsWith("UPDATE") && !tail.regionMatches(true, 0, "SET ", 0, 4))) {
                throw new SQLException("禁止修改本次表集外的对象");
            }
        } else if (!normalized.matches("(?i)^(SELECT|WITH) .*") || !sql.contains(prefix)
                || (normalized.regionMatches(true, 0, "WITH ", 0, 5) && CTE_WRITE.matcher(normalized).find())) {
            throw new SQLException("拒绝非测试表 SQL");
        }
        return sql;
    }

    /** 只检查本轮前缀下已废弃的原始响应缓存表，不查询其他轮次或已有业务表。 */
    public boolean hasLegacyCache() {
        return new JdbcTemplate(pool).queryForObject("""
                SELECT COUNT(*) FROM information_schema.tables
                WHERE table_schema=DATABASE() AND table_name=?
                """, Integer.class, prefix + "manyibao_response_cache") > 0;
    }

    @Override
    public Connection getConnection() throws SQLException {
        return wrap(Connection.class, pool.getConnection());
    }

    @Override
    public Connection getConnection(String username, String password) throws SQLException {
        throw new SQLException("不允许覆盖开发库账号");
    }

    // Spring Session、MyBatis、JdbcTemplate 和调度线程在 JDBC 边界共用同一映射。
    private <T> T wrap(Class<T> type, T target) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
            String operation = method.getName();
            if (operation.equals("unwrap") || operation.equals("setCatalog") || operation.equals("setSchema")
                    || operation.equals("prepareCall")) {
                throw new SQLException("不允许绕过测试数据源");
            }
            if (args != null && args.length > 0 && args[0] instanceof String sql
                    && (operation.startsWith("prepare") || operation.startsWith("execute") || operation.equals("addBatch"))) {
                args[0] = scoped(sql, false);
            }
            try {
                Object result = method.invoke(target, args);
                if (result instanceof PreparedStatement ps) {
                    return wrap(PreparedStatement.class, ps);
                }
                if (result instanceof Statement st) {
                    return wrap(Statement.class, st);
                }
                if (result instanceof Connection connection) {
                    return wrap(Connection.class, connection);
                }
                return result;
            } catch (InvocationTargetException ex) {
                throw ex.getCause();
            }
        }));
    }

    /** 逆序清理，保持外键检查开启，不按前缀批量搜索或删除其他轮次对象。 */
    @Override
    public synchronized void close() throws SQLException {
        if (pool.isClosed()) {
            return;
        }
        try (pool; var connection = pool.getConnection(); var st = connection.createStatement()) {
            SQLException failure = null;
            for (String drop : drops.reversed()) {
                try {
                    st.execute(drop);
                } catch (SQLException ex) {
                    if (failure == null) {
                        failure = ex;
                    } else {
                        failure.addSuppressed(ex);
                    }
                }
            }
            if (failure != null) {
                throw failure;
            }
        }
        System.out.println("已清理本轮 " + drops.size() + " 个对象 " + prefix);
    }
}
