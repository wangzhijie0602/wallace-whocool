-- 排班表属于创建者，员工名单与班次作为独立快照保存，不要求员工拥有网站账号。
CREATE TABLE staff_schedules (
    id VARCHAR(36) PRIMARY KEY,
    owner_id BIGINT NOT NULL REFERENCES app_users(id) ON DELETE CASCADE,
    name VARCHAR(120) NOT NULL CHECK(length(btrim(name)) > 0 AND name !~ '[[:cntrl:]]'),
    version BIGINT NOT NULL DEFAULT 0 CHECK(version >= 0),
    start_date DATE NOT NULL,
    end_date DATE NOT NULL CHECK(end_date >= start_date AND end_date - start_date < 93),
    status VARCHAR(16) NOT NULL CHECK(status IN ('DRAFT', 'PUBLISHED')),
    employee_count INTEGER NOT NULL CHECK(employee_count BETWEEN 0 AND 200),
    assigned_days INTEGER NOT NULL CHECK(assigned_days >= 0),
    planned_minutes INTEGER NOT NULL CHECK(planned_minutes >= 0),
    content_json TEXT NOT NULL CHECK(jsonb_typeof(content_json::jsonb) = 'object'),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX staff_schedules_owner_updated_idx ON staff_schedules(owner_id, updated_at DESC, id DESC);
