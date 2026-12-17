-- 会话只绑定用户选中的本期，基期和盘点历史月份一样只保留统计快照。
ALTER TABLE ai_conversations
    ADD COLUMN sales_id VARCHAR(36) REFERENCES sales_records(id) ON DELETE CASCADE,
    DROP CONSTRAINT ai_conversations_check,
    ADD CONSTRAINT ai_conversations_source_check CHECK (
        num_nonnulls(ledger_id, marinade_id, sales_id) = 1 AND
        ((module = 'inventory' AND ledger_id IS NOT NULL)
        OR (module = 'marinade' AND marinade_id IS NOT NULL)
        OR (module = 'sales' AND sales_id IS NOT NULL))
    );
CREATE INDEX ai_conversations_sales_idx ON ai_conversations(sales_id) WHERE sales_id IS NOT NULL;
CREATE INDEX sales_records_period_idx ON sales_records(owner_id, account_id, end_date, start_date);
