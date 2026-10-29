-- 所有业务缓存以完整原始响应为唯一依据；不构造或伪造缺失的原始回复。
-- 已生成台账必须保留创建时原件，缺少原件时停止迁移，防止丢失用户台账来源。
DO $$ BEGIN
    IF EXISTS(SELECT 1 FROM inventory_ledgers WHERE raw_source_json IS NULL) THEN
        RAISE EXCEPTION 'Ledger original response is missing; recover the original snapshot before migration';
    END IF;
END $$;

ALTER TABLE inventory_ledgers
    ADD COLUMN source_store_id VARCHAR(32),
    ADD COLUMN source_remote_id VARCHAR(32),
    ADD COLUMN source_store_name VARCHAR(256),
    ADD COLUMN inventory_date DATE;
UPDATE inventory_ledgers SET source_store_id=source_json#>>'{info,storeId}',
    source_remote_id=source_json#>>'{info,remoteId}',source_store_name=source_json#>>'{info,storeName}',
    inventory_date=(source_json#>>'{info,busiDate}')::date;
ALTER TABLE inventory_ledgers ALTER COLUMN source_store_id SET NOT NULL,
    ALTER COLUMN source_remote_id SET NOT NULL,ALTER COLUMN source_store_name SET NOT NULL,
    ALTER COLUMN inventory_date SET NOT NULL,ALTER COLUMN raw_source_json SET NOT NULL;
ALTER TABLE inventory_ledgers DROP COLUMN source_json;

UPDATE inventory_documents SET detail_fetched_at=NULL WHERE raw_detail_json IS NULL;
UPDATE demand_documents SET detail_fetched_at=NULL WHERE raw_detail_json IS NULL;
ALTER TABLE inventory_documents DROP COLUMN detail_json;
ALTER TABLE demand_documents DROP COLUMN detail_json;
ALTER TABLE inventory_documents ADD CONSTRAINT inventory_raw_detail_time CHECK ((raw_detail_json IS NULL)=(detail_fetched_at IS NULL));
ALTER TABLE demand_documents ADD CONSTRAINT demand_raw_detail_time CHECK ((raw_detail_json IS NULL)=(detail_fetched_at IS NULL));

-- 审核中单据不在数据库保留列表记录或明细，后续列表身份只存于账号隔离的短期内存。
DELETE FROM scrap_documents WHERE lower(btrim(info_json->>'status')) IN ('approving','审核中')
    OR lower(btrim(raw_detail_json#>>'{data,info,auditStatus}'))='approving';
ALTER TABLE scrap_documents ADD COLUMN store_name VARCHAR(256),ADD COLUMN status VARCHAR(128),
    ADD COLUMN reason VARCHAR(512),ADD COLUMN amount NUMERIC;
UPDATE scrap_documents SET store_name=info_json->>'storeName',status=info_json->>'status',
    reason=coalesce(info_json->>'reason',''),amount=(info_json->>'amount')::numeric,
    detail_fetched_at=CASE WHEN raw_detail_json IS NULL THEN NULL ELSE detail_fetched_at END;
ALTER TABLE scrap_documents ALTER COLUMN store_name SET NOT NULL,ALTER COLUMN status SET NOT NULL,
    ALTER COLUMN reason SET NOT NULL;
ALTER TABLE scrap_documents DROP COLUMN detail_json,DROP COLUMN info_json,DROP COLUMN raw_list_json;
ALTER TABLE scrap_documents ADD CONSTRAINT scrap_raw_detail_time CHECK ((raw_detail_json IS NULL)=(detail_fetched_at IS NULL));
ALTER TABLE scrap_catalogs DROP COLUMN catalog_json;
