-- 主单缓存与旧配送子单使用不同的本地 ID，保留原始缓存。
ALTER TABLE demand_documents DROP CONSTRAINT demand_documents_remote_id_check;
ALTER TABLE demand_documents ALTER COLUMN remote_id TYPE VARCHAR(39);
ALTER TABLE demand_documents ADD CONSTRAINT demand_documents_remote_id_check
    CHECK (remote_id ~ '^(driver:)?[0-9]{1,32}$');

CREATE TABLE catalog_delivery_suppliers (
    delivery_code TEXT PRIMARY KEY CHECK (btrim(delivery_code) <> ''),
    material_name TEXT NOT NULL CHECK (btrim(material_name) <> ''),
    supplier_name TEXT,
    contact_phone TEXT,
    storage_condition TEXT
);

CREATE TABLE catalog_delivery_supplier_aliases (
    manyibao_material_id TEXT PRIMARY KEY,
    delivery_code TEXT NOT NULL REFERENCES catalog_delivery_suppliers(delivery_code) ON UPDATE CASCADE
);

-- 相同的完整响应可能由多个子单共享，先去重，再取原始 ID 和配送编码的直接证据。
CREATE TEMP TABLE confirmed_delivery_suppliers ON COMMIT DROP AS
WITH raw AS (
    SELECT DISTINCT raw_detail_json
    FROM demand_documents
    WHERE raw_detail_json IS NOT NULL AND remote_id NOT LIKE 'driver:%'
), evidence AS (
    SELECT DISTINCT btrim(line->>'materialId') AS id, btrim(line->>'materialNum') AS code
    FROM raw CROSS JOIN LATERAL jsonb_array_elements(
        CASE WHEN jsonb_typeof(raw_detail_json#>'{data,list}')='array'
             THEN raw_detail_json#>'{data,list}' ELSE '[]'::jsonb END
    ) AS lines(line)
    WHERE btrim(line->>'materialId') ~ '^[0-9]+$' AND btrim(line->>'materialId') !~ '^0+$'
        AND NULLIF(btrim(line->>'materialNum'),'') IS NOT NULL
), direct AS (
    SELECT id,min(code) AS code FROM evidence GROUP BY id HAVING count(*)=1
), approved(code,id,preferred) AS (VALUES
    ('114010','313',true),('114010','51667',false),
    ('114056','27671',true),('114056','26713',false),
    ('211014','58064',true),('211014','26697',false),('211014','58063',false),
    ('213065','46644',true),('213065','45',false),
    ('241066','28241',true),('241066','69',false)
), approved_groups AS (
    SELECT a.code
    FROM approved a LEFT JOIN catalog_supplier_materials s ON s.manyibao_material_id=a.id
    LEFT JOIN direct d ON d.id=a.id
    GROUP BY a.code
    HAVING count(s.manyibao_material_id)=count(*) AND count(DISTINCT (
        btrim(s.material_name),NULLIF(btrim(s.supplier_name),''),NULLIF(btrim(s.contact_phone),''),NULLIF(btrim(s.storage_condition),'')
    ))=1 AND bool_and(d.code IS NULL OR d.code=a.code)
), candidates AS (
    SELECT d.code,d.id,true AS preferred FROM direct d
    JOIN catalog_supplier_materials s ON s.manyibao_material_id=d.id
    WHERE NOT EXISTS (SELECT 1 FROM approved a JOIN approved_groups g USING(code) WHERE a.id=d.id)
    UNION ALL
    SELECT a.code,a.id,a.preferred FROM approved a JOIN approved_groups g USING(code)
), eligible AS (
    SELECT c.code FROM candidates c JOIN catalog_supplier_materials s ON s.manyibao_material_id=c.id
    GROUP BY c.code HAVING count(DISTINCT (
        btrim(s.material_name),NULLIF(btrim(s.supplier_name),''),NULLIF(btrim(s.contact_phone),''),NULLIF(btrim(s.storage_condition),'')
    ))=1
)
SELECT c.* FROM candidates c JOIN eligible e USING(code);

INSERT INTO catalog_delivery_suppliers(delivery_code,material_name,supplier_name,contact_phone,storage_condition)
SELECT DISTINCT ON (c.code) c.code,COALESCE(n.delivery_name,s.material_name),s.supplier_name,s.contact_phone,s.storage_condition
FROM confirmed_delivery_suppliers c JOIN catalog_supplier_materials s ON s.manyibao_material_id=c.id
LEFT JOIN LATERAL (
    SELECT delivery_name FROM catalog_delivery_options o
    WHERE o.delivery_code=c.code AND NULLIF(btrim(o.delivery_name),'') IS NOT NULL
    ORDER BY o.delivery_unit NULLS LAST,o.id LIMIT 1
) n ON true
ORDER BY c.code,c.preferred DESC,c.id;

INSERT INTO catalog_delivery_supplier_aliases(manyibao_material_id,delivery_code)
SELECT id,code FROM confirmed_delivery_suppliers;

DELETE FROM catalog_supplier_materials s USING catalog_delivery_supplier_aliases a
WHERE s.manyibao_material_id=a.manyibao_material_id;
