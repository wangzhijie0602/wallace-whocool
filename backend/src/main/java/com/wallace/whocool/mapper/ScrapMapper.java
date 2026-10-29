package com.wallace.whocool.mapper;

import com.wallace.whocool.vo.ScrapModels;
import org.apache.ibatis.annotations.*;

@Mapper
public interface ScrapMapper {
    @Select(value="""
        INSERT INTO scrap_documents(owner_id,account_id,remote_id,store_id,bill_no,bill_date,info_json,raw_list_json)
        VALUES(#{owner},#{account},#{bill.id},#{bill.storeId},#{bill.billNo},#{bill.billDate},CAST(#{info} AS jsonb),CAST(#{raw} AS jsonb))
        ON CONFLICT(account_id,remote_id) DO UPDATE SET info_json=EXCLUDED.info_json,raw_list_json=EXCLUDED.raw_list_json,listed_at=CURRENT_TIMESTAMP
        WHERE scrap_documents.owner_id=EXCLUDED.owner_id AND scrap_documents.store_id=EXCLUDED.store_id
            AND scrap_documents.bill_no=EXCLUDED.bill_no AND scrap_documents.bill_date=EXCLUDED.bill_date
        RETURNING remote_id
        """,affectData=true)
    String upsert(@Param("owner") long owner,@Param("account") long account,@Param("bill") ScrapModels.Bill bill,
            @Param("info") String info,@Param("raw") String raw);
    @Select("SELECT info_json::text FROM scrap_documents WHERE owner_id=#{owner} AND account_id=#{account} AND remote_id=#{id}")
    String info(@Param("owner") long owner,@Param("account") long account,@Param("id") String id);
    @Select("SELECT remote_id AS id,info_json::text AS info_json,detail_json::text AS detail_json,detail_fetched_at AS fetched_at FROM scrap_documents WHERE owner_id=#{owner} AND account_id=#{account} AND remote_id=#{id}")
    ScrapModels.Cached cached(@Param("owner") long owner,@Param("account") long account,@Param("id") String id);
    @Update("UPDATE scrap_documents SET detail_json=NULL,raw_detail_json=NULL,detail_fetched_at=NULL WHERE owner_id=#{owner} AND account_id=#{account} AND remote_id=#{id}")
    int clearCache(@Param("owner") long owner,@Param("account") long account,@Param("id") String id);
    @Update("UPDATE scrap_documents SET info_json=CAST(#{info} AS jsonb) WHERE owner_id=#{owner} AND account_id=#{account} AND remote_id=#{id}")
    int updateInfo(@Param("owner") long owner,@Param("account") long account,@Param("id") String id,@Param("info") String info);
    @Update("UPDATE scrap_documents SET detail_json=CAST(#{detail} AS jsonb),raw_detail_json=CAST(#{raw} AS jsonb),detail_fetched_at=CURRENT_TIMESTAMP WHERE owner_id=#{owner} AND account_id=#{account} AND remote_id=#{id} AND detail_json IS NULL")
    int cache(@Param("owner") long owner,@Param("account") long account,@Param("id") String id,@Param("detail") String detail,@Param("raw") String raw);
    @Select("SELECT catalog_json::text FROM scrap_catalogs WHERE owner_id=#{owner} AND account_id=#{account}")
    String catalog(@Param("owner") long owner,@Param("account") long account);
    @Insert("INSERT INTO scrap_catalogs(owner_id,account_id,catalog_json,raw_response_json) VALUES(#{owner},#{account},CAST(#{catalog} AS jsonb),CAST(#{raw} AS jsonb)) ON CONFLICT(account_id) DO UPDATE SET catalog_json=EXCLUDED.catalog_json,raw_response_json=EXCLUDED.raw_response_json,fetched_at=CURRENT_TIMESTAMP WHERE scrap_catalogs.owner_id=EXCLUDED.owner_id")
    int saveCatalog(@Param("owner") long owner,@Param("account") long account,@Param("catalog") String catalog,@Param("raw") String raw);
}
