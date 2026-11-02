ALTER TABLE work_hours_records
    ADD COLUMN hourly_rates JSONB NOT NULL DEFAULT '[]'::jsonb CHECK (jsonb_typeof(hourly_rates) = 'array'),
    ADD COLUMN hourly_rates_version BIGINT NOT NULL DEFAULT 0 CHECK (hourly_rates_version >= 0);
