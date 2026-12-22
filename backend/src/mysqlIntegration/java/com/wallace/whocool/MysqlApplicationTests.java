package com.wallace.whocool;

import com.wallace.whocool.migration.MysqlSandbox;
import java.util.List;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** 保留正式应用的事务、会话和调度线程，只改变测试数据源和测试夹具。 */
@Import(MysqlApplicationTests.Isolation.class)
class MysqlApplicationTests extends ApplicationContracts {
    @TestConfiguration(proxyBeanMethods = false)
    static class Isolation {
        @Bean
        MysqlSandbox isolatedDataSource() throws Exception {
            return new MysqlSandbox();
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry properties) {
        properties.add("spring.flyway.enabled", () -> false);
        properties.add("spring.sql.init.mode", () -> "never");
        properties.add("server.address", () -> "127.0.0.1");
    }

    @Override
    boolean mysql() {
        return true;
    }

    @Override
    boolean hasLegacyCache() {
        return ((MysqlSandbox) jdbc.getDataSource()).hasLegacyCache();
    }

    @Override
    void resetTables() {
        if (!(jdbc.getDataSource() instanceof MysqlSandbox)) {
            throw new IllegalStateException("测试库未隔离");
        }
        jdbc = new MysqlFixtures(jdbc.getDataSource());
        for (String name : List.of("spring_session", "app_user_roles", "ai_settings", "app_users",
                "manyibao_business_cache", "ai_call_usage", "ai_daily_calls", "catalog_material_match_confirmations",
                "catalog_pending_items", "catalog_delivery_supplier_aliases", "catalog_delivery_options",
                "catalog_recipe_lines", "catalog_materials", "catalog_products", "catalog_delivery_suppliers",
                "catalog_supplier_materials")) {
            jdbc.update("DELETE FROM " + name);
        }
        jdbc.update("""
                INSERT INTO catalog_materials(code,name,standard_unit)
                VALUES ('11003','腿肉','片'),('21003','汉堡面包','个'),('21004','沙拉酱（香甜味）','克')
                """);
    }
}
