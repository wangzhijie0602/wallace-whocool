package com.wallace.whocool.mapper;

import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface DemandSupplierMapper extends PendingCatalogLock {
    int stage(
            @Param("id") String id,
            @Param("name") String name,
            @Param("supplier") String supplier,
            @Param("store") String store,
            @Param("date") String date,
            @Param("bill") String bill);

    record Supplier(String store, String date, String bill, String code, String name) { }

    void stageDelivery(@Param("rows") List<Supplier> rows);
}
