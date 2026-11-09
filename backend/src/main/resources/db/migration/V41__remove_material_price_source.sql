CREATE OR REPLACE FUNCTION reset_material_price_on_unit_change() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.standard_unit IS DISTINCT FROM OLD.standard_unit THEN
        NEW.unit_price := NULL;
        NEW.unit_price_date := NULL;
        NEW.unit_price_observed_at := NULL;
    END IF;
    RETURN NEW;
END;
$$;

ALTER TABLE catalog_materials DROP COLUMN unit_price_source;
