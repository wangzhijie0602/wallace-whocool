-- Clear prices that cannot safely be interpreted in the current standard unit.
UPDATE catalog_materials
SET unit_price = NULL,
    unit_price_date = NULL,
    unit_price_observed_at = NULL,
    unit_price_source = NULL
WHERE unit_price IS NOT NULL
  AND (unit_price_unit IS DISTINCT FROM standard_unit OR NULLIF(btrim(standard_unit), '') IS NULL);

CREATE OR REPLACE FUNCTION reset_material_price_on_unit_change() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.standard_unit IS DISTINCT FROM OLD.standard_unit THEN
        NEW.unit_price := NULL;
        NEW.unit_price_date := NULL;
        NEW.unit_price_observed_at := NULL;
        NEW.unit_price_source := NULL;
    END IF;
    RETURN NEW;
END;
$$;

ALTER TABLE catalog_materials DROP COLUMN unit_price_unit;
