-- 上游数量可能为高精度 JSON 数字，原单保留文本。既有 JSON 已丢失的精度只能从原始响应恢复。
ALTER TABLE demand_documents
    MODIFY COLUMN raw_detail_json LONGTEXT NULL,
    MODIFY COLUMN raw_list_json LONGTEXT NULL,
    ADD CONSTRAINT ck_demand_detail_json CHECK (JSON_VALID(raw_detail_json)),
    ADD CONSTRAINT ck_demand_list_json CHECK (JSON_VALID(raw_list_json));

-- 与 ChronoUnit.DAYS.between 一致，单日跨度为 0。按跨度过滤后取本期之前最近保存的同店记录。
ALTER TABLE demand_records
    ADD COLUMN period_days INT GENERATED ALWAYS AS (DATEDIFF(end_date, start_date)) VIRTUAL,
    ADD INDEX demand_records_baseline_idx (owner_id, account_id, period_days, end_date DESC, saved_at DESC, id DESC);
