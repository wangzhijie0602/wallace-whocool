WITH names AS (
    SELECT record.id,
        nullif(btrim(regexp_replace(inventory.store_name, '[[:cntrl:]]', ' ', 'g')), '') AS inventory_store,
        nullif(btrim(regexp_replace(account.remark, '[[:cntrl:]]', ' ', 'g')), '') AS remark,
        nullif(btrim(regexp_replace(record.snapshot #>> '{summary,sources,0,info,storeName}', '[[:cntrl:]]', ' ', 'g')), '') AS delivery_store,
        nullif(btrim(regexp_replace(account.username, '[[:cntrl:]]', ' ', 'g')), '') AS username,
        to_char(record.start_date, 'YYYY-MM-DD') ||
            CASE WHEN record.start_date <> record.end_date
                THEN ' 至 ' || to_char(record.end_date, 'YYYY-MM-DD') ELSE '' END ||
            ' 要货' AS suffix
    FROM demand_records AS record
    JOIN manyibao_accounts AS account ON account.id = record.account_id AND account.owner_id = record.owner_id
    LEFT JOIN LATERAL (
        SELECT store_name FROM inventory_documents
        WHERE owner_id = record.owner_id AND account_id = record.account_id
        ORDER BY fetched_at DESC, id DESC LIMIT 1
    ) AS inventory ON true
    WHERE record.version = 0
)
UPDATE demand_records AS record
SET name = left(coalesce(names.inventory_store, names.remark, names.delivery_store, names.username, '门店'), 46) || ' ' || names.suffix
FROM names
WHERE record.id = names.id AND record.version = 0
    AND record.name = left(coalesce(names.delivery_store, names.remark, names.username, '门店'), 46) || ' ' || names.suffix
    AND coalesce(names.inventory_store, names.remark) IS NOT NULL;
