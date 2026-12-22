-- 一个预览对应一条审计记录。仅保留经校验的参数，不保存指令原文或模型响应。
CREATE TABLE ai_business_actions (
    id UUID PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    username TEXT NOT NULL,
    account_updated_at TIMESTAMPTZ NOT NULL,
    module TEXT NOT NULL CHECK (module IN ('sales','demand','scrap','inventory')),
    operation TEXT NOT NULL CHECK (operation IN ('RENAME','DISMISS','RESTORE')),
    target_id TEXT NOT NULL,
    target_version BIGINT NOT NULL,
    period TEXT NOT NULL,
    before_value TEXT NOT NULL,
    after_value TEXT NOT NULL,
    state TEXT NOT NULL DEFAULT 'PENDING' CHECK (state IN ('PENDING','CANCELLED','EXECUTED','STALE')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP + INTERVAL '10 minutes',
    decided_at TIMESTAMPTZ,
    FOREIGN KEY (account_id,owner_id) REFERENCES manyibao_accounts(id,owner_id) ON DELETE CASCADE
);
CREATE INDEX ai_business_actions_history ON ai_business_actions(owner_id,account_id,created_at DESC,id);
