package com.wallace.whocool;

import com.wallace.whocool.vo.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.sql.*;
import java.util.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="TEST_DATABASE_URL",matches="jdbc:postgresql:.*")
class RawResponseMigrationTests {
    @Test void removesDerivedCachesAndPendingRowsWhilePreservingOriginalsAndLedgerInputs() throws Exception {
        String schema="raw_it_"+UUID.randomUUID().toString().replace("-","");
        String base=System.getenv("TEST_DATABASE_URL");
        if(base.contains("currentSchema")) throw new IllegalArgumentException("Unexpected test database scope");
        String url=base+(base.contains("?")?"&":"?")+"currentSchema="+schema;
        String user=System.getenv("TEST_DATABASE_USERNAME"),password=System.getenv("TEST_DATABASE_PASSWORD");
        var old=Flyway.configure().dataSource(url,user,password).schemas(schema).defaultSchema(schema).target("29").load();
        old.migrate();
        try(var connection=DriverManager.getConnection(url,user,password)) {
            if(!schema.equals(connection.getSchema())) throw new IllegalStateException("Unexpected test schema");
            var jdbc=new JdbcTemplate(new SingleConnectionDataSource(connection,true));
            try {
                jdbc.update("INSERT INTO app_users(id,username,display_name,password_hash) VALUES(901,'raw-migration','原用户','unchanged')");
                jdbc.update("INSERT INTO manyibao_accounts(id,owner_id,username,password_ciphertext) VALUES(801,901,'raw-store','unchanged')");
                var info=new InventoryModels.Summary("900","101","原门店","ORG",LocalDate.of(2026,9,30),"PD900","approved");
                var inventory=NativeReplies.inventory(info,List.of(new InventoryModels.Material(0,"M1","物料","克",BigDecimal.TEN,null,null,null)),
                    "{\"opaque\":[null,true,0.12345678901234567890]}");
                var json=JsonMapper.builder().build();
                jdbc.update("INSERT INTO inventory_documents(id,owner_id,account_id,remote_id,store_id,store_name,busi_date,detail_json,raw_detail_json,detail_fetched_at) VALUES(1001,901,801,'900','101','原门店','2026-09-30',?::jsonb,?::jsonb,CURRENT_TIMESTAMP)",json.writeValueAsString(inventory),inventory.rawResponseJson());
                jdbc.update("INSERT INTO inventory_ledgers(id,owner_id,account_id,document_id,source_json,raw_source_json,inputs_json,version,name) VALUES('old-ledger',901,801,1001,?::jsonb,?::jsonb,'{\"0\":{\"O\":7,\"G\":8}}',7,'保留名称')",json.writeValueAsString(inventory),inventory.rawResponseJson());
                var demand=NativeReplies.demand(new DemandModels.Delivery("800","101","原门店","PS800","",LocalDate.of(2026,10,29),"","","YQS"),
                    List.of(new DemandModels.Line("1","D1","物料","规格","克",BigDecimal.TEN,null,BigDecimal.ONE,BigDecimal.TEN)));
                jdbc.update("INSERT INTO demand_documents(owner_id,account_id,remote_id,store_id,store_name,bill_no,deliver_date,detail_json,raw_detail_json,detail_fetched_at) VALUES(901,801,'800','101','原门店','PS800','2026-10-29',?::jsonb,?::jsonb,CURRENT_TIMESTAMP)",json.writeValueAsString(demand),demand.rawResponseJson());
                for(String status:List.of("approving","reviewing","approved")) {
                    var bill=new ScrapModels.Bill(status.equals("approving")?"1":status.equals("reviewing")?"2":"3","101","原门店","BF"+status,LocalDate.of(2026,10,29),status,"原因",BigDecimal.TEN);
                    var detail=NativeReplies.scrap(bill,List.of(new ScrapModels.Line("1","110","M1","物料","克",BigDecimal.ONE,BigDecimal.TEN,BigDecimal.TEN)),"{\"unknown\":123456789.123456789}");
                    jdbc.update("INSERT INTO scrap_documents(owner_id,account_id,remote_id,store_id,bill_no,bill_date,info_json,raw_list_json,detail_json,raw_detail_json,detail_fetched_at) VALUES(901,801,?,'101',?,'2026-10-29',?::jsonb,'{}',?::jsonb,?::jsonb,CURRENT_TIMESTAMP)",bill.id(),bill.billNo(),json.writeValueAsString(bill),json.writeValueAsString(detail),detail.rawResponseJson());
                }
                var before=jdbc.queryForMap("SELECT raw_source_json::text,inputs_json::text,version,name,created_at,updated_at FROM inventory_ledgers WHERE id='old-ledger'");
                var originals=jdbc.queryForList("SELECT remote_id,raw_detail_json::text,detail_fetched_at FROM scrap_documents WHERE remote_id<>'1' ORDER BY remote_id");
                String inventoryRaw=jdbc.queryForObject("SELECT raw_detail_json::text FROM inventory_documents",String.class);
                String demandRaw=jdbc.queryForObject("SELECT raw_detail_json::text FROM demand_documents",String.class);
                // 本用例只验证 V30 的缓存迁移；后续新增模块不应改变这里的迁移数量。
                var latest=Flyway.configure().dataSource(url,user,password).schemas(schema).defaultSchema(schema).target("30").load();
                jdbc.update("UPDATE inventory_ledgers SET raw_source_json=NULL WHERE id='old-ledger'");
                assertThatThrownBy(latest::migrate).isInstanceOf(org.flywaydb.core.api.FlywayException.class);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.columns WHERE table_schema=? AND table_name='inventory_ledgers' AND column_name='source_json'",Integer.class,schema)).isEqualTo(1);
                jdbc.update("UPDATE inventory_ledgers SET raw_source_json=?::jsonb WHERE id='old-ledger'",inventory.rawResponseJson());
                assertThat(latest.migrate().migrationsExecuted).isEqualTo(1);
                assertThat(jdbc.queryForMap("SELECT raw_source_json::text,inputs_json::text,version,name,created_at,updated_at FROM inventory_ledgers WHERE id='old-ledger'")).isEqualTo(before);
                assertThat(jdbc.queryForList("SELECT remote_id,raw_detail_json::text,detail_fetched_at FROM scrap_documents ORDER BY remote_id")).isEqualTo(originals);
                assertThat(jdbc.queryForObject("SELECT raw_detail_json::text FROM inventory_documents",String.class)).isEqualTo(inventoryRaw);
                assertThat(jdbc.queryForObject("SELECT raw_detail_json::text FROM demand_documents",String.class)).isEqualTo(demandRaw);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.columns WHERE table_schema=? AND ((table_name IN ('inventory_documents','demand_documents','scrap_documents') AND column_name='detail_json') OR (table_name='inventory_ledgers' AND column_name='source_json') OR (table_name='scrap_catalogs' AND column_name='catalog_json'))",Integer.class,schema)).isZero();
                assertThat(latest.migrate().migrationsExecuted).isZero();
            } finally {jdbc.execute("DROP SCHEMA \""+schema+"\" CASCADE");}
        }
    }
}
