-- 报废会话绑定保存的快照，删除快照时同步清理会话及问答。
ALTER TABLE ai_conversations
    ADD COLUMN scrap_id BIGINT REFERENCES scrap_records(id) ON DELETE CASCADE,
    DROP CONSTRAINT ai_conversations_source_check,
    ADD CONSTRAINT ai_conversations_source_check CHECK (
        num_nonnulls(ledger_id, marinade_id, sales_id, scrap_id) = 1 AND
        ((module = 'inventory' AND ledger_id IS NOT NULL)
        OR (module = 'marinade' AND marinade_id IS NOT NULL)
        OR (module = 'sales' AND sales_id IS NOT NULL)
        OR (module = 'scrap' AND scrap_id IS NOT NULL))
    );
CREATE INDEX ai_conversations_scrap_idx ON ai_conversations(scrap_id) WHERE scrap_id IS NOT NULL;
