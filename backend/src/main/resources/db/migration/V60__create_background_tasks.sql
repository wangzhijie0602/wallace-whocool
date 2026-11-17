CREATE TABLE background_tasks (
    id UUID PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    kind VARCHAR(32) NOT NULL,
    request JSONB NOT NULL,
    status VARCHAR(12) NOT NULL DEFAULT 'QUEUED'
        CHECK (status IN ('QUEUED', 'RUNNING', 'SUCCEEDED', 'FAILED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    lease_until TIMESTAMPTZ,
    finished_at TIMESTAMPTZ,
    read_at TIMESTAMPTZ,
    result JSONB,
    error_status INTEGER,
    error_code VARCHAR(100),
    error_message TEXT,
    FOREIGN KEY (account_id, owner_id) REFERENCES manyibao_accounts(id, owner_id) ON DELETE CASCADE
);

CREATE INDEX background_tasks_inbox_idx ON background_tasks(owner_id, created_at DESC);
CREATE INDEX background_tasks_queue_idx ON background_tasks(created_at) WHERE status = 'QUEUED';
CREATE UNIQUE INDEX background_tasks_running_idx ON background_tasks(account_id) WHERE status = 'RUNNING';
