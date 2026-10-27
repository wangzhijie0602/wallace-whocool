-- 配送编码作为业务主键；原自增主键没有其他表引用。
DROP VIEW catalog_delivery_conversions;
ALTER TABLE catalog_delivery_options DROP CONSTRAINT catalog_delivery_options_pkey;
ALTER TABLE catalog_delivery_options ADD PRIMARY KEY (delivery_code);
ALTER TABLE catalog_delivery_options ADD CONSTRAINT catalog_delivery_code_not_blank CHECK (btrim(delivery_code)<>'');
ALTER TABLE catalog_delivery_options DROP COLUMN id;
CREATE VIEW catalog_delivery_conversions AS
SELECT d.delivery_code,d.material_code,d.delivery_name,d.specification,
       d.delivery_unit,d.conversion_factor,d.conversion_unit,
       m.name AS material_name,m.standard_unit,
       COALESCE(NULLIF(btrim(m.standard_unit), '') IS NOT NULL
           AND d.conversion_unit = m.standard_unit
           AND NULLIF(btrim(d.delivery_unit), '') IS NOT NULL, FALSE) AS unit_compatible
FROM catalog_delivery_options d
JOIN catalog_materials m ON m.code=d.material_code;
