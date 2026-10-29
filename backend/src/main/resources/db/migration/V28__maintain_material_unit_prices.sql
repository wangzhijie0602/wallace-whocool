ALTER TABLE catalog_materials
    ADD COLUMN unit_price NUMERIC(28,8) CHECK (unit_price > 0 AND unit_price <= 1000000000000),
    ADD COLUMN unit_price_unit TEXT,
    ADD COLUMN unit_price_date DATE,
    ADD COLUMN unit_price_observed_at TIMESTAMPTZ,
    ADD COLUMN unit_price_source TEXT;

COMMENT ON COLUMN catalog_materials.unit_price IS '系统维护的每标准单位参考单价，由已校验的要货或报废原始价格更新';

CREATE FUNCTION reset_material_price_on_unit_change() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.standard_unit IS DISTINCT FROM OLD.standard_unit THEN
        NEW.unit_price := NULL;
        NEW.unit_price_unit := NULL;
        NEW.unit_price_date := NULL;
        NEW.unit_price_observed_at := NULL;
        NEW.unit_price_source := NULL;
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER material_price_unit_change BEFORE UPDATE OF standard_unit ON catalog_materials
    FOR EACH ROW EXECUTE FUNCTION reset_material_price_on_unit_change();
