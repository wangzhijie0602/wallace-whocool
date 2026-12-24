package com.wallace.whocool.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.DefaultTransactionDefinition;

/** 在 MySQL V2 写入历史样本，升级后核对旧库迁移必须保留的数据和约束。 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MysqlMigrationTests {
    private MysqlSandbox sandbox;
    private JdbcTemplate jdbc;
    private JdbcTransactionManager transactions;
    private TransactionStatus transaction;

    @BeforeAll
    void upgrade() throws Exception {
        sandbox = new MysqlSandbox(MysqlMigrationTests::seed);
        jdbc = new JdbcTemplate(sandbox);
        transactions = new JdbcTransactionManager(sandbox);
    }

    private static void seed(JdbcTemplate db) {
        db.update("""
                INSERT INTO app_users(id, username, password_hash, credential_version)
                VALUES (1,'admin','old-hash',7),(2,'reader','reader-hash',0)
                """);
        db.update("INSERT INTO app_users(id,username,password_hash,created_by_user_id) VALUES (3,'child','hash',1)");
        db.update("INSERT INTO app_roles(id,code,name) VALUES (4,'READER','只读')");
        db.update("INSERT INTO app_user_roles VALUES (1,3),(2,4)");
        db.update("INSERT INTO app_role_permissions VALUES (4,1),(4,5)");
        db.update("INSERT INTO app_role_delegations VALUES (1,4)");
        db.update("INSERT INTO spring_session VALUES ('pk','sid',100,101,60,60101,'admin')");
        db.update("INSERT INTO spring_session_attributes VALUES ('pk','identity',X'0001FF')");
        db.update("INSERT INTO manyibao_accounts(id,owner_id,username,password_ciphertext) VALUES (1,2,'store','cipher')");
        db.update("INSERT INTO manyibao_account_proxies(account_id,proxy_host,proxy_port) VALUES (1,'127.0.0.1',8080)");
        db.update("""
                INSERT INTO inventory_documents(id,owner_id,account_id,remote_id,store_id,store_name,busi_date,
                    raw_list_json,raw_detail_json,detail_fetched_at)
                VALUES (1,2,1,'10','20','旧店','2026-01-01','{"id":10}','{"material":"M"}',NOW())
                """);
        db.update("""
                INSERT INTO inventory_ledgers(id,owner_id,account_id,document_id,inputs_json,version,
                    raw_source_json,source_store_id,source_remote_id,source_store_name,inventory_date)
                VALUES ('ledger',2,1,1,'{"M":42}',9,'{"material":"M"}','20','10','旧店','2026-01-01')
                """);
        db.update("""
                INSERT INTO manyibao_business_cache(kind,upstream_user_id,store_id,cache_key,payload)
                VALUES ('inventory','user','20','{"id":10}','{"material":"M"}')
                """);
        db.update("""
                INSERT INTO catalog_materials(code,name,standard_unit,unit_price,unit_price_date)
                VALUES ('M','面包','个',1.23456789,'2026-01-01'),('N','新物料',NULL,NULL,NULL)
                """);
        db.update("INSERT INTO catalog_products(code,name) VALUES ('P','汉堡')");
        db.update("INSERT INTO catalog_recipe_lines(product_code,material_code,quantity) VALUES ('P','M',2)");
        db.update("""
                INSERT INTO catalog_pending_items(target_table,record_key,data,missing_fields,source_json)
                WITH RECURSIVE numbers(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM numbers WHERE n<31)
                SELECT 'catalog_materials',JSON_OBJECT('code',n),JSON_OBJECT('name',CONCAT('物料',n)),
                    JSON_ARRAY('standard_unit'),JSON_OBJECT('document',10) FROM numbers
                """);
        db.update("""
                INSERT INTO catalog_pending_items(target_table,record_key,data,missing_fields)
                VALUES ('catalog_products','{"code":"Q"}','{"name":"其他"}','[]')
                """);
    }

    @BeforeEach
    void begin() {
        transaction = transactions.getTransaction(new DefaultTransactionDefinition());
    }

    @AfterEach
    void rollback() {
        transactions.rollback(transaction);
    }

    @AfterAll
    void cleanup() throws Exception {
        if (sandbox != null) {
            sandbox.close();
        }
    }

    private int count(String query) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + query, Integer.class);
    }

    @Test
    void preservesCredentialsAndBinarySessions() {
        assertThat(count("app_users WHERE username='admin' AND password_hash='old-hash' AND credential_version=7")).isOne();
        assertThat(count("""
                spring_session s JOIN spring_session_attributes a ON s.primary_id=a.session_primary_id
                WHERE s.session_id='sid' AND s.principal_name='admin' AND a.attribute_bytes=X'0001FF'
                """)).isOne();
    }

    @Test
    void conflictingAdminCannotPartiallyReplaceUsers() {
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO app_users(username,password_hash) VALUES ('unexpected','hash'),('admin','replacement')
                """)).isInstanceOf(DuplicateKeyException.class);
        assertThat(count("app_users WHERE username='unexpected' OR password_hash='replacement'")).isZero();
    }

    @Test
    void privateAccountsRemainUniquePerOwner() {
        jdbc.update("INSERT INTO manyibao_accounts(owner_id,username,password_ciphertext) VALUES (3,'store','other')");
        assertThat(count("manyibao_accounts WHERE owner_id=2 AND username='store' AND password_ciphertext='cipher'")).isOne();
        assertThatThrownBy(() -> jdbc.update("UPDATE manyibao_accounts SET owner_id=2 WHERE owner_id=3"))
                .isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void inventoryRejectsCrossOwnerAccount() {
        assertThatThrownBy(() -> jdbc.update("UPDATE inventory_documents SET owner_id=3 WHERE id=1"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(count("inventory_documents WHERE owner_id=2 AND account_id=1")).isOne();
    }

    @Test
    void preservesLedgerSnapshotInputsAndVersion() {
        assertThat(count("""
                inventory_ledgers WHERE source_store_id='20' AND source_remote_id='10' AND version=9
                AND JSON_EXTRACT(inputs_json,'$.M')=42 AND JSON_UNQUOTE(JSON_EXTRACT(raw_source_json,'$.material'))='M'
                """)).isOne();
        assertThatThrownBy(() -> jdbc.update("UPDATE inventory_ledgers SET inputs_json='invalid'"))
                .hasRootCauseInstanceOf(SQLException.class)
                .rootCause().hasMessageContaining("ck_inventory_inputs_json")
                .extracting(error -> ((SQLException) error).getErrorCode()).isEqualTo(3819);
    }

    @Test
    void preservesBusinessGrantsAndExplicitDelegations() {
        assertThat(count("app_role_permissions WHERE role_id=4 AND permission_id=5")).isOne();
        assertThat(count("app_role_delegations WHERE administrator_role_id=1 AND assignable_role_id=4")).isOne();
        assertThat(count("app_role_delegations")).isOne();
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO app_role_delegations(administrator_role_id,assignable_role_id) VALUES (4,4)
                """)) .hasRootCauseInstanceOf(SQLException.class)
                .rootCause().hasMessageContaining("ck_distinct_delegated_roles")
                .extracting(error -> ((SQLException) error).getErrorCode()).isEqualTo(3819);
    }

    @Test
    void managementDoesNotPromoteReaders() {
        assertThat(jdbc.queryForList("SELECT id FROM app_protected_roles ORDER BY id", Long.class))
                .containsExactly(1L, 3L);
        assertThat(count("app_protected_accounts WHERE user_id=2")).isZero();
    }

    @Test
    void preservesKnownCreatorsAndLeavesUnknownCreatorsNull() {
        assertThat(count("app_users WHERE id=3 AND created_by_user_id=1")).isOne();
        assertThat(count("app_users WHERE id=2 AND created_by_user_id IS NULL")).isOne();
    }

    @Test
    void onlyOneSuperAdminCanBeAssigned() {
        assertThatThrownBy(() -> jdbc.update("INSERT INTO app_user_roles VALUES (2,3)"))
                .isInstanceOf(DuplicateKeyException.class);
        assertThat(jdbc.queryForList("SELECT user_id FROM app_protected_accounts", Long.class)).containsExactly(1L);
    }

    @Test
    void catalogRecipesKeepTheirMaterialsAndUnits() {
        assertThat(count("""
                catalog_recipe_details WHERE product_name='汉堡' AND material_name='面包' AND quantity=2 AND unit='个'
                """)).isOne();
        assertThat(count("catalog_materials WHERE row_version=1")).isEqualTo(2);
    }

    @Test
    void inventorySourcesDoNotOverwriteFormalMaterials() {
        assertThat(count("catalog_materials WHERE code='M' AND name='面包' AND standard_unit='个'")).isOne();
        assertThat(count("catalog_materials")).isEqualTo(2);
        assertThat(count("catalog_pending_items WHERE target_table='catalog_products' AND data->>'$.name'='其他'")).isOne();
    }

    @Test
    void inventoryDraftsRetainSourcesAndRejectDuplicates() {
        assertThat(count("catalog_pending_items WHERE source_json->>'$.document'='10'")).isEqualTo(31);
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO catalog_pending_items(target_table,record_key,data,missing_fields)
                VALUES ('catalog_materials','{"code":1}','{}','[]')
                """)).isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void proxyBindingIsAtomicAndFollowsAccountDeletion() {
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO manyibao_account_proxies(account_id,proxy_host,proxy_port) VALUES (1,'127.0.0.2',80)
                """)).isInstanceOf(DuplicateKeyException.class);
        assertThat(count("manyibao_account_proxies WHERE proxy_port=8080")).isOne();
        jdbc.update("DELETE FROM manyibao_accounts WHERE id=1");
        assertThat(count("manyibao_account_proxies")).isZero();
    }

    @Test
    void preservesVerifiedPricesWithoutInventingMissingOnes() {
        assertThat(count("catalog_materials WHERE code='M' AND unit_price=1.23456789 AND unit_price_date='2026-01-01'")).isOne();
        assertThat(count("catalog_materials WHERE code='N' AND unit_price IS NULL")).isOne();
        assertThatThrownBy(() -> jdbc.update("UPDATE catalog_materials SET unit_price=-1 WHERE code='N'"))
                .hasRootCauseInstanceOf(SQLException.class)
                .rootCause().hasMessageContaining("catalog_materials_chk_1")
                .extracting(error -> ((SQLException) error).getErrorCode()).isEqualTo(3819);
    }

    @Test
    void allDraftFieldsSurviveVersionInitialization() {
        assertThat(count("""
                catalog_pending_items WHERE target_table='catalog_materials' AND row_version=1
                AND data->>'$.name'=CONCAT('物料',record_key->>'$.code') AND missing_fields->>'$[0]'='standard_unit'
                AND action='create' AND base_version IS NULL
                """)).isEqualTo(31);
    }

    @Test
    void preservesRawResponsesAfterCacheRemoval() {
        assertThat(count("manyibao_business_cache WHERE JSON_UNQUOTE(JSON_EXTRACT(payload,'$.material'))='M'")).isOne();
        jdbc.update("DELETE FROM manyibao_business_cache");
        assertThat(count("""
                inventory_documents WHERE JSON_EXTRACT(raw_list_json,'$.id')=10
                AND JSON_UNQUOTE(JSON_EXTRACT(raw_detail_json,'$.material'))='M'
                """)).isOne();
        assertThat(count("inventory_ledgers WHERE JSON_EXTRACT(inputs_json,'$.M')=42")).isOne();
    }
}
