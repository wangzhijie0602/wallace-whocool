DROP VIEW catalog_product_recipes;
DROP VIEW catalog_recipe_details;

ALTER TABLE catalog_products DROP COLUMN notes;
ALTER TABLE catalog_materials DROP COLUMN notes;
ALTER TABLE catalog_recipe_lines DROP COLUMN notes, DROP COLUMN import_id, DROP COLUMN source_row;
ALTER TABLE catalog_ledger_materials DROP COLUMN import_id, DROP COLUMN source_row;
ALTER TABLE catalog_import_issues DROP COLUMN import_id, DROP COLUMN source_row;
-- 原始行原先以来源信息作复合主键，改用内部主键以保留每条原始数据。
ALTER TABLE catalog_source_rows DROP CONSTRAINT catalog_source_rows_pkey;
ALTER TABLE catalog_source_rows ADD COLUMN id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY;
ALTER TABLE catalog_source_rows DROP COLUMN import_id, DROP COLUMN source_row;

UPDATE catalog_products SET source_status=NULL WHERE source_status IS NULL OR left(source_status,1)<>'_';
ALTER TABLE catalog_products ADD CONSTRAINT catalog_product_status_allowed
CHECK (source_status IS NULL OR source_status IN ('_已下架','_料包','_无需记录','_包材','_礼品'));

CREATE VIEW catalog_recipe_details AS
SELECT r.id,r.product_code,p.name AS product_name,r.material_code,
       m.name AS material_name,r.quantity,m.standard_unit AS unit
FROM catalog_recipe_lines r
JOIN catalog_products p ON p.code=r.product_code
JOIN catalog_materials m ON m.code=r.material_code;

CREATE VIEW catalog_product_recipes AS
SELECT p.code,p.name,p.source_status AS status_override,
       COALESCE(p.source_status,CASE WHEN count(r.id)>0 THEN '已记录' ELSE '未记录' END) AS source_status,
       count(r.id) AS recipe_line_count,
       CASE WHEN count(r.id)=0 THEN 'MISSING'
            WHEN bool_and(NULLIF(btrim(m.standard_unit),'') IS NOT NULL) THEN 'RECORDED'
            ELSE 'UNIT_MISSING' END AS recipe_status,
       COALESCE(string_agg(m.name||' × '||trim_scale(r.quantity)::text||' '||COALESCE(NULLIF(m.standard_unit,''),'单位待确认'),'；' ORDER BY r.id),'') AS recipe_summary,
       p.xmin::text AS version,
       md5(p.xmin::text||':'||COALESCE(string_agg(r.id::text||':'||r.xmin::text||':'||m.xmin::text,',' ORDER BY r.id),'')) AS recipe_version
FROM catalog_products p
LEFT JOIN catalog_recipe_lines r ON r.product_code=p.code
LEFT JOIN catalog_materials m ON m.code=r.material_code
GROUP BY p.code,p.xmin::text;
