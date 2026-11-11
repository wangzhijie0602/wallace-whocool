CREATE TABLE daily_sales_cache (
    owner_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    sales_date DATE NOT NULL,
    rows_json JSONB NOT NULL CHECK (jsonb_typeof(rows_json) = 'array'),
    PRIMARY KEY (account_id, owner_id, sales_date),
    FOREIGN KEY (account_id, owner_id) REFERENCES manyibao_accounts(id, owner_id) ON DELETE CASCADE
);
