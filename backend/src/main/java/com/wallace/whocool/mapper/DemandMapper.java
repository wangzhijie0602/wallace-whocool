package com.wallace.whocool.mapper;

import com.wallace.whocool.entity.DemandDocument;
import com.wallace.whocool.vo.DemandModels;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface DemandMapper {
    String COLUMNS="owner_id,account_id,remote_id,store_id,store_name,bill_no,up_bill_no,deliver_date,supplier_id,supplier_name,bill_type,raw_detail_json,detail_fetched_at";
    @Select("SELECT "+COLUMNS+" FROM demand_documents WHERE owner_id=#{owner} AND account_id=#{account} AND remote_id=#{id}")
    DemandDocument document(@Param("owner") long owner,@Param("account") long account,@Param("id") String id);
    @Select({"<script>SELECT "+COLUMNS+" FROM demand_documents WHERE owner_id=#{owner} AND account_id=#{account} AND remote_id IN",
        "<foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach></script>"})
    List<DemandDocument> documents(@Param("owner") long owner,@Param("account") long account,@Param("ids") List<String> ids);

    /** 在账号锁所在事务内写入并核对单据身份。MySQL 无变化时的行数不能区分重复提交和身份冲突。 */
    default DemandDocument upsert(long owner, long account, DemandModels.Delivery item) {
        writeDocument(owner, account, item);
        var saved = document(owner, account, item.id());
        return saved != null && item.equals(saved.info()) ? saved : null;
    }

    /** 调用方通过 upsert 核对结果，不能以影响行数判断身份。 */
    int writeDocument(@Param("owner") long owner,@Param("account") long account,@Param("item") DemandModels.Delivery item);

    /** 明细为首次命中快照，后续并发写入不能覆盖它。 */
    @Update(databaseId = "mysql", value = """
            UPDATE demand_documents SET raw_detail_json=#{raw}, detail_fetched_at=CURRENT_TIMESTAMP(6)
            WHERE owner_id=#{owner} AND account_id=#{account} AND remote_id=#{id} AND raw_detail_json IS NULL
            """)
    @Update("UPDATE demand_documents SET raw_detail_json=CAST(#{raw} AS jsonb),detail_fetched_at=CURRENT_TIMESTAMP WHERE owner_id=#{owner} AND account_id=#{account} AND remote_id=#{id} AND raw_detail_json IS NULL")
    int cache(@Param("owner") long owner,@Param("account") long account,@Param("id") String id,@Param("raw") String raw);

    @Update(databaseId = "mysql", value = """
            UPDATE demand_documents SET raw_list_json=#{raw}
            WHERE owner_id=#{owner} AND account_id=#{account} AND remote_id=#{id}
            """)
    @Update("UPDATE demand_documents SET raw_list_json=CAST(#{raw} AS jsonb) WHERE owner_id=#{owner} AND account_id=#{account} AND remote_id=#{id}")
    int saveRawList(@Param("owner") long owner,@Param("account") long account,@Param("id") String id,@Param("raw") String raw);

    /** 去掉 MySQL 定点列补齐的尾零，避免倍率相乘后库存数量字符串多出 20 位小数。 */
    @Select(databaseId = "mysql", value = """
            SELECT delivery_code, material_code, material_name, standard_unit, delivery_unit,
                   TRIM(TRAILING '.' FROM TRIM(TRAILING '0' FROM CAST(conversion_factor AS CHAR))) AS conversion_factor,
                   conversion_unit
            FROM catalog_delivery_conversions
            """)
    @Select("SELECT delivery_code,material_code,material_name,standard_unit,delivery_unit,conversion_factor,conversion_unit FROM catalog_delivery_conversions")
    List<DemandModels.Conversion> conversions();
}
