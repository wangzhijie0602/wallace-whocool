-- 原件含高精度数量、单价和金额，保留上游文本并校验 JSON。已舍入的历史数值只能从原件恢复。
ALTER TABLE scrap_documents
    MODIFY COLUMN raw_detail_json LONGTEXT NULL,
    ADD CONSTRAINT ck_scrap_detail_json CHECK (JSON_VALID(raw_detail_json));

-- 目录中的长数字标识也须与明细逐字匹配。
ALTER TABLE scrap_catalogs
    MODIFY COLUMN raw_response_json LONGTEXT NOT NULL,
    ADD CONSTRAINT ck_scrap_catalog_json CHECK (JSON_VALID(raw_response_json));

-- 日报与指定区间分析只匹配完整同段快照，同一获取时间按主键倒序选取。
ALTER TABLE scrap_records
    ADD INDEX scrap_records_period_idx (owner_id, account_id, start_date, end_date, saved_at DESC, id DESC);
