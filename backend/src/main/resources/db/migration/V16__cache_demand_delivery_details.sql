-- 已读要货配送单及明细按网站用户、满意堡账号和远端配送单永久保存；无TTL。
CREATE TABLE demand_documents (
    owner_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    remote_id VARCHAR(32) NOT NULL CHECK (remote_id ~ '^[0-9]{1,32}$'),
    store_id VARCHAR(32) NOT NULL,
    store_name VARCHAR(256) NOT NULL,
    bill_no VARCHAR(128) NOT NULL DEFAULT '',
    up_bill_no VARCHAR(128) NOT NULL DEFAULT '',
    deliver_date DATE NOT NULL,
    supplier_id VARCHAR(128) NOT NULL DEFAULT '',
    supplier_name VARCHAR(256) NOT NULL DEFAULT '',
    bill_type VARCHAR(128) NOT NULL DEFAULT '',
    detail_json JSONB,
    detail_fetched_at TIMESTAMPTZ,
    listed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (account_id,remote_id),
    FOREIGN KEY (account_id,owner_id) REFERENCES manyibao_accounts(id,owner_id) ON DELETE CASCADE,
    CHECK ((detail_json IS NULL) = (detail_fetched_at IS NULL))
);
CREATE INDEX demand_documents_scope_order_idx ON demand_documents(owner_id,account_id,up_bill_no);

-- 防止账号改绑后误用另一个门店的永久缓存；密码和备注仍可修改。
CREATE OR REPLACE FUNCTION protect_inventory_account_identity() RETURNS TRIGGER AS $$
BEGIN
    IF NEW.username IS DISTINCT FROM OLD.username
       AND (EXISTS (SELECT 1 FROM inventory_documents WHERE account_id=OLD.id)
            OR EXISTS (SELECT 1 FROM demand_documents WHERE account_id=OLD.id)) THEN
        RAISE EXCEPTION 'Business account identity is fixed after synchronization';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;
