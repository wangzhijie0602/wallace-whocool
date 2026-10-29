package com.wallace.whocool.mapper;

import com.wallace.whocool.entity.DemandDocument;
import com.wallace.whocool.vo.DemandModels;
import java.util.List;
import org.apache.ibatis.annotations.*;

@Mapper
public interface DemandMapper {
    String COLUMNS="owner_id,account_id,remote_id,store_id,store_name,bill_no,up_bill_no,deliver_date,supplier_id,supplier_name,bill_type,detail_json,detail_fetched_at";
    @Select("SELECT "+COLUMNS+" FROM demand_documents WHERE owner_id=#{owner} AND account_id=#{account} AND remote_id=#{id}")
    DemandDocument document(@Param("owner") long owner,@Param("account") long account,@Param("id") String id);
    @Select({"<script>SELECT "+COLUMNS+" FROM demand_documents WHERE owner_id=#{owner} AND account_id=#{account} AND remote_id IN",
        "<foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach></script>"})
    List<DemandDocument> documents(@Param("owner") long owner,@Param("account") long account,@Param("ids") List<String> ids);
    @Select(value="""
        INSERT INTO demand_documents(owner_id,account_id,remote_id,store_id,store_name,bill_no,up_bill_no,deliver_date,supplier_id,supplier_name,bill_type)
        VALUES(#{owner},#{account},#{item.id},#{item.storeId},#{item.storeName},#{item.billNo},#{item.upBillNo},#{item.deliverDate},#{item.supplierId},#{item.supplierName},#{item.billType})
        ON CONFLICT(account_id,remote_id) DO UPDATE SET store_name=EXCLUDED.store_name,supplier_name=EXCLUDED.supplier_name,
            bill_type=EXCLUDED.bill_type,listed_at=CURRENT_TIMESTAMP
        WHERE demand_documents.owner_id=EXCLUDED.owner_id AND demand_documents.store_id=EXCLUDED.store_id
            AND demand_documents.bill_no=EXCLUDED.bill_no AND demand_documents.up_bill_no=EXCLUDED.up_bill_no
            AND demand_documents.deliver_date=EXCLUDED.deliver_date AND demand_documents.supplier_id=EXCLUDED.supplier_id
        RETURNING owner_id,account_id,remote_id,store_id,store_name,bill_no,up_bill_no,deliver_date,supplier_id,supplier_name,bill_type,detail_json,detail_fetched_at
        """,affectData=true)
    DemandDocument upsert(@Param("owner") long owner,@Param("account") long account,@Param("item") DemandModels.Delivery item);
    @Update("UPDATE demand_documents SET detail_json=CAST(#{detail} AS jsonb),detail_fetched_at=CURRENT_TIMESTAMP WHERE owner_id=#{owner} AND account_id=#{account} AND remote_id=#{id} AND detail_json IS NULL")
    int cache(@Param("owner") long owner,@Param("account") long account,@Param("id") String id,@Param("detail") String detail);
    @Update("UPDATE demand_documents SET raw_detail_json=CAST(#{raw} AS jsonb) WHERE owner_id=#{owner} AND account_id=#{account} AND remote_id=#{id} AND raw_detail_json IS NULL")
    int saveRawDetail(@Param("owner") long owner,@Param("account") long account,@Param("id") String id,@Param("raw") String raw);
    @Update("UPDATE demand_documents SET raw_list_json=CAST(#{raw} AS jsonb) WHERE owner_id=#{owner} AND account_id=#{account} AND remote_id=#{id}")
    int saveRawList(@Param("owner") long owner,@Param("account") long account,@Param("id") String id,@Param("raw") String raw);
    @Select("SELECT delivery_code,material_code,material_name,standard_unit,delivery_unit,conversion_factor,conversion_unit FROM catalog_delivery_conversions")
    List<DemandModels.Conversion> conversions();
}
