CREATE TABLE scrap_documents (
    owner_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    remote_id VARCHAR(32) NOT NULL CHECK (remote_id ~ '^[0-9]{1,32}$'),
    store_id VARCHAR(32) NOT NULL,
    bill_no VARCHAR(128) NOT NULL,
    bill_date DATE NOT NULL,
    info_json JSONB NOT NULL,
    raw_list_json JSONB NOT NULL,
    detail_json JSONB,
    raw_detail_json JSONB,
    detail_fetched_at TIMESTAMPTZ,
    listed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (account_id,remote_id),
    FOREIGN KEY (account_id,owner_id) REFERENCES manyibao_accounts(id,owner_id) ON DELETE CASCADE,
    CHECK ((detail_json IS NULL) = (detail_fetched_at IS NULL))
);
CREATE INDEX scrap_documents_scope_idx ON scrap_documents(owner_id,account_id,bill_date);
CREATE TABLE scrap_catalogs (
    owner_id BIGINT NOT NULL,
    account_id BIGINT PRIMARY KEY,
    catalog_json JSONB NOT NULL,
    raw_response_json JSONB NOT NULL,
    fetched_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (account_id,owner_id) REFERENCES manyibao_accounts(id,owner_id) ON DELETE CASCADE
);
CREATE OR REPLACE FUNCTION protect_inventory_account_identity() RETURNS TRIGGER AS $$
BEGIN
    IF NEW.username IS DISTINCT FROM OLD.username
       AND (EXISTS (SELECT 1 FROM inventory_documents WHERE account_id=OLD.id)
            OR EXISTS (SELECT 1 FROM demand_documents WHERE account_id=OLD.id)
            OR EXISTS (SELECT 1 FROM scrap_documents WHERE account_id=OLD.id)) THEN
        RAISE EXCEPTION 'Business account identity is fixed after synchronization';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;
