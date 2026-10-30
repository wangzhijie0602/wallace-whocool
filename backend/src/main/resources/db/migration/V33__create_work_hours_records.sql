-- Excel 工时为网站用户自己的独立记录，不要求先绑定满意堡账号。
CREATE TABLE work_hours_records (
    id VARCHAR(36) PRIMARY KEY,
    owner_id BIGINT NOT NULL REFERENCES app_users(id) ON DELETE CASCADE,
    name VARCHAR(120) NOT NULL CHECK(length(btrim(name)) > 0 AND name !~ '[[:cntrl:]]'),
    version BIGINT NOT NULL DEFAULT 0 CHECK(version >= 0),
    source_filename VARCHAR(180) NOT NULL,
    source_file BYTEA NOT NULL CHECK(octet_length(source_file) BETWEEN 1 AND 10485760),
    start_date DATE NOT NULL,
    end_date DATE NOT NULL CHECK(end_date >= start_date),
    record_count INTEGER NOT NULL CHECK(record_count > 0),
    employee_count INTEGER NOT NULL CHECK(employee_count > 0),
    total_hours NUMERIC(16,2) NOT NULL CHECK(total_hours >= 0),
    night_hours NUMERIC(16,2) NOT NULL CHECK(night_hours >= 0),
    triple_hours NUMERIC(16,2) NOT NULL CHECK(triple_hours >= 0),
    subsidy_days INTEGER NOT NULL CHECK(subsidy_days >= 0),
    anomaly_count INTEGER NOT NULL CHECK(anomaly_count >= 0),
    calculation_json TEXT NOT NULL CHECK(jsonb_typeof(calculation_json::jsonb) = 'object'),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX work_hours_owner_updated_idx ON work_hours_records(owner_id, updated_at DESC, id DESC);
