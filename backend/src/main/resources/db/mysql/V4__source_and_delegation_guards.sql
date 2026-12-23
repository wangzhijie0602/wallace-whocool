-- 来源和角色字段参与级联外键。通过虚拟列计算合法性，CHECK 只引用计算结果。
ALTER TABLE ai_conversations
    ADD COLUMN valid_source BOOLEAN GENERATED ALWAYS AS (
        (ledger_id IS NOT NULL) + (marinade_id IS NOT NULL) + (sales_id IS NOT NULL)
            + (scrap_id IS NOT NULL) + (demand_id IS NOT NULL) = 1
        AND (
            (module IN ('inventory', 'correlation') AND ledger_id IS NOT NULL)
            OR (module = 'marinade' AND marinade_id IS NOT NULL)
            OR (module = 'sales' AND sales_id IS NOT NULL)
            OR (module = 'scrap' AND scrap_id IS NOT NULL)
            OR (module = 'demand' AND demand_id IS NOT NULL)
        )
    ) VIRTUAL,
    ADD CONSTRAINT ck_ai_conversation_source CHECK (valid_source = TRUE);

ALTER TABLE app_role_delegations
    ADD COLUMN distinct_roles BOOLEAN GENERATED ALWAYS AS (
        administrator_role_id <> assignable_role_id
    ) VIRTUAL,
    ADD CONSTRAINT ck_distinct_delegated_roles CHECK (distinct_roles = TRUE);
