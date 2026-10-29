package com.wallace.whocool.mapper;
import com.wallace.whocool.vo.ScrapModels;
import org.apache.ibatis.annotations.*;
@Mapper
public interface ScrapMapper {
    @Select("SELECT raw_response_json::text FROM scrap_catalogs WHERE owner_id=#{owner} AND account_id=#{account}")
    String catalog(@Param("owner") long owner,@Param("account") long account);
    @Insert("INSERT INTO scrap_catalogs(owner_id,account_id,raw_response_json) VALUES(#{owner},#{account},CAST(#{raw} AS jsonb)) ON CONFLICT(account_id) DO UPDATE SET raw_response_json=EXCLUDED.raw_response_json,fetched_at=CURRENT_TIMESTAMP WHERE scrap_catalogs.owner_id=EXCLUDED.owner_id")
    int saveCatalog(@Param("owner") long owner,@Param("account") long account,@Param("raw") String raw);
    @Select(value="""
        INSERT INTO scrap_documents(owner_id,account_id,remote_id,store_id,store_name,bill_no,bill_date,status,reason,amount)
        VALUES(#{owner},#{account},#{bill.id},#{bill.storeId},#{bill.storeName},#{bill.billNo},#{bill.billDate},#{bill.status},#{bill.reason},#{bill.amount})
        ON CONFLICT(account_id,remote_id) DO UPDATE SET store_name=EXCLUDED.store_name,status=EXCLUDED.status,
            reason=EXCLUDED.reason,amount=EXCLUDED.amount,listed_at=CURRENT_TIMESTAMP
        WHERE scrap_documents.owner_id=EXCLUDED.owner_id AND scrap_documents.store_id=EXCLUDED.store_id
            AND scrap_documents.bill_no=EXCLUDED.bill_no AND scrap_documents.bill_date=EXCLUDED.bill_date
        RETURNING remote_id
        """,affectData=true)
    String upsert(@Param("owner") long owner,@Param("account") long account,@Param("bill") ScrapModels.Bill bill);
    @Select("SELECT remote_id AS id,store_id,store_name,bill_no,bill_date,status,reason,amount,raw_detail_json::text AS raw_detail_json,detail_fetched_at AS fetched_at FROM scrap_documents WHERE owner_id=#{owner} AND account_id=#{account} AND remote_id=#{id}")
    ScrapModels.Cached cached(@Param("owner") long owner,@Param("account") long account,@Param("id") String id);
    @Delete("DELETE FROM scrap_documents WHERE owner_id=#{owner} AND account_id=#{account} AND remote_id=#{id}")
    int delete(@Param("owner") long owner,@Param("account") long account,@Param("id") String id);
    @Update("UPDATE scrap_documents SET raw_detail_json=CAST(#{raw} AS jsonb),detail_fetched_at=CURRENT_TIMESTAMP WHERE owner_id=#{owner} AND account_id=#{account} AND remote_id=#{id} AND raw_detail_json IS NULL")
    int cache(@Param("owner") long owner,@Param("account") long account,@Param("id") String id,@Param("raw") String raw);
}
