-- 报废明细只在非审核中且每行均有原始单价时缓存；参考价补算不入库。
UPDATE scrap_documents d
SET detail_json=NULL,raw_detail_json=NULL,detail_fetched_at=NULL
WHERE detail_json IS NOT NULL AND (
    lower(btrim(info_json->>'status')) IN ('approving','审核中')
    OR lower(btrim(detail_json->'info'->>'status')) IN ('approving','审核中')
    OR jsonb_typeof(detail_json->'lines') IS DISTINCT FROM 'array'
    OR detail_json->'lines'='[]'::jsonb
    OR EXISTS (
        SELECT 1 FROM jsonb_array_elements(CASE WHEN jsonb_typeof(d.detail_json->'lines')='array'
            THEN d.detail_json->'lines' ELSE '[]'::jsonb END) line
        WHERE NULLIF(btrim(line->>'price'),'') IS NULL OR line->>'estimated'='true'
    )
);

-- 移除短暂引入的冗余标记，保留原始价格、数量、金额、原始回复和缓存时间。
UPDATE scrap_documents d
SET detail_json=jsonb_set(detail_json,'{lines}',(
    SELECT jsonb_agg(line-'estimated' ORDER BY ordinal)
    FROM jsonb_array_elements(d.detail_json->'lines') WITH ORDINALITY AS entries(line,ordinal)
))
WHERE detail_json IS NOT NULL AND EXISTS (
    SELECT 1 FROM jsonb_array_elements(d.detail_json->'lines') line WHERE line ? 'estimated'
);
