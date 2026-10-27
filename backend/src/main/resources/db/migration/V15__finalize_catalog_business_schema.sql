-- 导入已完成；业务数据已独立，不再保留导入追溯档案。
-- 不使用 CASCADE，出现未预期依赖时让迁移失败，避免连带删除业务对象。
DROP TABLE catalog_import_issues;
DROP TABLE catalog_source_rows;
DROP TABLE catalog_imports;

ALTER TABLE catalog_ledger_materials RENAME TO catalog_supplier_materials;
ALTER TABLE catalog_supplier_materials RENAME COLUMN remote_material_id TO manyibao_material_id;
ALTER TABLE catalog_supplier_materials RENAME COLUMN name TO material_name;
ALTER TABLE catalog_supplier_materials RENAME COLUMN supplier TO supplier_name;
ALTER TABLE catalog_supplier_materials RENAME CONSTRAINT catalog_ledger_materials_pkey TO catalog_supplier_materials_pkey;
ALTER INDEX catalog_ledger_name_idx RENAME TO catalog_supplier_materials_name_idx;

ALTER TABLE catalog_products RENAME COLUMN source_status TO status;
ALTER VIEW catalog_product_recipes RENAME COLUMN source_status TO status;

COMMENT ON TABLE catalog_supplier_materials IS '供应商物料资料；满意堡物料ID与内部物料编码属于不同编码体系';
COMMENT ON COLUMN catalog_supplier_materials.manyibao_material_id IS '满意堡物料ID，业务主键，保留前导零';
COMMENT ON COLUMN catalog_products.status IS '特殊状态覆盖值，保留下划线前缀；NULL表示根据配方自动计算';
COMMENT ON VIEW catalog_product_recipes IS '商品配方汇总及有效状态，查询时自动计算';
