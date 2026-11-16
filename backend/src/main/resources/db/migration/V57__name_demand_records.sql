ALTER TABLE demand_records
    ADD COLUMN name VARCHAR(120),
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0;

UPDATE demand_records
SET name = to_char(start_date, 'YYYY-MM-DD') ||
    CASE WHEN start_date <> end_date THEN ' 至 ' || to_char(end_date, 'YYYY-MM-DD') ELSE '' END ||
    ' 要货';

ALTER TABLE demand_records ALTER COLUMN name SET NOT NULL;