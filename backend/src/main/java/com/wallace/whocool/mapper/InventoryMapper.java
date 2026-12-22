package com.wallace.whocool.mapper;

import com.wallace.whocool.entity.InventoryDocument;
import com.wallace.whocool.entity.InventoryLedger;
import com.wallace.whocool.vo.InventoryModels;
import java.util.List;
import java.time.LocalDate;
import org.apache.ibatis.annotations.*;

@Mapper
public interface InventoryMapper {
    String DOCUMENT = "id, owner_id, account_id, remote_id, store_id, store_name, org_code, busi_date, bill_no, status, raw_detail_json, fetched_at, detail_fetched_at";
    String LEDGER_NAME = "coalesce(name,concat(source_store_name, ' ', to_char(inventory_date + interval '1 month','YYYY-MM'), ' 盘点台账 · ', left(id,8)))";
    String LEDGER_METADATA = LEDGER_NAME + " AS name, inventory_date, '盘点'::text AS module";
    String LEDGER = "id, owner_id, account_id, document_id, raw_source_json, inputs_json, version, created_at, updated_at, " + LEDGER_METADATA + ", source_store_id, source_remote_id, source_store_name, remarks_json";

    @Select("SELECT " + DOCUMENT + " FROM inventory_documents WHERE owner_id=#{owner} AND account_id=#{account} ORDER BY busi_date DESC,id DESC LIMIT #{size} OFFSET #{offset}")
    List<InventoryDocument> documents(@Param("owner") long owner, @Param("account") long account, @Param("size") int size, @Param("offset") long offset);
    @Select("SELECT count(*) FROM inventory_documents WHERE owner_id=#{owner} AND account_id=#{account}")
    long countDocuments(@Param("owner") long owner, @Param("account") long account);
    @Select("SELECT " + DOCUMENT + " FROM inventory_documents WHERE owner_id=#{owner} AND account_id=#{account} AND id=#{id}")
    InventoryDocument document(@Param("owner") long owner, @Param("account") long account, @Param("id") long id);

    @Select(value = """
        INSERT INTO inventory_documents(owner_id,account_id,remote_id,store_id,store_name,org_code,busi_date,bill_no,status)
        VALUES(#{owner},#{account},#{item.remoteId},#{item.storeId},#{item.storeName},#{item.orgCode},#{item.busiDate},#{item.billNo},#{item.status})
        ON CONFLICT(account_id,remote_id) DO UPDATE SET store_name=EXCLUDED.store_name,busi_date=EXCLUDED.busi_date,
            bill_no=EXCLUDED.bill_no,status=EXCLUDED.status,fetched_at=CURRENT_TIMESTAMP,
            raw_detail_json=CASE WHEN (inventory_documents.store_name,inventory_documents.busi_date,inventory_documents.bill_no)
                IS DISTINCT FROM (EXCLUDED.store_name,EXCLUDED.busi_date,EXCLUDED.bill_no) THEN NULL ELSE inventory_documents.raw_detail_json END,
            detail_fetched_at=CASE WHEN (inventory_documents.store_name,inventory_documents.busi_date,inventory_documents.bill_no)
                IS DISTINCT FROM (EXCLUDED.store_name,EXCLUDED.busi_date,EXCLUDED.bill_no) THEN NULL ELSE inventory_documents.detail_fetched_at END
        WHERE inventory_documents.owner_id=EXCLUDED.owner_id AND inventory_documents.store_id=EXCLUDED.store_id
        RETURNING id,owner_id,account_id,remote_id,store_id,store_name,org_code,busi_date,bill_no,status,raw_detail_json,fetched_at,detail_fetched_at
        """, affectData = true)
    InventoryDocument upsert(@Param("owner") long owner, @Param("account") long account, @Param("item") InventoryModels.Summary item);

    @Update("UPDATE inventory_documents SET raw_detail_json=CAST(#{raw} AS jsonb),org_code=#{org},detail_fetched_at=CURRENT_TIMESTAMP WHERE owner_id=#{owner} AND account_id=#{account} AND id=#{id}")
    int saveRawDetail(@Param("owner") long owner,@Param("account") long account,@Param("id") long id,@Param("org") String org,@Param("raw") String raw);

    @Update("UPDATE inventory_documents SET raw_list_json=CAST(#{raw} AS jsonb) WHERE owner_id=#{owner} AND account_id=#{account} AND id=#{id}")
    int saveRawList(@Param("owner") long owner,@Param("account") long account,@Param("id") long id,@Param("raw") String raw);

    @Select(value = "INSERT INTO inventory_ledgers(id,owner_id,account_id,document_id,raw_source_json,source_store_id,source_remote_id,source_store_name,inventory_date) SELECT #{id},#{owner},#{account},#{document},raw_detail_json,store_id,remote_id,store_name,busi_date FROM inventory_documents WHERE id=#{document} AND owner_id=#{owner} AND account_id=#{account} RETURNING " + LEDGER, affectData = true)
    InventoryLedger createLedger(@Param("id") String id, @Param("owner") long owner, @Param("account") long account,
            @Param("document") long document);
    /** 只关联本账号、同一盘点单的成功任务。重复生成时保留首次关联。 */
    @Update("""
        UPDATE background_tasks SET ledger_id=#{ledger}
        WHERE id=#{task} AND owner_id=#{owner} AND account_id=#{account}
            AND kind='INVENTORY_DETAIL' AND status='SUCCEEDED' AND ledger_id IS NULL
            AND request=to_jsonb(CAST(#{document} AS bigint))
        """)
    int linkLedgerTask(@Param("owner") long owner, @Param("account") long account,
            @Param("document") long document, @Param("task") java.util.UUID task, @Param("ledger") String ledger);

    @Select("SELECT " + LEDGER + " FROM inventory_ledgers WHERE owner_id=#{owner} AND account_id=#{account} AND id=#{id}")
    InventoryLedger ledger(@Param("owner") long owner, @Param("account") long account, @Param("id") String id);
    /** 前两个月各取一份同店月盘。先选最近盘点日，同日多份以最后更新者为准，禁止跨账号补齐。 */
    @Select("""
            SELECT DISTINCT ON (date_trunc('month', inventory_date::timestamp))
            """ + LEDGER + " " + """
             FROM inventory_ledgers
             WHERE owner_id=#{owner} AND account_id=#{account} AND source_store_id=#{store}
               AND inventory_date >= #{from} AND inventory_date < #{until}
             ORDER BY date_trunc('month', inventory_date::timestamp) DESC, inventory_date DESC, updated_at DESC, id DESC
            """)
    List<InventoryLedger> comparisonLedgers(@Param("owner") long owner, @Param("account") long account,
            @Param("store") String store, @Param("from") LocalDate from, @Param("until") LocalDate until);

    @Select("SELECT id,account_id,document_id,version,created_at,updated_at," + LEDGER_METADATA + " FROM inventory_ledgers WHERE owner_id=#{owner} AND account_id=#{account} ORDER BY updated_at DESC,id LIMIT #{size} OFFSET #{offset}")
    List<InventoryModels.LedgerSummary> ledgers(@Param("owner") long owner, @Param("account") long account, @Param("size") int size, @Param("offset") long offset);
    @Select("SELECT count(*) FROM inventory_ledgers WHERE owner_id=#{owner} AND account_id=#{account}")
    long countLedgers(@Param("owner") long owner, @Param("account") long account);
    @Delete("DELETE FROM inventory_ledgers WHERE owner_id=#{owner} AND account_id=#{account} AND id=#{id} AND version=#{version}")
    int deleteLedger(@Param("owner") long owner,@Param("account") long account,@Param("id") String id,@Param("version") long version);
    @Select(value = "UPDATE inventory_ledgers SET name=#{name},version=version+1,updated_at=CURRENT_TIMESTAMP WHERE owner_id=#{owner} AND account_id=#{account} AND id=#{id} AND version=#{version} RETURNING id,account_id,document_id,version,created_at,updated_at," + LEDGER_METADATA, affectData = true)
    InventoryModels.LedgerSummary renameLedger(@Param("owner") long owner, @Param("account") long account, @Param("id") String id,
            @Param("version") long version, @Param("name") String name);
    @Select(value = """
        UPDATE inventory_ledgers SET inputs_json=CAST(#{inputs} AS jsonb),
            remarks_json=coalesce(CAST(#{remarks,jdbcType=VARCHAR} AS jsonb),remarks_json),
            version=version+1,updated_at=CURRENT_TIMESTAMP
        WHERE owner_id=#{owner} AND account_id=#{account} AND id=#{id} AND version=#{version}
        RETURNING
        """ + LEDGER, affectData = true)
    InventoryLedger saveLedger(@Param("owner") long owner, @Param("account") long account, @Param("id") String id,
            @Param("version") long version, @Param("inputs") String inputs, @Param("remarks") String remarks);

    @Select({"<script>SELECT document_id,id," + LEDGER_NAME + " AS name FROM inventory_ledgers WHERE owner_id=#{owner} AND account_id=#{account} AND document_id IN",
            "<foreach collection='ids' item='document' open='(' separator=',' close=')'>#{document}</foreach> ORDER BY updated_at DESC,id</script>"})
    List<InventoryModels.DocumentLedgerLink> ledgerLinks(@Param("owner") long owner, @Param("account") long account, @Param("ids") List<Long> ids);

    @Select({"<script>SELECT DISTINCT ON(account_id) account_id,store_name FROM inventory_documents WHERE owner_id=#{owner} AND account_id IN",
            "<foreach collection='ids' item='account' open='(' separator=',' close=')'>#{account}</foreach> ORDER BY account_id,fetched_at DESC,id DESC</script>"})
    List<InventoryModels.AccountStore> stores(@Param("owner") long owner, @Param("ids") List<Long> ids);
}
