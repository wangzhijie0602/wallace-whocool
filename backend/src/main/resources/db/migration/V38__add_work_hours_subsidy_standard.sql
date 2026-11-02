ALTER TABLE work_hours_records
    ADD COLUMN subsidy_standard NUMERIC(12,2) NOT NULL DEFAULT 3
    CHECK (subsidy_standard >= 0 AND subsidy_standard <= 1000000);
