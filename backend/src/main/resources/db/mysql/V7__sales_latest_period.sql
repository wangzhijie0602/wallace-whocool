-- 保留区间覆盖查询的前缀，同期原件按获取时间和主键倒序取最新一份。
ALTER TABLE sales_records
    DROP INDEX sales_records_period_idx,
    ADD INDEX sales_records_latest_period_idx (owner_id, account_id, end_date, start_date, fetched_at DESC, id DESC);
