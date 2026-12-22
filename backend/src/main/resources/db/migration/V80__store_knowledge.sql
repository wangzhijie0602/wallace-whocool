-- 文档属于网站用户和满意堡账号，删除账号同时移除文档。
CREATE TABLE ai_store_documents (
    id UUID PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    title VARCHAR(100) NOT NULL,
    source VARCHAR(200) NOT NULL,
    content TEXT NOT NULL CHECK (char_length(content) BETWEEN 1 AND 12000),
    expires_on DATE,
    version BIGINT NOT NULL DEFAULT 1 CHECK (version > 0),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (account_id, owner_id) REFERENCES manyibao_accounts(id, owner_id) ON DELETE CASCADE
);
CREATE INDEX ai_store_documents_scope ON ai_store_documents(owner_id, account_id, updated_at DESC, id);
