package com.wallace.whocool.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface DemandDeliveryPendingMapper {
    @Update("LOCK TABLE catalog_pending_items IN SHARE ROW EXCLUSIVE MODE")
    void lockPending();

    int stage(
            @Param("code") String code,
            @Param("name") String name,
            @Param("specification") String specification,
            @Param("unit") String unit);
}
