package com.wallace.whocool.mapper;

import com.wallace.whocool.vo.MaterialMatch.Candidate;
import com.wallace.whocool.vo.MaterialMatch.Draft;
import com.wallace.whocool.vo.MaterialMatch.History;
import java.math.BigDecimal;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 从共享正式资料读取别名，未确认的其他草稿不能提供匹配依据。 */
@Mapper
public interface MaterialMatchMapper {
    record Reference(String code, String name, String unit, String deliveryCode, String alias,
            String specification, String deliveryUnit, String conversionUnit) { }

    /** 只允许配送规格类待完善项。 */
    // JSON_VALUE 将 JSON null 和缺失字段均读为 SQL NULL，避免把字符串 "null" 当成物料编码。
    @Select(databaseId = "mysql", value = """
            SELECT CAST(row_version AS CHAR) AS version,
                   JSON_VALUE(data, '$.delivery_code') AS code,
                   JSON_VALUE(data, '$.delivery_name' RETURNING CHAR(4000)) AS name,
                   COALESCE(JSON_VALUE(data, '$.specification' RETURNING CHAR(4000)), '') AS specification,
                   COALESCE(JSON_VALUE(data, '$.delivery_unit'), '') AS unit,
                   COALESCE(JSON_VALUE(data, '$.material_code'), '') AS material_code,
                   COALESCE(JSON_VALUE(data, '$.conversion_unit' RETURNING CHAR(4000)), '') AS conversion_unit
            FROM catalog_pending_items WHERE id=#{id} AND target_table='catalog_delivery_options'
            """)
    @Select("""
            SELECT xmin::text AS version, data->>'delivery_code' AS code, data->>'delivery_name' AS name,
                   coalesce(data->>'specification','') AS specification, coalesce(data->>'delivery_unit','') AS unit,
                   coalesce(data->>'material_code','') AS material_code, coalesce(data->>'conversion_unit','') AS conversion_unit
            FROM catalog_pending_items WHERE id=#{id} AND target_table='catalog_delivery_options'
            """)
    Draft draft(@Param("id") long id);

    /** 包括没有配送资料的物料。明确排序确保同一份资料反复预览时指纹稳定。 */
    @Select("""
            SELECT m.code, m.name, coalesce(m.standard_unit,'') AS unit, coalesce(d.delivery_code,'') AS delivery_code,
                   coalesce(d.delivery_name,'') AS alias, coalesce(d.specification,'') AS specification,
                   coalesce(d.delivery_unit,'') AS delivery_unit, coalesce(d.conversion_unit,'') AS conversion_unit
            FROM catalog_materials m LEFT JOIN catalog_delivery_options d ON d.material_code=m.code
            ORDER BY m.code, d.delivery_code, d.delivery_unit
            """)
    List<Reference> references();

    /** 锁定将被写入配送关系的物料，防止核对单位后又被并发修改。 */
    @Select("SELECT code FROM catalog_materials WHERE code=#{code} FOR SHARE")
    String lockMaterial(@Param("code") String code);

    /** 与配送草稿转正在同一个事务提交。 */
    @Insert("""
            INSERT INTO catalog_material_match_confirmations(pending_id, actor_id, delivery_code, delivery_name,
                specification, delivery_unit, material_code, material_name, standard_unit, conversion_factor, conversion_unit, basis)
            VALUES (#{id}, #{actor}, #{draft.code}, #{draft.name}, #{draft.specification}, #{draft.unit},
                #{item.code}, #{item.name}, #{item.unit}, #{factor}, #{unit}, #{basis})
            """)
    void record(@Param("id") long id, @Param("actor") long actor, @Param("draft") Draft draft,
            @Param("item") Candidate item, @Param("factor") BigDecimal factor, @Param("unit") String unit,
            @Param("basis") String basis);

    /** 最近二十次确认，数字编码按字符串传输。 */
    @Select(databaseId = "mysql", value = """
            SELECT delivery_code, delivery_name, specification, delivery_unit, material_code, material_name,
                   standard_unit, TRIM(TRAILING '.' FROM TRIM(TRAILING '0' FROM CAST(conversion_factor AS CHAR))) AS factor,
                   conversion_unit, basis, CAST(actor_id AS CHAR) AS actor_id, confirmed_at
            FROM catalog_material_match_confirmations ORDER BY id DESC LIMIT 20
            """)
    @Select("""
            SELECT delivery_code, delivery_name, specification, delivery_unit, material_code, material_name,
                   standard_unit, conversion_factor::text AS factor, conversion_unit, basis,
                   actor_id::text AS actor_id, confirmed_at
            FROM catalog_material_match_confirmations ORDER BY id DESC LIMIT 20
            """)
    List<History> recent();
}
