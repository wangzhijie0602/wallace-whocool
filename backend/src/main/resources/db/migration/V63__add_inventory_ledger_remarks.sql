ALTER TABLE inventory_ledgers
    ADD COLUMN remarks_json JSONB NOT NULL DEFAULT '{}';
