package com.wallace.whocool.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface DemandDeliveryPendingMapper extends PendingCatalogLock {
    int stage(
            @Param("code") String code,
            @Param("name") String name,
            @Param("specification") String specification,
            @Param("unit") String unit);
}
