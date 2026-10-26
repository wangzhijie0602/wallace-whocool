ALTER TABLE inventory_ledgers ADD COLUMN name VARCHAR(120);
ALTER TABLE inventory_ledgers ADD CONSTRAINT inventory_ledger_name_valid
    CHECK (name IS NULL OR (length(btrim(name)) > 0 AND name !~ '[[:cntrl:]]'));
