-- 进货会话绑定本期要货快照，基期只保留非价格统计。
ALTER TABLE ai_conversations
    ADD COLUMN demand_id BIGINT REFERENCES demand_records(id) ON DELETE CASCADE,
    DROP CONSTRAINT ai_conversations_source_check,
    ADD CONSTRAINT ai_conversations_source_check CHECK (
        num_nonnulls(ledger_id, marinade_id, sales_id, scrap_id, demand_id) = 1 AND
        ((module = 'inventory' AND ledger_id IS NOT NULL)
        OR (module = 'marinade' AND marinade_id IS NOT NULL)
        OR (module = 'sales' AND sales_id IS NOT NULL)
        OR (module = 'scrap' AND scrap_id IS NOT NULL)
        OR (module = 'demand' AND demand_id IS NOT NULL))
    );
CREATE INDEX ai_conversations_demand_idx ON ai_conversations(demand_id) WHERE demand_id IS NOT NULL;
CREATE INDEX demand_records_period_idx ON demand_records(owner_id, account_id, end_date DESC, saved_at DESC, id DESC);
