-- 每次主动获取保存一份销售原件；列表元数据不替代原始JSON，耗用在读取时根据当前配方计算。
CREATE TABLE sales_records (
    id VARCHAR(36) PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    start_date DATE NOT NULL,
    end_date DATE NOT NULL CHECK(end_date>=start_date),
    fetched_at TIMESTAMPTZ NOT NULL,
    line_count INTEGER NOT NULL CHECK(line_count>=0),
    raw_response_json TEXT NOT NULL CHECK(jsonb_typeof(raw_response_json::jsonb)='object'),
    CONSTRAINT sales_account_owner_fk FOREIGN KEY(account_id,owner_id)
        REFERENCES manyibao_accounts(id,owner_id) ON DELETE CASCADE
);
CREATE INDEX sales_records_account_date_idx ON sales_records(owner_id,account_id,fetched_at DESC,id DESC);
