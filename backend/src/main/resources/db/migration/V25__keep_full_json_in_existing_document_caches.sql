-- 完整响应直接跟随已有单据缓存，不使用统一响应档案表。
ALTER TABLE demand_documents ADD COLUMN raw_detail_json JSONB, ADD COLUMN raw_list_json JSONB;
ALTER TABLE inventory_documents ADD COLUMN raw_detail_json JSONB, ADD COLUMN raw_list_json JSONB;
ALTER TABLE inventory_ledgers ADD COLUMN raw_source_json JSONB;

-- 将上一版本已经获取的完整数据转回对应缓存，避免再次删除或重新请求。
UPDATE demand_documents d SET raw_detail_json=r.response_json::jsonb
FROM manyibao_response_cache r WHERE d.raw_response_id=r.id AND d.owner_id=r.owner_id AND d.account_id=r.account_id;
UPDATE inventory_documents d SET raw_detail_json=r.response_json::jsonb
FROM manyibao_response_cache r WHERE d.raw_response_id=r.id AND d.owner_id=r.owner_id AND d.account_id=r.account_id;
UPDATE inventory_ledgers l SET raw_source_json=r.response_json::jsonb
FROM manyibao_response_cache r WHERE l.raw_response_id=r.id AND l.owner_id=r.owner_id AND l.account_id=r.account_id;

WITH replies AS (
    SELECT DISTINCT ON(r.account_id,row->>'id') r.owner_id,r.account_id,row->>'id' AS remote_id,r.response_json::jsonb AS body
    FROM manyibao_response_cache r
    CROSS JOIN LATERAL jsonb_array_elements(CASE WHEN jsonb_typeof(r.response_json::jsonb#>'{data,records}')='array'
        THEN r.response_json::jsonb#>'{data,records}' ELSE '[]'::jsonb END) row
    WHERE r.endpoint='/pss/applets/business/deliver/get_list'
    ORDER BY r.account_id,row->>'id',r.fetched_at DESC,r.id DESC
)
UPDATE demand_documents d SET raw_list_json=r.body FROM replies r
WHERE d.owner_id=r.owner_id AND d.account_id=r.account_id AND d.remote_id=r.remote_id;
WITH replies AS (
    SELECT DISTINCT ON(r.account_id,row->>'id') r.owner_id,r.account_id,row->>'id' AS remote_id,r.response_json::jsonb AS body
    FROM manyibao_response_cache r
    CROSS JOIN LATERAL jsonb_array_elements(CASE WHEN jsonb_typeof(r.response_json::jsonb#>'{data,records}')='array'
        THEN r.response_json::jsonb#>'{data,records}' ELSE '[]'::jsonb END) row
    WHERE r.endpoint='/pss/applets/business/inventory/store/inventory/get_list'
    ORDER BY r.account_id,row->>'id',r.fetched_at DESC,r.id DESC
)
UPDATE inventory_documents d SET raw_list_json=r.body FROM replies r
WHERE d.owner_id=r.owner_id AND d.account_id=r.account_id AND d.remote_id=r.remote_id;

ALTER TABLE demand_documents DROP COLUMN raw_response_id;
ALTER TABLE inventory_documents DROP COLUMN raw_response_id;
ALTER TABLE inventory_ledgers DROP COLUMN raw_response_id;
DROP TABLE manyibao_response_cache;
