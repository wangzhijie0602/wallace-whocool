UPDATE demand_records AS record
SET name = left(coalesce(
        nullif(btrim(regexp_replace(record.snapshot #>> '{summary,sources,0,info,storeName}', '[[:cntrl:]]', ' ', 'g')), ''),
        nullif(btrim(regexp_replace(account.remark, '[[:cntrl:]]', ' ', 'g')), ''),
        nullif(btrim(regexp_replace(account.username, '[[:cntrl:]]', ' ', 'g')), ''),
        '门店'
    ), 46) || ' ' || record.name
FROM manyibao_accounts AS account
WHERE account.id = record.account_id AND account.owner_id = record.owner_id
    AND record.version = 0
    AND record.name = to_char(record.start_date, 'YYYY-MM-DD') ||
        CASE WHEN record.start_date <> record.end_date
            THEN ' 至 ' || to_char(record.end_date, 'YYYY-MM-DD') ELSE '' END ||
        ' 要货';
