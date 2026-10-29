package com.wallace.whocool.service;

import com.wallace.whocool.vo.InventoryModels;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** 从已校验归属的盘点原始快照补入缺失物料及空标准单位，保留已有资料。 */
@Service
public class InventoryMaterialSyncService {
    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    public InventoryMaterialSyncService(JdbcTemplate jdbc, JsonMapper json) {
        this.jdbc = jdbc; this.json = json;
    }
    @Transactional
    public void synchronize(InventoryModels.Snapshot snapshot) {
        jdbc.queryForObject("SELECT sync_inventory_materials(CAST(? AS jsonb))", Integer.class, json.writeValueAsString(snapshot));
    }
}
