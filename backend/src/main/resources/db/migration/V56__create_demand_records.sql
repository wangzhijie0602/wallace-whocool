CREATE TABLE demand_records (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    saved_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    start_date DATE NOT NULL,
    end_date DATE NOT NULL,
    order_count INTEGER NOT NULL,
    line_count INTEGER NOT NULL,
    snapshot JSONB NOT NULL,
    FOREIGN KEY (account_id, owner_id) REFERENCES manyibao_accounts(id, owner_id) ON DELETE CASCADE
);

CREATE INDEX demand_records_scope_idx ON demand_records(owner_id, account_id, id DESC);
