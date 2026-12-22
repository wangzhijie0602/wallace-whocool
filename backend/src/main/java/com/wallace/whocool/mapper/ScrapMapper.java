package com.wallace.whocool.mapper;

import com.wallace.whocool.vo.ScrapModels;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface ScrapMapper {
    @Select("SELECT raw_response_json FROM scrap_catalogs WHERE owner_id=#{owner} AND account_id=#{account}")
    String catalog(@Param("owner") long owner, @Param("account") long account);

    int saveCatalog(@Param("owner") long owner, @Param("account") long account, @Param("raw") String raw);

    /** 持有账号锁时写入并复核单据身份，冲突返回空。重复导入的影响行数不能判断身份是否一致。 */
    default String upsert(long owner, long account, ScrapModels.Bill bill) {
        writeBill(owner, account, bill);
        return matchingId(owner, account, bill);
    }

    int writeBill(@Param("owner") long owner, @Param("account") long account, @Param("bill") ScrapModels.Bill bill);

    @Select("""
            SELECT remote_id FROM scrap_documents WHERE owner_id=#{owner} AND account_id=#{account}
                AND remote_id=#{bill.id} AND store_id=#{bill.storeId}
                AND bill_no=#{bill.billNo} AND bill_date=#{bill.billDate}
            """)
    String matchingId(@Param("owner") long owner, @Param("account") long account, @Param("bill") ScrapModels.Bill bill);

    @Select("""
            SELECT remote_id AS id, store_id, store_name, bill_no, bill_date, status, reason, amount,
                   raw_detail_json, detail_fetched_at AS fetched_at
            FROM scrap_documents WHERE owner_id=#{owner} AND account_id=#{account} AND remote_id=#{id}
            """)
    ScrapModels.Cached cached(@Param("owner") long owner, @Param("account") long account, @Param("id") String id);

    @Delete("DELETE FROM scrap_documents WHERE owner_id=#{owner} AND account_id=#{account} AND remote_id=#{id}")
    int delete(@Param("owner") long owner, @Param("account") long account, @Param("id") String id);

    /** 仅首次回填明细，返回零时由调用方复查并发写入的原件。 */
    @Update(databaseId = "mysql", value = """
            UPDATE scrap_documents SET raw_detail_json=#{raw}, detail_fetched_at=CURRENT_TIMESTAMP(6)
            WHERE owner_id=#{owner} AND account_id=#{account} AND remote_id=#{id} AND raw_detail_json IS NULL
            """)
    @Update("""
            UPDATE scrap_documents SET raw_detail_json=CAST(#{raw} AS jsonb), detail_fetched_at=CURRENT_TIMESTAMP
            WHERE owner_id=#{owner} AND account_id=#{account} AND remote_id=#{id} AND raw_detail_json IS NULL
            """)
    int cache(@Param("owner") long owner, @Param("account") long account, @Param("id") String id, @Param("raw") String raw);
}
