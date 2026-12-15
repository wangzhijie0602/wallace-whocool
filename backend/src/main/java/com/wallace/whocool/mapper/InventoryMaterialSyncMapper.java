package com.wallace.whocool.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface InventoryMaterialSyncMapper {
    @Select(value = "SELECT sync_inventory_materials(CAST(#{snapshot} AS jsonb))", affectData = true)
    @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
    Integer synchronize(@Param("snapshot") String snapshot);
}
