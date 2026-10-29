-- 盘点中的物料直接补入主数据；已有非空名称、标准单位保持原值。
CREATE FUNCTION sync_inventory_materials(snapshot JSONB) RETURNS INTEGER
LANGUAGE plpgsql AS $$
DECLARE changed INTEGER;
BEGIN
    WITH candidates AS (
        SELECT btrim(row->>'code') AS code,
            CASE WHEN count(DISTINCT NULLIF(btrim(row->>'name'),''))=1 THEN min(NULLIF(btrim(row->>'name'),'')) END AS name,
            CASE WHEN count(DISTINCT NULLIF(btrim(row->>'unit'),''))=1 THEN min(NULLIF(btrim(row->>'unit'),'')) END AS unit
        FROM jsonb_array_elements(CASE WHEN jsonb_typeof(snapshot->'rows')='array' THEN snapshot->'rows' ELSE '[]'::jsonb END) row
        WHERE NULLIF(btrim(row->>'code'),'') IS NOT NULL
        GROUP BY btrim(row->>'code')
    )
    INSERT INTO catalog_materials AS existing(code,name,standard_unit)
    SELECT code,name,unit FROM candidates
    WHERE name IS NOT NULL AND length(code)<=4000 AND length(name)<=4000 AND length(coalesce(unit,''))<=4000
    ORDER BY code
    ON CONFLICT(code) DO UPDATE SET
        standard_unit=EXCLUDED.standard_unit
    WHERE NULLIF(btrim(existing.standard_unit),'') IS NULL AND EXCLUDED.standard_unit IS NOT NULL;
    GET DIAGNOSTICS changed = ROW_COUNT;
    RETURN changed;
END;
$$;

DO $$
DECLARE cached RECORD; pending_snapshot JSONB;
BEGIN
    LOCK TABLE catalog_pending_items IN SHARE ROW EXCLUSIVE MODE;
    -- 优先导入已生成的盘点物料候选，保留候选中可能已修订的名称和单位。
    SELECT jsonb_build_object('rows',coalesce(jsonb_agg(jsonb_build_object(
        'code',data->>'code','name',data->>'name','unit',data->>'standard_unit')),'[]'::jsonb))
    INTO pending_snapshot FROM catalog_pending_items
    WHERE target_table='catalog_materials' AND source_json->>'type'='inventory';
    PERFORM sync_inventory_materials(pending_snapshot);
    -- 只移除成功进入物料表的盘点候选，配送及其他类型待完善资料不受影响。
    DELETE FROM catalog_pending_items p WHERE target_table='catalog_materials' AND source_json->>'type'='inventory'
        AND NULLIF(btrim(data->>'name'),'') IS NOT NULL
        AND length(btrim(data->>'code'))<=4000 AND length(btrim(data->>'name'))<=4000
        AND length(coalesce(btrim(data->>'standard_unit'),''))<=4000
        AND EXISTS(SELECT 1 FROM catalog_materials m WHERE m.code=btrim(p.data->>'code'));

    FOR cached IN
        SELECT snapshot FROM (
            SELECT detail_json AS snapshot,detail_fetched_at AS cached_at,0 AS kind,id::text AS cache_id
            FROM inventory_documents WHERE detail_json IS NOT NULL
            UNION ALL SELECT source_json,created_at,1,id FROM inventory_ledgers
        ) sources
        ORDER BY snapshot#>>'{info,busiDate}' DESC NULLS LAST,cached_at DESC NULLS LAST,kind,cache_id
    LOOP
        PERFORM sync_inventory_materials(cached.snapshot);
    END LOOP;
END;
$$;

DROP FUNCTION stage_inventory_materials(JSONB);
