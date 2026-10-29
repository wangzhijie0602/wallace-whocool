package com.wallace.whocool;

import java.sql.DriverManager;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import static org.assertj.core.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="TEST_DATABASE_URL",matches="jdbc:postgresql:.*")
class InventoryMaterialAutoImportMigrationTests {
    @Test
    void importsInventoryDraftsAndKeepsOtherPendingItemsAndExistingMaterialValues() throws Exception {
        String schema="inventory_auto_it_"+UUID.randomUUID().toString().replace("-","");
        String base=System.getenv("TEST_DATABASE_URL");
        if(base.contains("currentSchema"))throw new IllegalArgumentException("Unexpected database scope");
        String url=base+(base.contains("?")?"&":"?")+"currentSchema="+schema;
        String user=System.getenv("TEST_DATABASE_USERNAME"),password=System.getenv("TEST_DATABASE_PASSWORD");
        Flyway.configure().dataSource(url,user,password).schemas(schema).defaultSchema(schema).target("22").load().migrate();
        try(var connection=DriverManager.getConnection(url,user,password)) {
            if(!schema.equals(connection.getSchema()))throw new IllegalStateException("Unexpected schema");
            var jdbc=new JdbcTemplate(new SingleConnectionDataSource(connection,true));
            try {
                jdbc.update("INSERT INTO catalog_materials(code,name,standard_unit) VALUES('AUTO-OLD','正式名称','克'),('AUTO-BLANK','保留名称',NULL)");
                for(String code:java.util.List.of("AUTO-NEW","AUTO-OLD","AUTO-BLANK")) {
                    jdbc.update("""
                        INSERT INTO catalog_pending_items(target_table,record_key,data,missing_fields,source_json)
                        VALUES('catalog_materials',jsonb_build_object('code',CAST(? AS text)),
                         jsonb_build_object('code',CAST(? AS text),'name','候选名称','standard_unit','片'),'[]','{"type":"inventory"}')
                        """,code,code);
                }
                jdbc.update("INSERT INTO catalog_pending_items(target_table,record_key,data,missing_fields) VALUES('catalog_delivery_options','{"+"\"delivery_code\":\"AUTO-DELIVERY\"}', '{}'::jsonb,'[]')");
                var flyway=Flyway.configure().dataSource(url,user,password).schemas(schema).defaultSchema(schema).target("23").load();
                assertThat(flyway.migrate().migrationsExecuted).isEqualTo(1);
                assertThat(jdbc.queryForObject("SELECT name FROM catalog_materials WHERE code='AUTO-NEW'",String.class)).isEqualTo("候选名称");
                assertThat(jdbc.queryForObject("SELECT standard_unit FROM catalog_materials WHERE code='AUTO-NEW'",String.class)).isEqualTo("片");
                assertThat(jdbc.queryForObject("SELECT name FROM catalog_materials WHERE code='AUTO-OLD'",String.class)).isEqualTo("正式名称");
                assertThat(jdbc.queryForObject("SELECT standard_unit FROM catalog_materials WHERE code='AUTO-OLD'",String.class)).isEqualTo("克");
                assertThat(jdbc.queryForObject("SELECT name FROM catalog_materials WHERE code='AUTO-BLANK'",String.class)).isEqualTo("保留名称");
                assertThat(jdbc.queryForObject("SELECT standard_unit FROM catalog_materials WHERE code='AUTO-BLANK'",String.class)).isEqualTo("片");
                assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_pending_items WHERE target_table='catalog_materials'",Integer.class)).isZero();
                assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_pending_items WHERE target_table='catalog_delivery_options'",Integer.class)).isEqualTo(1);
                assertThat(jdbc.queryForObject("SELECT sync_inventory_materials('{\"rows\":[{\"code\":\"AUTO-NEW\",\"name\":\"再次读取\",\"unit\":\"克\"}]}')",Integer.class)).isZero();
                assertThat(flyway.migrate().migrationsExecuted).isZero();
            } finally {
                if(!schema.matches("inventory_auto_it_[a-f0-9]{32}") || !schema.equals(connection.getSchema()))throw new IllegalStateException("Unsafe cleanup scope");
                jdbc.execute("DROP SCHEMA "+schema+" CASCADE");
            }
        }
    }
}
