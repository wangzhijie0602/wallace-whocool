-- 审核中单据的金额尚不可用；仅保留列表身份用于归属校验，明细每次实时读取。
UPDATE scrap_documents
SET detail_json = NULL,
    raw_detail_json = NULL,
    detail_fetched_at = NULL,
    info_json = CASE
        WHEN lower(btrim(info_json->>'status')) IN ('approving', '审核中')
        THEN jsonb_set(info_json, '{amount}', 'null'::jsonb)
        ELSE info_json
    END
WHERE lower(btrim(info_json->>'status')) IN ('approving', '审核中')
   OR lower(btrim(detail_json->'info'->>'status')) IN ('approving', '审核中')
   OR lower(btrim(raw_detail_json->'data'->'info'->>'auditStatus')) = 'approving';
