-- 按用户要求从商品、物料表移除来源批次及来源行号；保留原始导入档案。
ALTER TABLE catalog_products DROP COLUMN import_id, DROP COLUMN source_row;
ALTER TABLE catalog_materials DROP COLUMN import_id, DROP COLUMN source_row;
