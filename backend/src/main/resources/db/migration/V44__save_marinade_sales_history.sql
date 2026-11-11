CREATE TABLE marinade_sales_records (
    id UUID PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    start_date DATE NOT NULL,
    end_date DATE NOT NULL CHECK (end_date >= start_date),
    saved_at TIMESTAMPTZ NOT NULL,
    line_count BIGINT NOT NULL CHECK (line_count >= 0),
    daily_sales_json JSONB NOT NULL CHECK (jsonb_typeof(daily_sales_json) = 'array'),
    FOREIGN KEY (account_id, owner_id) REFERENCES manyibao_accounts(id, owner_id) ON DELETE CASCADE
);

CREATE INDEX marinade_sales_records_account_saved
    ON marinade_sales_records (account_id, owner_id, saved_at DESC, id DESC);
