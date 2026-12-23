-- 到期巡检仅锁定当前批次，按租约截止时间和任务编号稳定排序。
-- V1 的 uk_running_account 和 uk_daily_report 分别保证运行互斥与日报回执唯一。
ALTER TABLE background_tasks
    ADD INDEX idx_task_lease (status, lease_until, id),
    ADD INDEX idx_task_finished (finished_at),
    ADD INDEX idx_task_execution_token (execution_token);
