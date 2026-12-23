-- 计薪允许部分员工暂不填写，管理人员的空时薪仍占一条。员工身份和去重由服务校验。
ALTER TABLE work_hours_records
    ADD CONSTRAINT ck_work_hours_rate_count CHECK (JSON_LENGTH(hourly_rates) <= employee_count);

-- 空白表和全休息表可以暂存为草稿，发布前必须有扣除休息后的有效工作时长。
ALTER TABLE staff_schedules
    ADD CONSTRAINT ck_schedule_publish_minutes CHECK (status <> 'PUBLISHED' OR planned_minutes > 0);
