ALTER TABLE sales_records ADD COLUMN name VARCHAR(120);
ALTER TABLE sales_records ADD COLUMN version BIGINT NOT NULL DEFAULT 0 CHECK(version >= 0);
UPDATE sales_records s SET name = concat(
    left(regexp_replace(COALESCE(NULLIF(btrim(a.remark), ''), a.username), '[[:cntrl:]]', ' ', 'g'), 60), ' ',
    s.start_date, ' 至 ', s.end_date, ' 销售 · ', left(s.id, 8))
FROM manyibao_accounts a WHERE a.id = s.account_id AND a.owner_id = s.owner_id;
ALTER TABLE sales_records ALTER COLUMN name SET NOT NULL;
ALTER TABLE sales_records ADD CONSTRAINT sales_record_name_valid CHECK(length(btrim(name)) > 0 AND name !~ '[[:cntrl:]]');
