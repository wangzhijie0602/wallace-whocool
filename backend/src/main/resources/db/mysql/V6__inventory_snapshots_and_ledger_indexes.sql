-- 盘点原件和手填量可含 12 位整数、8 位小数。MySQL 二进制 JSON 会将小数转成双精度；
-- 这些字段只做整体读写，保留原文并仍由数据库拒绝非法 JSON。已有精度损失需从原库重新导入。
ALTER TABLE inventory_documents
    MODIFY COLUMN raw_list_json LONGTEXT NULL,
    MODIFY COLUMN raw_detail_json LONGTEXT NULL,
    ADD CONSTRAINT ck_inventory_list_json CHECK (JSON_VALID(raw_list_json)),
    ADD CONSTRAINT ck_inventory_detail_json CHECK (JSON_VALID(raw_detail_json)),
    ADD INDEX idx_inventory_latest_store (owner_id, account_id, fetched_at DESC, id DESC);

ALTER TABLE inventory_ledgers
    MODIFY COLUMN raw_source_json LONGTEXT NOT NULL,
    MODIFY COLUMN inputs_json LONGTEXT NOT NULL DEFAULT ('{}'),
    ADD CONSTRAINT ck_inventory_source_json CHECK (JSON_VALID(raw_source_json)),
    ADD CONSTRAINT ck_inventory_inputs_json CHECK (JSON_VALID(inputs_json)),
    ADD INDEX idx_ledger_page (owner_id, account_id, updated_at DESC, id),
    ADD INDEX idx_ledger_month (owner_id, account_id, source_store_id, inventory_date DESC, updated_at DESC, id DESC);

-- 共享命中必须和首次拉取保留相同的原始精度。用于查重的 cache_key 继续使用 JSON 和原摘要索引。
ALTER TABLE manyibao_business_cache
    MODIFY COLUMN payload LONGTEXT NOT NULL,
    ADD CONSTRAINT ck_business_cache_payload CHECK (JSON_VALID(payload));
