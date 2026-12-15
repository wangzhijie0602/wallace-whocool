-- 原始记录删除后不保留其派生摘要。两种来源的主键类型不同，分别建立外键。
CREATE TABLE ai_conversations (
    id UUID PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    module VARCHAR(16) NOT NULL,
    ledger_id VARCHAR(36) REFERENCES inventory_ledgers(id) ON DELETE CASCADE,
    marinade_id UUID REFERENCES marinade_sales_records(id) ON DELETE CASCADE,
    record_version BIGINT NOT NULL CHECK (record_version >= 0),
    facts JSONB NOT NULL CHECK (jsonb_typeof(facts) = 'object'),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (account_id, owner_id) REFERENCES manyibao_accounts(id, owner_id) ON DELETE CASCADE,
    CHECK ((module = 'inventory' AND ledger_id IS NOT NULL AND marinade_id IS NULL)
        OR (module = 'marinade' AND marinade_id IS NOT NULL AND ledger_id IS NULL))
);
CREATE INDEX ai_conversations_scope_idx ON ai_conversations(owner_id, account_id, module, updated_at DESC, id DESC);
CREATE INDEX ai_conversations_expiry_idx ON ai_conversations(updated_at);
CREATE INDEX ai_conversations_ledger_idx ON ai_conversations(ledger_id) WHERE ledger_id IS NOT NULL;
CREATE INDEX ai_conversations_marinade_idx ON ai_conversations(marinade_id) WHERE marinade_id IS NOT NULL;

-- 每行是一轮问答。先提交生成状态，再在事务外调用模型，完成时仅允许更新本轮。
CREATE TABLE ai_messages (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    conversation_id UUID NOT NULL REFERENCES ai_conversations(id) ON DELETE CASCADE,
    question TEXT NOT NULL,
    answer TEXT NOT NULL DEFAULT '',
    status VARCHAR(16) NOT NULL CHECK (status IN ('RUNNING','SUCCEEDED','LOCAL','FAILED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK ((status = 'RUNNING' AND answer = '') OR (status <> 'RUNNING' AND answer <> ''))
);
CREATE INDEX ai_messages_history_idx ON ai_messages(conversation_id, id DESC);
CREATE UNIQUE INDEX ai_messages_running_idx ON ai_messages(conversation_id) WHERE status = 'RUNNING';
