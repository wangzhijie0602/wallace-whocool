-- 关联分析绑定已保存台账，独立模块隔离普通盘点会话和需要销售权限的会话。
ALTER TABLE ai_conversations
    DROP CONSTRAINT ai_conversations_source_check,
    ADD CONSTRAINT ai_conversations_source_check CHECK (
        num_nonnulls(ledger_id, marinade_id, sales_id, scrap_id, demand_id) = 1 AND
        ((module IN ('inventory','correlation') AND ledger_id IS NOT NULL)
        OR (module = 'marinade' AND marinade_id IS NOT NULL)
        OR (module = 'sales' AND sales_id IS NOT NULL)
        OR (module = 'scrap' AND scrap_id IS NOT NULL)
        OR (module = 'demand' AND demand_id IS NOT NULL))
    );
