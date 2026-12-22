package com.wallace.whocool.migration;

import com.wallace.whocool.WallaceWhocoolApplication;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.MapPropertySource;

/** 仅随 mysqlDev 源集构建。连接池复用开发库校验入口，忽略本地文件中的应用数据库地址。 */
public class MysqlDevApplication {
    /** 先应用并校验开发库脚本，再启动监听回环地址的完整应用。 */
    public static void main(String[] args) throws SQLException {
        start(false, Map.of());
    }

    static ConfigurableApplicationContext start(boolean httpCheck, Map<String, Object> overrides) throws SQLException {
        MysqlDevMigration.main(new String[0]);
        WallaceWhocoolApplication.configureTunnel();
        var app = new SpringApplication(WallaceWhocoolApplication.class, MysqlDevApplication.class);
        var properties = new HashMap<>(overrides);
        // 禁止自动配置再创建独立的 Flyway 连接，避免 DATABASE_URL 等外部变量改变目标。
        properties.put("spring.flyway.enabled", false);
        properties.put("spring.sql.init.mode", "never");
        properties.put("server.address", "127.0.0.1");
        app.addInitializers(context -> context.getEnvironment().getPropertySources()
                .addFirst(new MapPropertySource("mysqlDev", properties)));
        String profiles = httpCheck ? "mysql-dev,mysql-dev-check" : "mysql-dev";
        return app.run("--spring.profiles.active=" + profiles);
    }

    /** 每条物理连接使用开发库入口的 TLS、UTC 和配方长度设置。 */
    @Bean
    HikariDataSource dataSource() throws SQLException {
        var pool = new HikariConfig();
        pool.setDataSource(MysqlDevMigration.checkedSource());
        pool.setTransactionIsolation("TRANSACTION_READ_COMMITTED");
        pool.setMinimumIdle(1);
        pool.setMaximumPoolSize(10);
        pool.setConnectionTimeout(10000);
        return new HikariDataSource(pool);
    }
}
