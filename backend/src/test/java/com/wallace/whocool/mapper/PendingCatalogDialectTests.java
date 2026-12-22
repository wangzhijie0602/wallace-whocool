package com.wallace.whocool.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.SqlCommandType;
import org.junit.jupiter.api.Test;

/** 离线加载两套映射，避免 MySQL 迁移覆盖原应用使用的 PostgreSQL 语句。 */
class PendingCatalogDialectTests {
    private static final List<Class<?>> TYPES = List.of(CatalogPendingMapper.class,
            DemandSupplierMapper.class, DemandDeliveryPendingMapper.class, InventoryMaterialSyncMapper.class);

    @Test
    void defaultUsesPostgresLockAndSnapshotFunction() throws IOException {
        var config = load(null);
        for (var mapper : TYPES.subList(0, 3)) {
            var lock = config.getMappedStatement(mapper.getName() + ".lockPending");
            assertThat(lock.getSqlCommandType()).isEqualTo(SqlCommandType.UPDATE);
            assertThat(lock.getBoundSql(null).getSql()).contains("LOCK TABLE catalog_pending_items");
        }
        assertThat(sql(config, InventoryMaterialSyncMapper.class, "synchronize")).contains("sync_inventory_materials");
        assertThat(sql(config, MaterialMatchMapper.class, "draft")).contains("xmin");
        assertThat(sql(config, CatalogPendingMapper.class, "list")).contains("ILIKE", "xmin");
    }

    @Test
    void mysqlUsesSharedLockAndExplicitVersions() throws IOException {
        var config = load("mysql");
        for (var mapper : TYPES.subList(0, 3)) {
            var lock = config.getMappedStatement(mapper.getName() + ".lockPending");
            assertThat(lock.getSqlCommandType()).isEqualTo(SqlCommandType.SELECT);
            assertThat(lock.isUseCache()).isFalse();
            assertThat(lock.isFlushCacheRequired()).isTrue();
            assertThat(lock.getBoundSql(null).getSql()).contains("catalog_pending_items.write", "FOR UPDATE");
        }
        assertThat(sql(config, InventoryMaterialSyncMapper.class, "synchronize")).contains("JSON_TABLE", "row_version");
        assertThat(sql(config, MaterialMatchMapper.class, "draft")).contains("JSON_VALUE", "row_version");
        assertThat(sql(config, CatalogPendingMapper.class, "list")).contains("row_version").doesNotContain("ILIKE");
    }

    private static String sql(MybatisConfiguration config, Class<?> mapper, String method) {
        return config.getMappedStatement(mapper.getName() + "." + method)
                .getBoundSql(Map.of("target", "")).getSql();
    }

    private static MybatisConfiguration load(String databaseId) throws IOException {
        var config = new MybatisConfiguration();
        config.setDatabaseId(databaseId);
        config.addMapper(MaterialMatchMapper.class);
        for (var mapper : TYPES) {
            var path = "mapper/" + mapper.getSimpleName() + ".xml";
            try (var stream = Resources.getResourceAsStream(path)) {
                new XMLMapperBuilder(stream, config, path, config.getSqlFragments()).parse();
            }
        }
        return config;
    }
}
