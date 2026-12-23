package com.wallace.whocool.mapper;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface CatalogPendingMapper extends PendingCatalogLock {
    record Draft(String id, String targetTable, String recordKey, String data, String missingFields,
                 String action, String source, OffsetDateTime createdAt, String version) { }

    long count(@Param("pattern") String pattern, @Param("target") String target);

    List<Draft> list(
            @Param("pattern") String pattern,
            @Param("target") String target,
            @Param("size") int size,
            @Param("offset") long offset);

    @Select(databaseId = "mysql", affectData = true, value = """
        SELECT target_table, CAST(record_key AS CHAR) AS record_key, action, base_version,
               CAST(row_version AS CHAR) AS version
        FROM catalog_pending_items WHERE id=#{id} FOR UPDATE
        """)
    @Select(value = """
        SELECT target_table,record_key::text AS record_key,action,base_version,xmin::text AS version
        FROM catalog_pending_items WHERE id=#{id} FOR UPDATE
        """, affectData = true)
    @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
    Map<String, String> lockDraft(@Param("id") long id);

    @Delete("DELETE FROM catalog_pending_items WHERE id=#{id}")
    int delete(@Param("id") long id);

    @Select(databaseId = "mysql", affectData = true, value = """
        SELECT supplier_name, contact_phone, storage_condition, CAST(row_version AS CHAR) AS version
        FROM catalog_delivery_suppliers WHERE delivery_code=#{code} FOR UPDATE
        """)
    @Select(value = """
        SELECT supplier_name,contact_phone,storage_condition,xmin::text AS version
        FROM catalog_delivery_suppliers WHERE delivery_code=#{code} FOR UPDATE
        """, affectData = true)
    @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
    Map<String, String> lockSupplier(@Param("code") String code);
}
