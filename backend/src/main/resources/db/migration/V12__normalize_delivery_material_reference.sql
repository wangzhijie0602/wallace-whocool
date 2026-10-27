-- 配送规格仅通过物料编码关联物料主数据，名称、标准单位不重复存储。
DROP VIEW catalog_delivery_conversions;
ALTER TABLE catalog_delivery_options DROP COLUMN inventory_name, DROP COLUMN inventory_unit;
CREATE VIEW catalog_delivery_conversions AS
SELECT d.*, m.name AS material_name, m.standard_unit,
       COALESCE(NULLIF(btrim(m.standard_unit), '') IS NOT NULL
           AND d.conversion_unit = m.standard_unit
           AND NULLIF(btrim(d.delivery_unit), '') IS NOT NULL, FALSE) AS unit_compatible
FROM catalog_delivery_options d
JOIN catalog_materials m ON m.code = d.material_code;
