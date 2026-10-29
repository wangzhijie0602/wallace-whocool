-- 盘点只提供候选资料；正式物料仍须由管理员确认后写入。
ALTER TABLE catalog_pending_items ADD COLUMN source_json JSONB;

CREATE FUNCTION stage_inventory_materials(snapshot JSONB) RETURNS INTEGER
LANGUAGE plpgsql AS $$
DECLARE added INTEGER;
BEGIN
    -- 与待完善确认操作使用同一锁，重复读取或并发获取不会产生重复草稿。
    LOCK TABLE catalog_pending_items IN SHARE ROW EXCLUSIVE MODE;
    WITH candidates AS (
        SELECT btrim(row->>'code') AS code,
            CASE WHEN count(DISTINCT NULLIF(btrim(row->>'name'),''))=1 THEN min(NULLIF(btrim(row->>'name'),'')) END AS name,
            CASE WHEN count(DISTINCT NULLIF(btrim(row->>'unit'),''))=1 THEN min(NULLIF(btrim(row->>'unit'),'')) END AS unit
        FROM jsonb_array_elements(CASE WHEN jsonb_typeof(snapshot->'rows')='array' THEN snapshot->'rows' ELSE '[]'::jsonb END) row
        WHERE NULLIF(btrim(row->>'code'),'') IS NOT NULL
        GROUP BY btrim(row->>'code')
    ), drafts AS (
        SELECT c.code, coalesce(NULLIF(btrim(m.name),''),c.name) AS name,
            coalesce(NULLIF(btrim(m.standard_unit),''),c.unit) AS unit,
            CASE WHEN m.code IS NULL THEN 'create' ELSE 'update' END AS action,
            CASE WHEN m.code IS NOT NULL THEN m.xmin::text END AS base_version
        FROM candidates c LEFT JOIN catalog_materials m ON m.code=c.code
        WHERE (m.code IS NULL AND c.name IS NOT NULL)
           OR (m.code IS NOT NULL AND ((NULLIF(btrim(m.name),'') IS NULL AND c.name IS NOT NULL)
               OR (NULLIF(btrim(m.standard_unit),'') IS NULL AND c.unit IS NOT NULL)))
    )
    INSERT INTO catalog_pending_items(target_table,record_key,data,missing_fields,action,base_version,source_json)
    SELECT 'catalog_materials',jsonb_build_object('code',code),
        jsonb_build_object('code',code,'name',name,'standard_unit',unit),
        to_jsonb(array_remove(ARRAY[CASE WHEN name IS NULL THEN 'name' END,CASE WHEN unit IS NULL THEN 'standard_unit' END],NULL)),
        action,base_version,
        jsonb_build_object('type','inventory','billNo',snapshot#>>'{info,billNo}',
            'storeName',snapshot#>>'{info,storeName}','date',snapshot#>>'{info,busiDate}')
    FROM drafts WHERE length(code)<=4000 AND length(coalesce(name,''))<=4000 AND length(coalesce(unit,''))<=4000
    ON CONFLICT(target_table,record_key) DO NOTHING;
    GET DIAGNOSTICS added = ROW_COUNT;
    RETURN added;
END;
$$;

-- 一次性扫描已有盘点明细及台账原始快照，优先使用日期较新的候选。
-- 后续在获取或读取盘点时增量处理，无定时任务、无额外上游请求。
DO $$
DECLARE cached RECORD;
BEGIN
    FOR cached IN
        SELECT snapshot FROM (
            SELECT detail_json AS snapshot,detail_fetched_at AS cached_at,0 AS kind,id::text AS cache_id
            FROM inventory_documents WHERE detail_json IS NOT NULL
            UNION ALL
            SELECT source_json,created_at,1,id FROM inventory_ledgers
        ) sources
        ORDER BY snapshot#>>'{info,busiDate}' DESC NULLS LAST,cached_at DESC NULLS LAST,kind,cache_id
    LOOP
        PERFORM stage_inventory_materials(cached.snapshot);
    END LOOP;
END;
$$;
