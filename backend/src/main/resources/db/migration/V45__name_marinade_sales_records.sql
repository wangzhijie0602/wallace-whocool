ALTER TABLE marinade_sales_records ADD COLUMN name VARCHAR(120);
ALTER TABLE marinade_sales_records ADD COLUMN version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0);

UPDATE marinade_sales_records r SET name = concat(
    left(regexp_replace(COALESCE(NULLIF(btrim(a.remark), ''), a.username), '[[:cntrl:]]', ' ', 'g'), 60), ' ',
    r.start_date, ' 至 ', r.end_date, ' 腌制消耗 · ', left(r.id::text, 8))
FROM manyibao_accounts a WHERE a.id = r.account_id AND a.owner_id = r.owner_id;

ALTER TABLE marinade_sales_records ALTER COLUMN name SET NOT NULL;
ALTER TABLE marinade_sales_records ADD CONSTRAINT marinade_sales_record_name_valid
    CHECK (length(btrim(name)) > 0 AND name !~ '[[:cntrl:]]');
