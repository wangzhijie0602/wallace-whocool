package com.wallace.whocool;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@EnabledIfEnvironmentVariable(named = "TEST_DATABASE_URL", matches = "jdbc:postgresql:.*")
class GoodsCatalogMigrationTests {
    @Test
    void importsWorkbookAndPreservesExistingBusinessDataAcrossUpgradeAndRerun() throws Exception {
        String schema = "catalog_it_" + UUID.randomUUID().toString().replace("-", "");
        String base = System.getenv("TEST_DATABASE_URL");
        if (base.contains("currentSchema")) throw new IllegalArgumentException("Test URL must not select a schema");
        String url = base + (base.contains("?") ? "&" : "?") + "currentSchema=" + schema;
        String username = System.getenv("TEST_DATABASE_USERNAME");
        String password = System.getenv("TEST_DATABASE_PASSWORD");
        Flyway old = Flyway.configure().dataSource(url, username, password).schemas(schema)
                .defaultSchema(schema).cleanDisabled(true).target("6").load();
        old.migrate();
        try (Connection connection = DriverManager.getConnection(url, username, password)) {
            if (!schema.equals(connection.getSchema())) throw new IllegalStateException("Unexpected test schema");
            var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            try {
                jdbc.update("INSERT INTO app_users(id,username,display_name,password_hash) VALUES (901,'catalog-test@example.com','原用户','unchanged-hash')");
                jdbc.update("INSERT INTO manyibao_accounts(id,owner_id,username,password_ciphertext) VALUES (801,901,'catalog-store','unchanged-encrypted')");
                jdbc.update("INSERT INTO inventory_documents(id,owner_id,account_id,remote_id,store_id,store_name,busi_date) VALUES (1001,901,801,'900','101','门店A','2026-09-30')");
                jdbc.update("INSERT INTO inventory_ledgers(id,owner_id,account_id,document_id,source_json,inputs_json,version,name) VALUES ('existing',901,801,1001,'{}','{\"0\":{\"C\":12.5}}',7,'原台账')");
                var before = jdbc.queryForMap("SELECT * FROM inventory_ledgers WHERE id='existing'");
                Flyway latest = Flyway.configure().dataSource(url, username, password).schemas(schema)
                        .defaultSchema(schema).cleanDisabled(true).target("8").load();
                assertThat(latest.migrate().migrationsExecuted).isEqualTo(2);
                assertThat(jdbc.queryForMap("SELECT * FROM inventory_ledgers WHERE id='existing'")).isEqualTo(before);
                assertThat(jdbc.queryForObject("SELECT password_hash FROM app_users WHERE id=901", String.class)).isEqualTo("unchanged-hash");
                assertThat(jdbc.queryForObject("SELECT password_ciphertext FROM manyibao_accounts WHERE id=801", String.class)).isEqualTo("unchanged-encrypted");

                assertCount(jdbc, "catalog_imports", 1);
                assertCount(jdbc, "catalog_source_rows", 1590);
                assertCount(jdbc, "catalog_products", 319);
                assertCount(jdbc, "catalog_materials", 132);
                assertCount(jdbc, "catalog_recipe_lines", 425);
                assertCount(jdbc, "catalog_delivery_options", 94);
                assertCount(jdbc, "catalog_ledger_materials", 301);
                assertCount(jdbc, "catalog_import_issues", 13);
                assertThat(jdbc.queryForObject("SELECT source_sha256 FROM catalog_imports", String.class))
                        .isEqualTo("63e52572b168c30dbd8c57ee42f9d4708a0e2dc5eb2114d490e5ba3e6f78d4fe");
                // 全量核对原始数据与结构化数据，而非仅检查总行数。
                assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM catalog_products p JOIN catalog_source_rows s
                      ON s.import_id=p.import_id AND s.source_row=p.source_row AND s.sheet_name='商品表'
                    WHERE p.code=s.values_json->>0 AND p.name=s.values_json->>1
                      AND p.source_status IS NOT DISTINCT FROM s.values_json->>2
                      AND p.notes IS NOT DISTINCT FROM s.values_json->>3
                    """, Integer.class)).isEqualTo(319);
                assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM catalog_materials m JOIN catalog_source_rows s
                      ON s.import_id=m.import_id AND s.source_row=m.source_row AND s.sheet_name='物料表'
                    WHERE m.code=s.values_json->>0 AND m.name=s.values_json->>1
                      AND m.standard_unit IS NOT DISTINCT FROM s.values_json->>2
                    """, Integer.class)).isEqualTo(132);
                assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM catalog_recipe_lines r JOIN catalog_source_rows s
                      ON s.import_id=r.import_id AND s.source_row=r.source_row AND s.sheet_name='配方明细'
                    WHERE r.product_code=s.values_json->>0 AND r.material_code=s.values_json->>2
                      AND r.quantity=(s.values_json->>4)::numeric
                    """, Integer.class)).isEqualTo(425);
                assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM catalog_delivery_options d JOIN catalog_source_rows s
                      ON s.import_id=d.import_id AND s.source_row=d.source_row AND s.sheet_name='配送表'
                    WHERE d.material_code=s.values_json->>0 AND d.delivery_code=s.values_json->>3
                      AND d.inventory_unit IS NOT DISTINCT FROM s.values_json->>2
                      AND d.specification IS NOT DISTINCT FROM s.values_json->>5
                      AND d.delivery_unit IS NOT DISTINCT FROM s.values_json->>6
                      AND d.conversion_factor=(s.values_json->>7)::numeric
                      AND d.conversion_unit IS NOT DISTINCT FROM s.values_json->>8
                    """, Integer.class)).isEqualTo(94);
                assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM catalog_ledger_materials m JOIN catalog_source_rows s
                      ON s.import_id=m.import_id AND s.source_row=m.source_row AND s.sheet_name='台账表'
                    WHERE m.remote_material_id=s.values_json->>0 AND m.name=s.values_json->>1
                      AND m.supplier IS NOT DISTINCT FROM s.values_json->>2
                      AND m.contact_phone IS NOT DISTINCT FROM s.values_json->>3
                      AND m.storage_condition IS NOT DISTINCT FROM s.values_json->>4
                    """, Integer.class)).isEqualTo(301);

                assertThat(jdbc.queryForObject("SELECT name FROM catalog_products WHERE code='010100001'", String.class)).isEqualTo("香辣鸡腿堡");
                assertThat(jdbc.queryForObject("SELECT quantity FROM catalog_recipe_details WHERE product_code='010100001' AND material_code='21004'", BigDecimal.class)).isEqualByComparingTo("16.5");
                assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_product_recipes WHERE recipe_status='RECORDED'", Integer.class)).isEqualTo(174);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_product_recipes WHERE recipe_status='MISSING'", Integer.class)).isEqualTo(145);
                assertThat(jdbc.queryForObject("SELECT recipe_status FROM catalog_product_recipes WHERE code='0115000054'", String.class)).isEqualTo("MISSING");
                assertThat(jdbc.queryForObject("SELECT source_status FROM catalog_product_recipes WHERE code='0101000319'", String.class)).isEqualTo("_已下架");
                assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_delivery_conversions WHERE NOT unit_compatible", Integer.class)).isEqualTo(4);
                assertThat(jdbc.queryForList("SELECT conversion_factor FROM catalog_delivery_conversions WHERE material_code='11007' ORDER BY conversion_factor", BigDecimal.class))
                        .usingComparatorForType(BigDecimal::compareTo, BigDecimal.class)
                        .containsExactly(new BigDecimal("170"), new BigDecimal("180"));
                assertThat(jdbc.queryForObject("SELECT formulas_json->>'4' FROM catalog_source_rows WHERE sheet_name='配方总览' AND source_row=5", String.class)).startsWith("=IF(");

                assertThatThrownBy(() -> jdbc.update("INSERT INTO catalog_recipe_lines(product_code,material_code,quantity,import_id,source_row) VALUES ('unknown','11003',1,1,99999)"))
                        .isInstanceOf(DataIntegrityViolationException.class);
                assertThatThrownBy(() -> jdbc.update("UPDATE catalog_recipe_lines SET quantity=-1 WHERE product_code='010100001'"))
                        .isInstanceOf(DataIntegrityViolationException.class);
                assertThatThrownBy(() -> jdbc.update("UPDATE catalog_delivery_options SET conversion_factor=0 WHERE material_code='11007'"))
                        .isInstanceOf(DataIntegrityViolationException.class);
                assertThat(latest.migrate().migrationsExecuted).isZero();
                assertCount(jdbc, "catalog_recipe_lines", 425);
                assertCount(jdbc, "catalog_imports", 1);
                var confirmed = Flyway.configure().dataSource(url, username, password).schemas(schema)
                        .defaultSchema(schema).cleanDisabled(true).target("9").load();
                var factors = jdbc.queryForList("SELECT id,conversion_factor FROM catalog_delivery_options ORDER BY id");
                assertThat(confirmed.migrate().migrationsExecuted).isEqualTo(1);
                assertThat(jdbc.queryForObject("SELECT conversion_unit FROM catalog_delivery_options WHERE material_code='12017' AND delivery_code='124007'", String.class)).isEqualTo("块");
                assertThat(jdbc.queryForObject("SELECT conversion_unit FROM catalog_delivery_options WHERE material_code='23021' AND delivery_code='232082'", String.class)).isEqualTo("套");
                assertThat(jdbc.queryForObject("SELECT conversion_unit FROM catalog_delivery_options WHERE material_code='24001' AND delivery_code='241011'", String.class)).isEqualTo("个");
                assertThat(jdbc.queryForObject("SELECT standard_unit FROM catalog_materials WHERE code='13143'", String.class)).isEqualTo("片");
                assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_delivery_conversions WHERE NOT unit_compatible", Integer.class)).isZero();
                assertCount(jdbc, "catalog_import_issues", 9);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_import_issues WHERE issue_code='UNIT_MISMATCH'", Integer.class)).isZero();
                assertThat(jdbc.queryForList("SELECT id,conversion_factor FROM catalog_delivery_options ORDER BY id")).isEqualTo(factors);
                assertCount(jdbc, "catalog_source_rows", 1590);
                assertThat(jdbc.queryForObject("SELECT values_json->>2 FROM catalog_source_rows WHERE sheet_name='物料表' AND values_json->>0='13143'", String.class)).isEqualTo("个");
                assertThat(confirmed.migrate().migrationsExecuted).isZero();
                var productsBefore=jdbc.queryForList("SELECT code,name,source_status,notes FROM catalog_products ORDER BY code");
                var materialsBefore=jdbc.queryForList("SELECT code,name,standard_unit,notes FROM catalog_materials ORDER BY code");
                var simplified=Flyway.configure().dataSource(url,username,password).schemas(schema)
                        .defaultSchema(schema).cleanDisabled(true).target("10").load();
                assertThat(simplified.migrate().migrationsExecuted).isEqualTo(1);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.columns WHERE table_schema=? AND table_name IN ('catalog_products','catalog_materials') AND column_name IN ('import_id','source_row')",Integer.class,schema)).isZero();
                assertThat(jdbc.queryForList("SELECT code,name,source_status,notes FROM catalog_products ORDER BY code")).isEqualTo(productsBefore);
                assertThat(jdbc.queryForList("SELECT code,name,standard_unit,notes FROM catalog_materials ORDER BY code")).isEqualTo(materialsBefore);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_product_recipes",Integer.class)).isEqualTo(319);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_recipe_details",Integer.class)).isEqualTo(425);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_delivery_conversions WHERE NOT unit_compatible",Integer.class)).isZero();
                assertCount(jdbc,"catalog_import_issues",9);
                assertCount(jdbc,"catalog_source_rows",1590);
                var deliveryBefore=jdbc.queryForList("SELECT id,material_code,inventory_name,inventory_unit,delivery_code,delivery_name,specification,delivery_unit,conversion_factor,conversion_unit FROM catalog_delivery_options ORDER BY id");
                var deliverySimplified=Flyway.configure().dataSource(url,username,password).schemas(schema)
                        .defaultSchema(schema).cleanDisabled(true).target("11").load();
                assertThat(deliverySimplified.migrate().migrationsExecuted).isEqualTo(1);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.columns WHERE table_schema=? AND table_name IN ('catalog_delivery_options','catalog_delivery_conversions') AND column_name IN ('import_id','source_row')",Integer.class,schema)).isZero();
                assertThat(jdbc.queryForList("SELECT id,material_code,inventory_name,inventory_unit,delivery_code,delivery_name,specification,delivery_unit,conversion_factor,conversion_unit FROM catalog_delivery_options ORDER BY id")).isEqualTo(deliveryBefore);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_delivery_conversions",Integer.class)).isEqualTo(94);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_delivery_conversions WHERE NOT unit_compatible",Integer.class)).isZero();
                assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_materials m WHERE EXISTS (SELECT 1 FROM catalog_recipe_lines r WHERE r.material_code=m.code)",Integer.class)).isEqualTo(89);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_materials WHERE standard_unit IS NOT NULL",Integer.class)).isEqualTo(132);
                assertThat(deliverySimplified.migrate().migrationsExecuted).isZero();
                String retained="id,material_code,delivery_code,delivery_name,specification,delivery_unit,conversion_factor,conversion_unit";
                var optionsBefore=jdbc.queryForList("SELECT "+retained+" FROM catalog_delivery_options ORDER BY id");
                var normalized=Flyway.configure().dataSource(url,username,password).schemas(schema)
                        .defaultSchema(schema).cleanDisabled(true).target("12").load();
                assertThat(normalized.migrate().migrationsExecuted).isEqualTo(1);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.columns WHERE table_schema=? AND table_name IN ('catalog_delivery_options','catalog_delivery_conversions') AND column_name IN ('inventory_name','inventory_unit')",Integer.class,schema)).isZero();
                assertThat(jdbc.queryForList("SELECT "+retained+" FROM catalog_delivery_options ORDER BY id")).isEqualTo(optionsBefore);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_delivery_conversions",Integer.class)).isEqualTo(94);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_delivery_conversions WHERE NOT unit_compatible",Integer.class)).isZero();
                jdbc.update("UPDATE catalog_materials SET name='关联名称测试',standard_unit='测试单位' WHERE code='11003'");
                var derived=jdbc.queryForMap("SELECT material_name,standard_unit,unit_compatible FROM catalog_delivery_conversions WHERE material_code='11003'");
                assertThat(derived.get("material_name")).isEqualTo("关联名称测试");
                assertThat(derived.get("standard_unit")).isEqualTo("测试单位");
                assertThat(derived.get("unit_compatible")).isEqualTo(false);
                jdbc.update("UPDATE catalog_materials SET name='腿肉',standard_unit='片' WHERE code='11003'");
                assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_delivery_conversions WHERE NOT unit_compatible",Integer.class)).isZero();
                assertThat(normalized.migrate().migrationsExecuted).isZero();
                var recipeData=jdbc.queryForList("SELECT id,product_code,material_code,quantity FROM catalog_recipe_lines ORDER BY id");
                var cleanup=Flyway.configure().dataSource(url,username,password).schemas(schema).defaultSchema(schema).cleanDisabled(true).target("13").load();
                assertThat(cleanup.migrate().migrationsExecuted).isEqualTo(1);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.columns WHERE table_schema=? AND table_name LIKE 'catalog_%' AND column_name IN ('import_id','source_row','notes')",Integer.class,schema)).isZero();
                assertThat(jdbc.queryForList("SELECT id,product_code,material_code,quantity FROM catalog_recipe_lines ORDER BY id")).isEqualTo(recipeData);
                assertCount(jdbc,"catalog_source_rows",1590);
                assertCount(jdbc,"catalog_import_issues",9);
                assertThat(jdbc.queryForObject("SELECT source_status FROM catalog_product_recipes WHERE code='010100001'",String.class)).isEqualTo("已记录");
                assertThat(jdbc.queryForObject("SELECT recipe_line_count FROM catalog_product_recipes WHERE code='010100001'",Integer.class)).isEqualTo(4);
                assertThat(jdbc.queryForObject("SELECT recipe_summary FROM catalog_product_recipes WHERE code='010100001'",String.class)).contains("汉堡面包 × 1 个","沙拉酱（香甜味） × 16.5 克");
                assertThat(jdbc.queryForObject("SELECT source_status FROM catalog_product_recipes WHERE code='0115000054'",String.class)).isEqualTo("未记录");
                assertThat(jdbc.queryForObject("SELECT source_status FROM catalog_product_recipes WHERE code='0101000319'",String.class)).isEqualTo("_已下架");
                assertThatThrownBy(()->jdbc.update("UPDATE catalog_products SET source_status='已记录' WHERE code='010100001'")).isInstanceOf(DataIntegrityViolationException.class);
                jdbc.update("INSERT INTO catalog_recipe_lines(product_code,material_code,quantity) VALUES ('0115000054','11003',1)");
                assertThat(jdbc.queryForObject("SELECT source_status FROM catalog_product_recipes WHERE code='0115000054'",String.class)).isEqualTo("已记录");
                jdbc.update("DELETE FROM catalog_recipe_lines WHERE product_code='0115000054'");
                assertThat(jdbc.queryForObject("SELECT source_status FROM catalog_product_recipes WHERE code='0115000054'",String.class)).isEqualTo("未记录");
                assertThat(cleanup.migrate().migrationsExecuted).isZero();
                String deliveryFields="delivery_code,material_code,delivery_name,specification,delivery_unit,conversion_factor,conversion_unit";
                var keyedBefore=jdbc.queryForList("SELECT "+deliveryFields+" FROM catalog_delivery_options ORDER BY delivery_code");
                var keyed=Flyway.configure().dataSource(url,username,password).schemas(schema).defaultSchema(schema).cleanDisabled(true).target("14").load();
                assertThat(keyed.migrate().migrationsExecuted).isEqualTo(1);
                assertThat(jdbc.queryForObject("SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conrelid=?::regclass AND contype='p'",String.class,schema+".catalog_delivery_options")).isEqualTo("PRIMARY KEY (delivery_code)");
                assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.columns WHERE table_schema=? AND table_name IN ('catalog_delivery_options','catalog_delivery_conversions') AND column_name='id'",Integer.class,schema)).isZero();
                assertThat(jdbc.queryForList("SELECT "+deliveryFields+" FROM catalog_delivery_options ORDER BY delivery_code")).isEqualTo(keyedBefore);
                assertThatThrownBy(()->jdbc.update("INSERT INTO catalog_delivery_options(material_code,delivery_code,delivery_name,conversion_factor) VALUES ('11003','113001','重复编码',1)")).isInstanceOf(DataIntegrityViolationException.class);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_delivery_conversions",Integer.class)).isEqualTo(94);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_delivery_conversions WHERE NOT unit_compatible",Integer.class)).isZero();
                assertThat(keyed.migrate().migrationsExecuted).isZero();
                // 人工维护的数据同样必须保留，不能通过重新导入种子替代改名。
                jdbc.update("UPDATE catalog_products SET name='人工修订商品',source_status='_礼品' WHERE code='010100001'");
                jdbc.update("UPDATE catalog_ledger_materials SET name='人工修订物料',supplier='人工修订供应商' WHERE remote_material_id='100'");
                var businessProducts=jdbc.queryForList("SELECT code,name,source_status AS status FROM catalog_products ORDER BY code");
                var businessMaterials=jdbc.queryForList("SELECT * FROM catalog_materials ORDER BY code");
                var businessRecipes=jdbc.queryForList("SELECT * FROM catalog_recipe_lines ORDER BY id");
                var businessDelivery=jdbc.queryForList("SELECT * FROM catalog_delivery_options ORDER BY delivery_code");
                var businessSuppliers=jdbc.queryForList("SELECT remote_material_id AS manyibao_material_id,name AS material_name,supplier AS supplier_name,contact_phone,storage_condition FROM catalog_ledger_materials ORDER BY remote_material_id");
                var finalized=Flyway.configure().dataSource(url,username,password).schemas(schema).defaultSchema(schema).cleanDisabled(true).target("15").load();
                assertThat(finalized.migrate().migrationsExecuted).isEqualTo(1);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.tables WHERE table_schema=? AND table_name IN ('catalog_imports','catalog_source_rows','catalog_import_issues','catalog_ledger_materials')",Integer.class,schema)).isZero();
                assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.tables WHERE table_schema=? AND table_type='BASE TABLE' AND table_name LIKE 'catalog_%'",Integer.class,schema)).isEqualTo(5);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.columns WHERE table_schema=? AND table_name LIKE 'catalog_%' AND column_name IN ('import_id','source_row','notes','source_status','remote_material_id','supplier')",Integer.class,schema)).isZero();
                assertThat(jdbc.queryForList("SELECT code,name,status FROM catalog_products ORDER BY code")).isEqualTo(businessProducts);
                assertThat(jdbc.queryForList("SELECT * FROM catalog_materials ORDER BY code")).isEqualTo(businessMaterials);
                assertThat(jdbc.queryForList("SELECT * FROM catalog_recipe_lines ORDER BY id")).isEqualTo(businessRecipes);
                assertThat(jdbc.queryForList("SELECT * FROM catalog_delivery_options ORDER BY delivery_code")).isEqualTo(businessDelivery);
                assertThat(jdbc.queryForList("SELECT * FROM catalog_supplier_materials ORDER BY manyibao_material_id")).isEqualTo(businessSuppliers);
                assertThat(jdbc.queryForObject("SELECT status FROM catalog_product_recipes WHERE code='010100001'",String.class)).isEqualTo("_礼品");
                assertCount(jdbc,"catalog_recipe_details",425);
                assertCount(jdbc,"catalog_delivery_conversions",94);
                assertThat(jdbc.queryForMap("SELECT * FROM inventory_ledgers WHERE id='existing'")).isEqualTo(before);
                assertThatThrownBy(()->jdbc.update("DELETE FROM catalog_materials WHERE code='11003'")).isInstanceOf(DataIntegrityViolationException.class);
                assertThatThrownBy(()->jdbc.update("UPDATE catalog_products SET status='已记录' WHERE code='010100001'")).isInstanceOf(DataIntegrityViolationException.class);
                assertThat(finalized.migrate().migrationsExecuted).isZero();
            } finally {
                if (!schema.matches("catalog_it_[a-f0-9]{32}")) throw new IllegalStateException("Unexpected cleanup target");
                jdbc.execute("DROP SCHEMA " + schema + " CASCADE");
            }
        }
    }

    private static void assertCount(JdbcTemplate jdbc, String table, int expected) {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class)).as(table).isEqualTo(expected);
    }
}
