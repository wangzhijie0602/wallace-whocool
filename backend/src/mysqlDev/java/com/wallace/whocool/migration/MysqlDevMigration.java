package com.wallace.whocool.migration;

import java.sql.SQLException;
import javax.sql.DataSource;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.flywaydb.core.Flyway;

/** 独立开发库迁移入口。忽略应用数据源与外部 JDBC URL，防止误切换目标库。 */
public final class MysqlDevMigration {
    private static final String DATABASE = "wallace-whocool-dev";
    // 仅扩大当前连接的配方汇总长度，不修改共享实例的全局参数。
    private static final String OPTIONS = "?sslMode=REQUIRED&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true"
            + "&sessionVariables=group_concat_max_len=16777216&connectTimeout=8000&socketTimeout=60000";

    private MysqlDevMigration() {
    }

    /**
     * 在 Flyway 创建历史表之前核对实际数据库，迁移后再次校验脚本校验和。
     * @param args 不接受覆盖目标库的命令行参数
     * @throws SQLException 连接失败或实际数据库不符合约定
     */
    public static void main(String[] args) throws SQLException {
        if (args.length != 0) {
            throw new IllegalArgumentException("开发库迁移不接受命令行参数");
        }
        Flyway flyway = Flyway.configure()
                .dataSource(checkedSource())
                .locations("classpath:db/mysql")
                .failOnMissingLocations(true)
                .createSchemas(false)
                .baselineOnMigrate(false)
                .cleanDisabled(true)
                .load();
        int applied = flyway.migrate().migrationsExecuted;
        flyway.validate();
        System.out.printf("%s 校验通过，本次执行 %d 个迁移。%n", DATABASE, applied);
    }

    static DataSource checkedSource() throws SQLException {
        String host = required("MYSQL_DEV_HOST");
        // 只允许单个主机，避免拼入备用地址、库名或覆盖连接参数。
        if (!host.matches("[A-Za-z0-9][A-Za-z0-9.-]*")) {
            throw new IllegalArgumentException("开发库地址只能填写单个主机名或 IPv4 地址");
        }
        String url = "jdbc:mysql://" + host + ":3306/" + DATABASE + OPTIONS;
        String user = required("MYSQL_DEV_USER");
        String password = required("MYSQL_DEV_PASSWORD");
        var source = new UnpooledDataSource("com.mysql.cj.jdbc.Driver", url, user, password);
        try (var connection = source.getConnection();
                var statement = connection.createStatement();
                var result = statement.executeQuery("SELECT DATABASE(), VERSION()")) {
            if (!result.next() || !DATABASE.equals(result.getString(1)) || !result.getString(2).startsWith("8.4.")) {
                throw new SQLException("目标必须是指定的 MySQL 8.4 开发库");
            }
        }
        return source;
    }

    private static String required(String key) {
        String value = System.getenv(key);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("缺少开发库环境变量 " + key);
        }
        return value;
    }
}
