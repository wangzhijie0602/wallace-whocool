ALTER TABLE app_users
    ADD COLUMN created_by_user_id BIGINT REFERENCES app_users(id) ON DELETE SET NULL,
    ADD CONSTRAINT app_users_creator_not_self CHECK (created_by_user_id <> id);

-- 创建接口在同一事务内写入账号与审计。用相同事务时间排除旧 ID 的历史事件。
WITH creators AS (
    SELECT account.id AS account_id, min(event.actor_id) AS creator_id
    FROM app_users account
    JOIN app_access_audit event ON event.target_id = account.id
        AND event.action = 'USER_CREATED' AND event.occurred_at = account.created_at
    GROUP BY account.id
    HAVING count(DISTINCT event.actor_id) = 1
)
UPDATE app_users account SET created_by_user_id = creators.creator_id
FROM creators JOIN app_users creator ON creator.id = creators.creator_id
WHERE account.id = creators.account_id AND account.id <> creator.id
    AND creator.created_at <= account.created_at;

CREATE INDEX app_users_creator_idx ON app_users(created_by_user_id, id DESC);
