-- 回执同时是消息主键。失败重跑和主动更新都复用同一行，任务到期后才允许重新创建。
CREATE UNIQUE INDEX background_daily_report_idx ON background_tasks(owner_id,account_id,request)
    WHERE kind='AI_DAILY';
