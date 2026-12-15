-- 每次领取生成独立令牌，防止过期执行者覆盖恢复后的结果。旧版本领取的任务不自动重试。
ALTER TABLE background_tasks
    ADD COLUMN execution_token UUID,
    ADD COLUMN recovered BOOLEAN NOT NULL DEFAULT FALSE;

CREATE INDEX background_tasks_active_idx ON background_tasks(account_id, created_at, id)
    WHERE status IN ('QUEUED', 'RUNNING');
