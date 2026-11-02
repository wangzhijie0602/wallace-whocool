ALTER TABLE manyibao_accounts
    ADD COLUMN province_code VARCHAR(2) NOT NULL DEFAULT '13',
    ADD COLUMN city_code VARCHAR(6) DEFAULT '130900',
    ADD CONSTRAINT manyibao_account_region_codes CHECK (
        (province_code ~ '^[0-9]{2}$')
        AND (city_code IS NULL OR (province_code IS NOT NULL AND city_code ~ '^[0-9]{6}$'))
    );
