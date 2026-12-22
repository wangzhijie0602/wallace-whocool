-- 草稿转正后被删除，独立保留确认时的资料，历史不会随正式物料改名或换算变更而变化。
CREATE TABLE catalog_material_match_confirmations (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    pending_id BIGINT NOT NULL UNIQUE,
    actor_id BIGINT NOT NULL,
    confirmed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    delivery_code TEXT NOT NULL,
    delivery_name TEXT NOT NULL,
    specification TEXT NOT NULL,
    delivery_unit TEXT NOT NULL,
    material_code TEXT NOT NULL,
    material_name TEXT NOT NULL,
    standard_unit TEXT NOT NULL,
    conversion_factor NUMERIC NOT NULL CHECK (conversion_factor > 0),
    conversion_unit TEXT NOT NULL,
    basis TEXT NOT NULL
);
