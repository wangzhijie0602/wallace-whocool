ALTER TABLE background_tasks
    ADD COLUMN ledger_id VARCHAR(36) REFERENCES inventory_ledgers(id) ON DELETE SET NULL;

CREATE INDEX background_tasks_ledger_idx ON background_tasks(ledger_id) WHERE ledger_id IS NOT NULL;
