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

/** 仅供 HTTP 集成测试使用。连接池复用开发库校验入口，忽略本地文件中的应用数据库地址。 */
public class HttpTestApplication {
    /** HTTP 验证仅监听本机，不加载开发人员的启动配置。 */
    static ConfigurableApplicationContext start(Map<String, Object> overrides) throws SQLException {
        WallaceWhocoolApplication.configureTunnel();
        var app = new SpringApplication(WallaceWhocoolApplication.class, HttpTestApplication.class);
        var properties = new HashMap<>(overrides);
        // 禁止自动配置再创建独立的 Flyway 连接，避免 DATABASE_URL 等外部变量改变目标。
        properties.put("spring.flyway.enabled", false);
        properties.put("spring.sql.init.mode", "never");
        properties.put("server.address", "127.0.0.1");
        app.addInitializers(context -> context.getEnvironment().getPropertySources()
                .addFirst(new MapPropertySource("httpCheck", properties)));
        return app.run("--spring.profiles.active=mysql-dev-check");
    }

    /** 每条物理连接使用开发库入口的 TLS、UTC 和配方长度设置。 */
    @Bean
    HikariDataSource dataSource() throws SQLException {
        var pool = new HikariConfig();
        pool.setDataSource(MysqlTestDatabase.checkedSource());
        pool.setTransactionIsolation("TRANSACTION_READ_COMMITTED");
        pool.setMinimumIdle(1);
        pool.setMaximumPoolSize(10);
        pool.setConnectionTimeout(10000);
        return new HikariDataSource(pool);
    }
}
