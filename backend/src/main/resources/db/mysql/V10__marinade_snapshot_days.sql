-- 腌制历史按门店日历逐日保存。无销量日也应占一个位置，避免重算和次日预测漏掉空白日。
ALTER TABLE marinade_sales_records
    ADD CONSTRAINT ck_marinade_snapshot_days
    CHECK (JSON_LENGTH(daily_sales_json) = DATEDIFF(end_date, start_date) + 1);
