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
class InventoryMaterialDraftMigrationTests {
    @Test
    void backfillsDocumentAndLedgerCachesOnceWithoutChangingFormalMaterials() throws Exception {
        String schema="inventory_draft_it_"+UUID.randomUUID().toString().replace("-","");
        String base=System.getenv("TEST_DATABASE_URL");
        if(base.contains("currentSchema"))throw new IllegalArgumentException("Unexpected database scope");
        String url=base+(base.contains("?")?"&":"?")+"currentSchema="+schema;
        String user=System.getenv("TEST_DATABASE_USERNAME"),password=System.getenv("TEST_DATABASE_PASSWORD");
        Flyway.configure().dataSource(url,user,password).schemas(schema).defaultSchema(schema).target("21").load().migrate();
        try(var connection=DriverManager.getConnection(url,user,password)) {
            if(!schema.equals(connection.getSchema()))throw new IllegalStateException("Unexpected schema");
            var jdbc=new JdbcTemplate(new SingleConnectionDataSource(connection,true));
            try {
                long owner=jdbc.queryForObject("INSERT INTO app_users(username,display_name,password_hash) VALUES('cache-test','测试','unused') RETURNING id",Long.class);
                long account=jdbc.queryForObject("INSERT INTO manyibao_accounts(owner_id,username,password_ciphertext) VALUES(?,'cache-store','unused') RETURNING id",Long.class,owner);
                String older="""
                    {"info":{"busiDate":"2026-08-31","storeName":"旧门店","billNo":"OLD"},"rows":[
                      {"code":"CACHE-NEW","name":"旧名称","unit":"克"},
                      {"code":"CACHE-DOC-ONLY","name":"缓存物料","unit":"片"},
                      {"code":"11001","name":"错误名称","unit":"错误单位"}]}
                    """;
                long document=jdbc.queryForObject("""
                    INSERT INTO inventory_documents(owner_id,account_id,remote_id,store_id,store_name,busi_date,detail_json)
                    VALUES(?,?,'1','1','旧门店','2026-08-31',?::jsonb) RETURNING id
                    """,Long.class,owner,account,older);
                String newer="""
                    {"info":{"busiDate":"2026-09-30","storeName":"新门店","billNo":"NEW"},"rows":[
                      {"code":"CACHE-NEW","name":"新名称","unit":"片"},
                      {"code":"CACHE-BLANK","name":"新名称","unit":"个"}]}
                    """;
                jdbc.update("INSERT INTO inventory_ledgers(id,owner_id,account_id,document_id,source_json) VALUES(?,?,?,?,?::jsonb)",UUID.randomUUID().toString(),owner,account,document,newer);
                jdbc.update("INSERT INTO catalog_materials(code,name,standard_unit) VALUES('CACHE-BLANK','已有名称',NULL)");
                String checksum=jdbc.queryForObject("SELECT md5(string_agg(to_jsonb(m)::text,',' ORDER BY code)) FROM catalog_materials m",String.class);
                var flyway=Flyway.configure().dataSource(url,user,password).schemas(schema).defaultSchema(schema).target("22").load();
                assertThat(flyway.migrate().migrationsExecuted).isEqualTo(1);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_pending_items WHERE target_table='catalog_materials'",Integer.class)).isEqualTo(3);
                assertThat(jdbc.queryForObject("SELECT data->>'name' FROM catalog_pending_items WHERE data->>'code'='CACHE-NEW'",String.class)).isEqualTo("新名称");
                assertThat(jdbc.queryForObject("SELECT source_json->>'billNo' FROM catalog_pending_items WHERE data->>'code'='CACHE-NEW'",String.class)).isEqualTo("NEW");
                assertThat(jdbc.queryForObject("SELECT data->>'name' FROM catalog_pending_items WHERE data->>'code'='CACHE-BLANK'",String.class)).isEqualTo("已有名称");
                assertThat(jdbc.queryForObject("SELECT action FROM catalog_pending_items WHERE data->>'code'='CACHE-BLANK'",String.class)).isEqualTo("update");
                assertThat(jdbc.queryForObject("SELECT stage_inventory_materials(?::jsonb)",Integer.class,older)).isZero();
                assertThat(jdbc.queryForObject("SELECT data->>'standard_unit' FROM catalog_pending_items WHERE data->>'code'='CACHE-NEW'",String.class)).isEqualTo("片");
                assertThat(jdbc.queryForObject("SELECT md5(string_agg(to_jsonb(m)::text,',' ORDER BY code)) FROM catalog_materials m",String.class)).isEqualTo(checksum);
                assertThat(flyway.migrate().migrationsExecuted).isZero();
            } finally {
                if(!schema.matches("inventory_draft_it_[a-f0-9]{32}") || !schema.equals(connection.getSchema()))throw new IllegalStateException("Unsafe cleanup scope");
                jdbc.execute("DROP SCHEMA "+schema+" CASCADE");
            }
        }
    }
}
