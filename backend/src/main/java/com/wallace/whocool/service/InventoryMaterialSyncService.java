package com.wallace.whocool.service;

import com.wallace.whocool.vo.InventoryModels;
import com.wallace.whocool.mapper.InventoryMaterialSyncMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** 从已校验归属的盘点原始快照补入缺失物料及空标准单位，保留已有资料。 */
@Service
public class InventoryMaterialSyncService {
    private final InventoryMaterialSyncMapper mapper;
    private final JsonMapper json;
    public InventoryMaterialSyncService(InventoryMaterialSyncMapper mapper, JsonMapper json) {
        this.mapper = mapper; this.json = json;
    }
    @Transactional
    public void synchronize(InventoryModels.Snapshot snapshot) {
        mapper.synchronize(json.writeValueAsString(snapshot));
    }
}
