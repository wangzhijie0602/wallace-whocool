-- 每个用户、门店、指标和物料单位只保留一条当前状态。价格数值不进入持久化证据。
CREATE TABLE ai_operating_alerts (
    id UUID PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    module TEXT NOT NULL CHECK (module IN ('sales','scrap','demand','inventory')),
    item_key TEXT NOT NULL,
    state TEXT NOT NULL CHECK (state IN ('ACTIVE','DISMISSED','RECOVERED')),
    first_day DATE NOT NULL,
    last_day DATE NOT NULL,
    direction TEXT NOT NULL CHECK (direction IN ('HIGH','LOW','NORMAL')),
    evidence JSONB NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    UNIQUE(owner_id, account_id, module, item_key),
    FOREIGN KEY (account_id, owner_id) REFERENCES manyibao_accounts(id, owner_id) ON DELETE CASCADE
);
