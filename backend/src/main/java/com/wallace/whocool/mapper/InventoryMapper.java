package com.wallace.whocool.mapper;

import com.wallace.whocool.entity.InventoryDocument;
import com.wallace.whocool.entity.InventoryLedger;
import com.wallace.whocool.vo.InventoryModels;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface InventoryMapper {
    String DOCUMENT = """
            id, owner_id, account_id, remote_id, store_id, store_name, org_code, busi_date,
            bill_no, status, raw_detail_json, fetched_at, detail_fetched_at
            """;
    String SCOPE = " WHERE owner_id=#{owner} AND account_id=#{account}";
    String LEDGER_KEY = SCOPE + " AND id=#{id}";

    @Select("SELECT " + DOCUMENT + " FROM inventory_documents" + SCOPE
            + " ORDER BY busi_date DESC, id DESC LIMIT #{size} OFFSET #{offset}")
    List<InventoryDocument> documents(@Param("owner") long owner, @Param("account") long account,
            @Param("size") int size, @Param("offset") long offset);

    @Select("SELECT COUNT(*) FROM inventory_documents" + SCOPE)
    long countDocuments(@Param("owner") long owner, @Param("account") long account);

    @Select("SELECT " + DOCUMENT + " FROM inventory_documents" + SCOPE + " AND id=#{id}")
    InventoryDocument document(@Param("owner") long owner, @Param("account") long account, @Param("id") long id);

    /** 在账号写锁内执行。重复远端编号只能更新原门店的单据，不能覆盖其他门店的缓存。 */
    void writeDocument(@Param("owner") long owner, @Param("account") long account,
            @Param("item") InventoryModels.Summary item);

    /** 必须与写入共用事务。MySQL 的影响行数无法区分未变化和跨门店冲突，用原始身份回查。 */
    @Select("SELECT " + DOCUMENT + " FROM inventory_documents" + SCOPE
            + " AND remote_id=#{item.remoteId} AND store_id=#{item.storeId}")
    InventoryDocument writtenDocument(@Param("owner") long owner, @Param("account") long account,
            @Param("item") InventoryModels.Summary item);

    @Update(databaseId = "mysql", value = "UPDATE inventory_documents SET raw_detail_json=#{raw},"
            + " org_code=#{org}, detail_fetched_at=CURRENT_TIMESTAMP(6)" + SCOPE + " AND id=#{id}")
    @Update("UPDATE inventory_documents SET raw_detail_json=CAST(#{raw} AS jsonb),"
            + " org_code=#{org}, detail_fetched_at=CURRENT_TIMESTAMP" + SCOPE + " AND id=#{id}")
    int saveRawDetail(@Param("owner") long owner, @Param("account") long account, @Param("id") long id,
            @Param("org") String org, @Param("raw") String raw);

    @Update(databaseId = "mysql", value = "UPDATE inventory_documents SET raw_list_json=#{raw}" + SCOPE + " AND id=#{id}")
    @Update("UPDATE inventory_documents SET raw_list_json=CAST(#{raw} AS jsonb)" + SCOPE + " AND id=#{id}")
    int saveRawList(@Param("owner") long owner, @Param("account") long account,
            @Param("id") long id, @Param("raw") String raw);

    /** 在同一条语句中固化明细与来源信息，无可见明细时不生成空台账。 */
    @Insert("""
            INSERT INTO inventory_ledgers(id, owner_id, account_id, document_id, raw_source_json,
                source_store_id, source_remote_id, source_store_name, inventory_date)
            SELECT #{id}, owner_id, account_id, id, raw_detail_json, store_id, remote_id, store_name, busi_date
            FROM inventory_documents
            WHERE id=#{document} AND owner_id=#{owner} AND account_id=#{account} AND raw_detail_json IS NOT NULL
            """)
    int createLedger(@Param("id") String id, @Param("owner") long owner, @Param("account") long account,
            @Param("document") long document);

    /** 仅首次绑定同一归属、账号和盘点单的成功任务，数字文档编号不能与 JSON 字符串混用。 */
    int linkLedgerTask(@Param("owner") long owner, @Param("account") long account,
            @Param("document") long document, @Param("task") UUID task, @Param("ledger") String ledger);

    InventoryLedger ledger(@Param("owner") long owner, @Param("account") long account, @Param("id") String id);

    /** 每月只取同门店最近盘点日的最新台账，缺月不向范围外递补。 */
    List<InventoryLedger> comparisonLedgers(@Param("owner") long owner, @Param("account") long account,
            @Param("store") String store, @Param("from") LocalDate from, @Param("until") LocalDate until);

    List<InventoryModels.LedgerSummary> ledgers(@Param("owner") long owner, @Param("account") long account,
            @Param("size") int size, @Param("offset") long offset);

    InventoryModels.LedgerSummary ledgerSummary(@Param("owner") long owner, @Param("account") long account,
            @Param("id") String id);

    @Select("SELECT COUNT(*) FROM inventory_ledgers" + SCOPE)
    long countLedgers(@Param("owner") long owner, @Param("account") long account);

    @Delete("DELETE FROM inventory_ledgers" + LEDGER_KEY + " AND version=#{version}")
    int deleteLedger(@Param("owner") long owner, @Param("account") long account, @Param("id") String id,
            @Param("version") long version);

    @Update("UPDATE inventory_ledgers SET name=#{name}, version=version+1, updated_at=CURRENT_TIMESTAMP(6)"
            + LEDGER_KEY + " AND version=#{version}")
    int renameLedger(@Param("owner") long owner, @Param("account") long account, @Param("id") String id,
            @Param("version") long version, @Param("name") String name);

    /** 输入与备注共用一个版本。未传备注时保留旧值，传空对象时清空。 */
    int saveLedger(@Param("owner") long owner, @Param("account") long account, @Param("id") String id,
            @Param("version") long version, @Param("inputs") String inputs, @Param("remarks") String remarks);

    List<InventoryModels.DocumentLedgerLink> ledgerLinks(@Param("owner") long owner, @Param("account") long account,
            @Param("ids") List<Long> ids);

    List<InventoryModels.AccountStore> stores(@Param("owner") long owner, @Param("ids") List<Long> ids);
}
