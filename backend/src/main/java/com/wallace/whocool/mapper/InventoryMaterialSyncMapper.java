package com.wallace.whocool.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface InventoryMaterialSyncMapper {
    /**
     * 从已校验的盘点快照补齐缺失物料和空单位，不覆盖人工资料。
     * @return 数据库报告的影响行数，各数据库对重复键更新的计数不同，不可作为新增物料数
     */
    Integer synchronize(@Param("snapshot") String snapshot);
}
