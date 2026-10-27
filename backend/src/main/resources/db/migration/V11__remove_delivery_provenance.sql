-- 配送规格不再保存来源批次、来源行号；换算规则与业务字段保持原值。
-- 视图原先选择 d.*，先移除依赖，再按精简后的字段重新建立。
DROP VIEW catalog_delivery_conversions;
ALTER TABLE catalog_delivery_options DROP COLUMN import_id, DROP COLUMN source_row;
CREATE VIEW catalog_delivery_conversions AS
SELECT d.*, m.standard_unit,
       COALESCE(NULLIF(btrim(m.standard_unit), '') IS NOT NULL
           AND d.inventory_unit = m.standard_unit
           AND d.conversion_unit = m.standard_unit
           AND NULLIF(btrim(d.delivery_unit), '') IS NOT NULL, FALSE) AS unit_compatible
FROM catalog_delivery_options d
JOIN catalog_materials m ON m.code = d.material_code;
