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
class PendingCatalogMigrationTests {
    @Test
    void movesExactly31DraftsWithoutLosingFieldsOrChangingCompleteCatalog() throws Exception {
        String schema="pending_it_"+UUID.randomUUID().toString().replace("-","");
        String base=System.getenv("TEST_DATABASE_URL");
        if(base.contains("currentSchema"))throw new IllegalArgumentException("Unexpected test database scope");
        String url=base+(base.contains("?")?"&":"?")+"currentSchema="+schema;
        String user=System.getenv("TEST_DATABASE_USERNAME"),password=System.getenv("TEST_DATABASE_PASSWORD");
        Flyway.configure().dataSource(url,user,password).schemas(schema).defaultSchema(schema).target("17").load().migrate();
        try(var connection=DriverManager.getConnection(url,user,password)) {
            if(!schema.equals(connection.getSchema()))throw new IllegalStateException("Unexpected schema");
            var jdbc=new JdbcTemplate(new SingleConnectionDataSource(connection,true));
            try {
                String complete=jdbc.queryForObject("SELECT md5(string_agg((to_jsonb(d)-'id')::text, ',' ORDER BY delivery_code)) FROM catalog_delivery_options d",String.class);
                for(int index=0;index<31;index++)jdbc.update("INSERT INTO catalog_delivery_options(delivery_code,delivery_name,specification,delivery_unit) VALUES(?,?,?,?)",
                    "PENDING-"+index,"待补物品"+index,index%2==0?"规格"+index:null,"箱");
                String drafts=jdbc.queryForObject("SELECT md5(string_agg((to_jsonb(d)-'id')::text, ',' ORDER BY delivery_code)) FROM catalog_delivery_options d WHERE material_code IS NULL",String.class);
                var latest=Flyway.configure().dataSource(url,user,password).schemas(schema).defaultSchema(schema).target("20").load();
                assertThat(latest.migrate().migrationsExecuted).isEqualTo(3);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_pending_items",Integer.class)).isEqualTo(31);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_delivery_options",Integer.class)).isEqualTo(94);
                assertThat(jdbc.queryForObject("SELECT md5(string_agg((to_jsonb(d)-'id')::text, ',' ORDER BY delivery_code)) FROM catalog_delivery_options d",String.class)).isEqualTo(complete);
                assertThat(jdbc.queryForObject("SELECT md5(string_agg(data::text, ',' ORDER BY data->>'delivery_code')) FROM catalog_pending_items",String.class)).isEqualTo(drafts);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_pending_items WHERE target_table='catalog_delivery_options' AND record_key=jsonb_build_object('delivery_code',data->>'delivery_code') AND missing_fields='[\"material_code\",\"conversion_factor\",\"conversion_unit\"]'::jsonb",Integer.class)).isEqualTo(31);
                assertThat(latest.migrate().migrationsExecuted).isZero();
                jdbc.update("INSERT INTO catalog_materials(code,name,standard_unit) VALUES('PREFILL-NO-UNIT','缺少标准单位物料',NULL)");
                for(String code:java.util.List.of("PREFILL-KNOWN","PREFILL-EMPTY","PREFILL-EXISTING","PREFILL-UNKNOWN")) {
                    String material=code.equals("PREFILL-EMPTY")?"PREFILL-NO-UNIT":code.equals("PREFILL-UNKNOWN")?null:"11003";
                    String conversionUnit=code.equals("PREFILL-EXISTING")?"千克":null;
                    jdbc.update("INSERT INTO catalog_pending_items(target_table,record_key,data,missing_fields) VALUES('catalog_delivery_options',jsonb_build_object('delivery_code',CAST(? AS text),'delivery_unit','包'),jsonb_build_object('delivery_code',CAST(? AS text),'delivery_unit','包','material_code',CAST(? AS text),'conversion_factor',NULL,'conversion_unit',CAST(? AS text)),'[\"conversion_factor\",\"conversion_unit\"]')",code,code,material,conversionUnit);
                }
                var prefill=Flyway.configure().dataSource(url,user,password).schemas(schema).defaultSchema(schema).target("21").load();
                assertThat(prefill.migrate().migrationsExecuted).isEqualTo(1);
                assertThat(jdbc.queryForObject("SELECT data->>'conversion_unit' FROM catalog_pending_items WHERE data->>'delivery_code'='PREFILL-KNOWN'",String.class)).isEqualTo("片");
                assertThat(jdbc.queryForObject("SELECT missing_fields::text FROM catalog_pending_items WHERE data->>'delivery_code'='PREFILL-KNOWN'",String.class)).isEqualTo("[\"conversion_factor\"]");
                assertThat(jdbc.queryForObject("SELECT data->>'delivery_unit' FROM catalog_pending_items WHERE data->>'delivery_code'='PREFILL-KNOWN'",String.class)).isEqualTo("包");
                assertThat(jdbc.queryForObject("SELECT data->>'conversion_factor' FROM catalog_pending_items WHERE data->>'delivery_code'='PREFILL-KNOWN'",String.class)).isNull();
                for(String code:java.util.List.of("PREFILL-EMPTY","PREFILL-UNKNOWN")) assertThat(jdbc.queryForObject("SELECT data->>'conversion_unit' FROM catalog_pending_items WHERE data->>'delivery_code'=?",String.class,code)).isNull();
                assertThat(jdbc.queryForObject("SELECT data->>'conversion_unit' FROM catalog_pending_items WHERE data->>'delivery_code'='PREFILL-EXISTING'",String.class)).isEqualTo("千克");
                assertThat(jdbc.queryForObject("SELECT md5(string_agg((to_jsonb(d)-'id')::text, ',' ORDER BY delivery_code)) FROM catalog_delivery_options d",String.class)).isEqualTo(complete);
                assertThat(prefill.migrate().migrationsExecuted).isZero();

                assertThatThrownBy(()->jdbc.update("INSERT INTO catalog_delivery_options(delivery_code,delivery_name) VALUES('INVALID','不完整正式资料')"))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
                assertThatThrownBy(()->jdbc.update("INSERT INTO catalog_pending_items(target_table,record_key,data,missing_fields) SELECT target_table,record_key,data,missing_fields FROM catalog_pending_items LIMIT 1"))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            } finally {
                if(!schema.matches("pending_it_[a-f0-9]{32}") || !schema.equals(connection.getSchema()))throw new IllegalStateException("Unsafe cleanup scope");
                jdbc.execute("DROP SCHEMA "+schema+" CASCADE");
            }
        }
    }
}
