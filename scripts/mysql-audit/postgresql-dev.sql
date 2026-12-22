-- 只读开发库预检，仅限 wallace-whocool-dev。请在无未提交事务的独立连接执行，遇错立即停止。

BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;

SET LOCAL search_path = pg_catalog, public;

SET LOCAL statement_timeout = '90s';

-- 库名不符时让事务失败，后续查询不能继续。
SELECT 1 / (current_database() = 'wallace-whocool-dev')::int AS dev_guard;

SELECT version, success FROM flyway_schema_history ORDER BY installed_rank DESC LIMIT 1;

-- 逐表计数，排除 Flyway 历史和视图。
SELECT 'ai_business_actions' AS table_name, count(*) AS total FROM ai_business_actions
UNION ALL
SELECT 'ai_call_usage' AS table_name, count(*) AS total FROM ai_call_usage
UNION ALL
SELECT 'ai_conversations' AS table_name, count(*) AS total FROM ai_conversations
UNION ALL
SELECT 'ai_daily_calls' AS table_name, count(*) AS total FROM ai_daily_calls
UNION ALL
SELECT 'ai_messages' AS table_name, count(*) AS total FROM ai_messages
UNION ALL
SELECT 'ai_operating_alerts' AS table_name, count(*) AS total FROM ai_operating_alerts
UNION ALL
SELECT 'ai_settings' AS table_name, count(*) AS total FROM ai_settings
UNION ALL
SELECT 'ai_store_documents' AS table_name, count(*) AS total FROM ai_store_documents
UNION ALL
SELECT 'app_permissions' AS table_name, count(*) AS total FROM app_permissions
UNION ALL
SELECT 'app_role_delegations' AS table_name, count(*) AS total FROM app_role_delegations
UNION ALL
SELECT 'app_role_permissions' AS table_name, count(*) AS total FROM app_role_permissions
UNION ALL
SELECT 'app_roles' AS table_name, count(*) AS total FROM app_roles
UNION ALL
SELECT 'app_user_permissions' AS table_name, count(*) AS total FROM app_user_permissions
UNION ALL
SELECT 'app_user_roles' AS table_name, count(*) AS total FROM app_user_roles
UNION ALL
SELECT 'app_users' AS table_name, count(*) AS total FROM app_users
UNION ALL
SELECT 'background_tasks' AS table_name, count(*) AS total FROM background_tasks
UNION ALL
SELECT 'catalog_delivery_options' AS table_name, count(*) AS total FROM catalog_delivery_options
UNION ALL
SELECT 'catalog_delivery_supplier_aliases' AS table_name, count(*) AS total FROM catalog_delivery_supplier_aliases
UNION ALL
SELECT 'catalog_delivery_suppliers' AS table_name, count(*) AS total FROM catalog_delivery_suppliers
UNION ALL
SELECT 'catalog_material_match_confirmations' AS table_name, count(*) AS total FROM catalog_material_match_confirmations
UNION ALL
SELECT 'catalog_materials' AS table_name, count(*) AS total FROM catalog_materials
UNION ALL
SELECT 'catalog_pending_items' AS table_name, count(*) AS total FROM catalog_pending_items
UNION ALL
SELECT 'catalog_products' AS table_name, count(*) AS total FROM catalog_products
UNION ALL
SELECT 'catalog_recipe_lines' AS table_name, count(*) AS total FROM catalog_recipe_lines
UNION ALL
SELECT 'catalog_supplier_materials' AS table_name, count(*) AS total FROM catalog_supplier_materials
UNION ALL
SELECT 'daily_sales_cache' AS table_name, count(*) AS total FROM daily_sales_cache
UNION ALL
SELECT 'demand_documents' AS table_name, count(*) AS total FROM demand_documents
UNION ALL
SELECT 'demand_records' AS table_name, count(*) AS total FROM demand_records
UNION ALL
SELECT 'inventory_documents' AS table_name, count(*) AS total FROM inventory_documents
UNION ALL
SELECT 'inventory_ledgers' AS table_name, count(*) AS total FROM inventory_ledgers
UNION ALL
SELECT 'manyibao_account_proxies' AS table_name, count(*) AS total FROM manyibao_account_proxies
UNION ALL
SELECT 'manyibao_accounts' AS table_name, count(*) AS total FROM manyibao_accounts
UNION ALL
SELECT 'manyibao_business_cache' AS table_name, count(*) AS total FROM manyibao_business_cache
UNION ALL
SELECT 'marinade_sales_records' AS table_name, count(*) AS total FROM marinade_sales_records
UNION ALL
SELECT 'sales_records' AS table_name, count(*) AS total FROM sales_records
UNION ALL
SELECT 'scrap_catalogs' AS table_name, count(*) AS total FROM scrap_catalogs
UNION ALL
SELECT 'scrap_documents' AS table_name, count(*) AS total FROM scrap_documents
UNION ALL
SELECT 'scrap_records' AS table_name, count(*) AS total FROM scrap_records
UNION ALL
SELECT 'spring_session' AS table_name, count(*) AS total FROM spring_session
UNION ALL
SELECT 'spring_session_attributes' AS table_name, count(*) AS total FROM spring_session_attributes
UNION ALL
SELECT 'staff_schedules' AS table_name, count(*) AS total FROM staff_schedules
UNION ALL
SELECT 'work_hours_records' AS table_name, count(*) AS total FROM work_hours_records;

SELECT code, id FROM app_roles WHERE code IN ('ADMIN','USER','SUPER_ADMIN') ORDER BY code;

SELECT code, id FROM app_permissions ORDER BY code;

SELECT r.code AS builtin_role, p.code AS permission_code
FROM app_role_permissions x
JOIN app_roles r ON r.id = x.role_id
JOIN app_permissions p ON p.id = x.permission_id
WHERE r.code IN ('ADMIN','USER','SUPER_ADMIN')
ORDER BY 1, 2;

SELECT (SELECT count(*) FROM app_users WHERE created_by_user_id = id) AS self_created,
       (SELECT count(*) FROM app_user_roles WHERE role_id = 3) AS super_admin_bindings,
       (SELECT count(*) FROM background_tasks WHERE status IN ('QUEUED','RUNNING')) AS unfinished_tasks,
       (SELECT count(*) FROM ai_messages WHERE status = 'RUNNING') AS unfinished_messages,
       (SELECT count(*) FROM ai_call_usage WHERE outcome = 'RUNNING') AS unfinished_calls;

-- 按 V13 检查目标字符上限、数值溢出或舍入、UTC 时间范围。空表无分组行。
SELECT 'ai_business_actions' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM ai_business_actions CROSS JOIN LATERAL (VALUES
    ('account_updated_at', "account_updated_at" AT TIME ZONE 'UTC' < DATE '1000-01-01' OR "account_updated_at" AT TIME ZONE 'UTC' >= DATE '10000-01-01'),
    ('module', char_length("module") > 32),
    ('operation', char_length("operation") > 32),
    ('state', char_length("state") > 32),
    ('created_at', "created_at" AT TIME ZONE 'UTC' < DATE '1000-01-01' OR "created_at" AT TIME ZONE 'UTC' >= DATE '10000-01-01'),
    ('expires_at', "expires_at" AT TIME ZONE 'UTC' < DATE '1000-01-01' OR "expires_at" AT TIME ZONE 'UTC' >= DATE '10000-01-01'),
    ('decided_at', "decided_at" AT TIME ZONE 'UTC' < DATE '1000-01-01' OR "decided_at" AT TIME ZONE 'UTC' >= DATE '10000-01-01')) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'ai_call_usage' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM ai_call_usage CROSS JOIN LATERAL (VALUES
    ('model', char_length("model") > 256),
    ('usage_day', "usage_day" < DATE '1000-01-01' OR "usage_day" >= DATE '10000-01-01'),
    ('started_at', "started_at" AT TIME ZONE 'UTC' < DATE '1000-01-01' OR "started_at" AT TIME ZONE 'UTC' >= DATE '10000-01-01'),
    ('outcome', char_length("outcome") > 16)) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'ai_conversations' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM ai_conversations CROSS JOIN LATERAL (VALUES
    ('module', char_length("module") > 16),
    ('ledger_id', char_length("ledger_id") > 36),
    ('updated_at', "updated_at" AT TIME ZONE 'UTC' < DATE '1000-01-01' OR "updated_at" AT TIME ZONE 'UTC' >= DATE '10000-01-01'),
    ('sales_id', char_length("sales_id") > 36)) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'ai_daily_calls' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM ai_daily_calls CROSS JOIN LATERAL (VALUES
    ('usage_day', "usage_day" < DATE '1000-01-01' OR "usage_day" >= DATE '10000-01-01')) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'ai_messages' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM ai_messages CROSS JOIN LATERAL (VALUES
    ('status', char_length("status") > 16),
    ('created_at', "created_at" AT TIME ZONE 'UTC' < DATE '1000-01-01' OR "created_at" AT TIME ZONE 'UTC' >= DATE '10000-01-01')) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'ai_operating_alerts' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM ai_operating_alerts CROSS JOIN LATERAL (VALUES
    ('module', char_length("module") > 32),
    ('item_key', char_length("item_key") > 512),
    ('state', char_length("state") > 32),
    ('first_day', "first_day" < DATE '1000-01-01' OR "first_day" >= DATE '10000-01-01'),
    ('last_day', "last_day" < DATE '1000-01-01' OR "last_day" >= DATE '10000-01-01'),
    ('direction', char_length("direction") > 32)) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'ai_store_documents' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM ai_store_documents CROSS JOIN LATERAL (VALUES
    ('title', char_length("title") > 100),
    ('source', char_length("source") > 200),
    ('expires_on', "expires_on" < DATE '1000-01-01' OR "expires_on" >= DATE '10000-01-01'),
    ('updated_at', "updated_at" AT TIME ZONE 'UTC' < DATE '1000-01-01' OR "updated_at" AT TIME ZONE 'UTC' >= DATE '10000-01-01')) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'app_permissions' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM app_permissions CROSS JOIN LATERAL (VALUES
    ('code', char_length("code") > 80),
    ('name', char_length("name") > 80)) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'app_roles' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM app_roles CROSS JOIN LATERAL (VALUES
    ('code', char_length("code") > 40),
    ('name', char_length("name") > 80)) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'app_users' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM app_users CROSS JOIN LATERAL (VALUES
    ('username', char_length("username") > 254),
    ('password_hash', char_length("password_hash") > 512),
    ('created_at', "created_at" AT TIME ZONE 'UTC' < DATE '1000-01-01' OR "created_at" AT TIME ZONE 'UTC' >= DATE '10000-01-01')) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'background_tasks' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM background_tasks CROSS JOIN LATERAL (VALUES
    ('kind', char_length("kind") > 32),
    ('status', char_length("status") > 12),
    ('created_at', "created_at" AT TIME ZONE 'UTC' < DATE '1000-01-01' OR "created_at" AT TIME ZONE 'UTC' >= DATE '10000-01-01'),
    ('lease_until', "lease_until" AT TIME ZONE 'UTC' < DATE '1000-01-01' OR "lease_until" AT TIME ZONE 'UTC' >= DATE '10000-01-01'),
    ('finished_at', "finished_at" AT TIME ZONE 'UTC' < DATE '1000-01-01' OR "finished_at" AT TIME ZONE 'UTC' >= DATE '10000-01-01'),
    ('read_at', "read_at" AT TIME ZONE 'UTC' < DATE '1000-01-01' OR "read_at" AT TIME ZONE 'UTC' >= DATE '10000-01-01'),
    ('error_code', char_length("error_code") > 100),
    ('result_ref', char_length("result_ref") > 256),
    ('ledger_id', char_length("ledger_id") > 36)) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'catalog_delivery_options' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM catalog_delivery_options CROSS JOIN LATERAL (VALUES
    ('material_code', char_length("material_code") > 191),
    ('delivery_code', char_length("delivery_code") > 191),
    ('delivery_unit', char_length("delivery_unit") > 191),
    ('conversion_factor', abs("conversion_factor") >= 1e30::numeric OR "conversion_factor" <> round("conversion_factor", 20))) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'catalog_delivery_supplier_aliases' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM catalog_delivery_supplier_aliases CROSS JOIN LATERAL (VALUES
    ('manyibao_material_id', char_length("manyibao_material_id") > 191),
    ('delivery_code', char_length("delivery_code") > 191)) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'catalog_delivery_suppliers' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM catalog_delivery_suppliers CROSS JOIN LATERAL (VALUES
    ('delivery_code', char_length("delivery_code") > 191),
    ('material_name', char_length("material_name") > 512)) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'catalog_material_match_confirmations' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM catalog_material_match_confirmations CROSS JOIN LATERAL (VALUES
    ('confirmed_at', "confirmed_at" AT TIME ZONE 'UTC' < DATE '1000-01-01' OR "confirmed_at" AT TIME ZONE 'UTC' >= DATE '10000-01-01'),
    ('delivery_code', char_length("delivery_code") > 191),
    ('delivery_unit', char_length("delivery_unit") > 191),
    ('material_code', char_length("material_code") > 191),
    ('material_name', char_length("material_name") > 512),
    ('conversion_factor', abs("conversion_factor") >= 1e30::numeric OR "conversion_factor" <> round("conversion_factor", 20))) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'catalog_materials' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM catalog_materials CROSS JOIN LATERAL (VALUES
    ('code', char_length("code") > 191),
    ('name', char_length("name") > 512),
    ('unit_price', abs("unit_price") >= 1e20::numeric OR "unit_price" <> round("unit_price", 8)),
    ('unit_price_date', "unit_price_date" < DATE '1000-01-01' OR "unit_price_date" >= DATE '10000-01-01'),
    ('unit_price_observed_at', "unit_price_observed_at" AT TIME ZONE 'UTC' < DATE '1000-01-01' OR "unit_price_observed_at" AT TIME ZONE 'UTC' >= DATE '10000-01-01')) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'catalog_pending_items' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM catalog_pending_items CROSS JOIN LATERAL (VALUES
    ('target_table', char_length("target_table") > 100),
    ('created_at', "created_at" AT TIME ZONE 'UTC' < DATE '1000-01-01' OR "created_at" AT TIME ZONE 'UTC' >= DATE '10000-01-01'),
    ('updated_at', "updated_at" AT TIME ZONE 'UTC' < DATE '1000-01-01' OR "updated_at" AT TIME ZONE 'UTC' >= DATE '10000-01-01'),
    ('action', char_length("action") > 16)) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'catalog_products' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM catalog_products CROSS JOIN LATERAL (VALUES
    ('code', char_length("code") > 191),
    ('name', char_length("name") > 512)) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'catalog_recipe_lines' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM catalog_recipe_lines CROSS JOIN LATERAL (VALUES
    ('product_code', char_length("product_code") > 191),
    ('material_code', char_length("material_code") > 191),
    ('quantity', abs("quantity") >= 1e30::numeric OR "quantity" <> round("quantity", 20))) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'catalog_supplier_materials' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM catalog_supplier_materials CROSS JOIN LATERAL (VALUES
    ('manyibao_material_id', char_length("manyibao_material_id") > 191),
    ('material_name', char_length("material_name") > 512)) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'daily_sales_cache' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM daily_sales_cache CROSS JOIN LATERAL (VALUES
    ('sales_date', "sales_date" < DATE '1000-01-01' OR "sales_date" >= DATE '10000-01-01')) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'demand_documents' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM demand_documents CROSS JOIN LATERAL (VALUES
    ('remote_id', char_length("remote_id") > 39),
    ('store_id', char_length("store_id") > 32),
    ('store_name', char_length("store_name") > 256),
    ('bill_no', char_length("bill_no") > 128),
    ('up_bill_no', char_length("up_bill_no") > 128),
    ('deliver_date', "deliver_date" < DATE '1000-01-01' OR "deliver_date" >= DATE '10000-01-01'),
    ('supplier_id', char_length("supplier_id") > 128),
    ('supplier_name', char_length("supplier_name") > 256),
    ('bill_type', char_length("bill_type") > 128),
    ('detail_fetched_at', "detail_fetched_at" AT TIME ZONE 'UTC' < DATE '1000-01-01' OR "detail_fetched_at" AT TIME ZONE 'UTC' >= DATE '10000-01-01'),
    ('listed_at', "listed_at" AT TIME ZONE 'UTC' < DATE '1000-01-01' OR "listed_at" AT TIME ZONE 'UTC' >= DATE '10000-01-01')) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'demand_records' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM demand_records CROSS JOIN LATERAL (VALUES
    ('saved_at', "saved_at" AT TIME ZONE 'UTC' < DATE '1000-01-01' OR "saved_at" AT TIME ZONE 'UTC' >= DATE '10000-01-01'),
    ('start_date', "start_date" < DATE '1000-01-01' OR "start_date" >= DATE '10000-01-01'),
    ('end_date', "end_date" < DATE '1000-01-01' OR "end_date" >= DATE '10000-01-01'),
    ('name', char_length("name") > 120)) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'inventory_documents' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM inventory_documents CROSS JOIN LATERAL (VALUES
    ('remote_id', char_length("remote_id") > 32),
    ('store_id', char_length("store_id") > 32),
    ('store_name', char_length("store_name") > 256),
    ('org_code', char_length("org_code") > 128),
    ('busi_date', "busi_date" < DATE '1000-01-01' OR "busi_date" >= DATE '10000-01-01'),
    ('bill_no', char_length("bill_no") > 128),
    ('status', char_length("status") > 128),
    ('fetched_at', "fetched_at" AT TIME ZONE 'UTC' < DATE '1000-01-01' OR "fetched_at" AT TIME ZONE 'UTC' >= DATE '10000-01-01'),
    ('detail_fetched_at', "detail_fetched_at" AT TIME ZONE 'UTC' < DATE '1000-01-01' OR "detail_fetched_at" AT TIME ZONE 'UTC' >= DATE '10000-01-01')) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'inventory_ledgers' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM inventory_ledgers CROSS JOIN LATERAL (VALUES
    ('id', char_length("id") > 36),
    ('created_at', "created_at" AT TIME ZONE 'UTC' < DATE '1000-01-01' OR "created_at" AT TIME ZONE 'UTC' >= DATE '10000-01-01'),
    ('updated_at', "updated_at" AT TIME ZONE 'UTC' < DATE '1000-01-01' OR "updated_at" AT TIME ZONE 'UTC' >= DATE '10000-01-01'),
    ('name', char_length("name") > 120),
    ('source_store_id', char_length("source_store_id") > 32),
    ('source_remote_id', char_length("source_remote_id") > 32),
    ('source_store_name', char_length("source_store_name") > 256),
    ('inventory_date', "inventory_date" < DATE '1000-01-01' OR "inventory_date" >= DATE '10000-01-01'),
    ('notice_read_at', "notice_read_at" AT TIME ZONE 'UTC' < DATE '1000-01-01' OR "notice_read_at" AT TIME ZONE 'UTC' >= DATE '10000-01-01')) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'manyibao_account_proxies' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM manyibao_account_proxies CROSS JOIN LATERAL (VALUES
    ('proxy_host', char_length("proxy_host") > 15),
    ('created_at', "created_at" AT TIME ZONE 'UTC' < DATE '1000-01-01' OR "created_at" AT TIME ZONE 'UTC' >= DATE '10000-01-01'),
    ('provider_key', char_length("provider_key") > 80)) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'manyibao_accounts' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM manyibao_accounts CROSS JOIN LATERAL (VALUES
    ('username', char_length("username") > 256),
    ('remark', char_length("remark") > 2000),
    ('created_at', "created_at" AT TIME ZONE 'UTC' < DATE '1000-01-01' OR "created_at" AT TIME ZONE 'UTC' >= DATE '10000-01-01'),
    ('updated_at', "updated_at" AT TIME ZONE 'UTC' < DATE '1000-01-01' OR "updated_at" AT TIME ZONE 'UTC' >= DATE '10000-01-01'),
    ('province_code', char_length("province_code") > 2),
    ('city_code', char_length("city_code") > 6)) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'manyibao_business_cache' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM manyibao_business_cache CROSS JOIN LATERAL (VALUES
    ('kind', char_length("kind") > 32),
    ('upstream_user_id', char_length("upstream_user_id") > 191),
    ('store_id', char_length("store_id") > 191),
    ('fetched_at', "fetched_at" AT TIME ZONE 'UTC' < DATE '1000-01-01' OR "fetched_at" AT TIME ZONE 'UTC' >= DATE '10000-01-01')) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'marinade_sales_records' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM marinade_sales_records CROSS JOIN LATERAL (VALUES
    ('start_date', "start_date" < DATE '1000-01-01' OR "start_date" >= DATE '10000-01-01'),
    ('end_date', "end_date" < DATE '1000-01-01' OR "end_date" >= DATE '10000-01-01'),
    ('saved_at', "saved_at" AT TIME ZONE 'UTC' < DATE '1000-01-01' OR "saved_at" AT TIME ZONE 'UTC' >= DATE '10000-01-01'),
    ('name', char_length("name") > 120)) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'sales_records' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM sales_records CROSS JOIN LATERAL (VALUES
    ('id', char_length("id") > 36),
    ('start_date', "start_date" < DATE '1000-01-01' OR "start_date" >= DATE '10000-01-01'),
    ('end_date', "end_date" < DATE '1000-01-01' OR "end_date" >= DATE '10000-01-01'),
    ('fetched_at', "fetched_at" AT TIME ZONE 'UTC' < DATE '1000-01-01' OR "fetched_at" AT TIME ZONE 'UTC' >= DATE '10000-01-01'),
    ('name', char_length("name") > 120)) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'scrap_catalogs' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM scrap_catalogs CROSS JOIN LATERAL (VALUES
    ('fetched_at', "fetched_at" AT TIME ZONE 'UTC' < DATE '1000-01-01' OR "fetched_at" AT TIME ZONE 'UTC' >= DATE '10000-01-01')) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'scrap_documents' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM scrap_documents CROSS JOIN LATERAL (VALUES
    ('remote_id', char_length("remote_id") > 32),
    ('store_id', char_length("store_id") > 32),
    ('bill_no', char_length("bill_no") > 128),
    ('bill_date', "bill_date" < DATE '1000-01-01' OR "bill_date" >= DATE '10000-01-01'),
    ('detail_fetched_at', "detail_fetched_at" AT TIME ZONE 'UTC' < DATE '1000-01-01' OR "detail_fetched_at" AT TIME ZONE 'UTC' >= DATE '10000-01-01'),
    ('listed_at', "listed_at" AT TIME ZONE 'UTC' < DATE '1000-01-01' OR "listed_at" AT TIME ZONE 'UTC' >= DATE '10000-01-01'),
    ('store_name', char_length("store_name") > 256),
    ('status', char_length("status") > 128),
    ('reason', char_length("reason") > 512),
    ('amount', abs("amount") >= 1e30::numeric OR "amount" <> round("amount", 20))) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'scrap_records' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM scrap_records CROSS JOIN LATERAL (VALUES
    ('name', char_length("name") > 120),
    ('saved_at', "saved_at" AT TIME ZONE 'UTC' < DATE '1000-01-01' OR "saved_at" AT TIME ZONE 'UTC' >= DATE '10000-01-01'),
    ('start_date', "start_date" < DATE '1000-01-01' OR "start_date" >= DATE '10000-01-01'),
    ('end_date', "end_date" < DATE '1000-01-01' OR "end_date" >= DATE '10000-01-01')) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'spring_session' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM spring_session CROSS JOIN LATERAL (VALUES
    ('primary_id', char_length("primary_id") > 36),
    ('session_id', char_length("session_id") > 36),
    ('principal_name', char_length("principal_name") > 254)) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'spring_session_attributes' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM spring_session_attributes CROSS JOIN LATERAL (VALUES
    ('session_primary_id', char_length("session_primary_id") > 36),
    ('attribute_name', char_length("attribute_name") > 200)) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'staff_schedules' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM staff_schedules CROSS JOIN LATERAL (VALUES
    ('id', char_length("id") > 36),
    ('name', char_length("name") > 120),
    ('start_date', "start_date" < DATE '1000-01-01' OR "start_date" >= DATE '10000-01-01'),
    ('end_date', "end_date" < DATE '1000-01-01' OR "end_date" >= DATE '10000-01-01'),
    ('status', char_length("status") > 16),
    ('created_at', "created_at" AT TIME ZONE 'UTC' < DATE '1000-01-01' OR "created_at" AT TIME ZONE 'UTC' >= DATE '10000-01-01'),
    ('updated_at', "updated_at" AT TIME ZONE 'UTC' < DATE '1000-01-01' OR "updated_at" AT TIME ZONE 'UTC' >= DATE '10000-01-01')) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'work_hours_records' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM work_hours_records CROSS JOIN LATERAL (VALUES
    ('id', char_length("id") > 36),
    ('name', char_length("name") > 120),
    ('source_filename', char_length("source_filename") > 180),
    ('start_date', "start_date" < DATE '1000-01-01' OR "start_date" >= DATE '10000-01-01'),
    ('end_date', "end_date" < DATE '1000-01-01' OR "end_date" >= DATE '10000-01-01'),
    ('total_hours', abs("total_hours") >= 1e14::numeric OR "total_hours" <> round("total_hours", 2)),
    ('night_hours', abs("night_hours") >= 1e14::numeric OR "night_hours" <> round("night_hours", 2)),
    ('triple_hours', abs("triple_hours") >= 1e14::numeric OR "triple_hours" <> round("triple_hours", 2)),
    ('created_at', "created_at" AT TIME ZONE 'UTC' < DATE '1000-01-01' OR "created_at" AT TIME ZONE 'UTC' >= DATE '10000-01-01'),
    ('updated_at', "updated_at" AT TIME ZONE 'UTC' < DATE '1000-01-01' OR "updated_at" AT TIME ZONE 'UTC' >= DATE '10000-01-01'),
    ('subsidy_standard', abs("subsidy_standard") >= 1e10::numeric OR "subsidy_standard" <> round("subsidy_standard", 2))) AS v(field, bad)
GROUP BY field;

-- 检查 JSON 原文及重复键。jsonb 已折叠历史重复键，无法还原原文。
SELECT 'ai_conversations' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM ai_conversations CROSS JOIN LATERAL (VALUES
    ('facts', "facts" IS NOT NULL AND NOT ("facts"::text IS JSON WITH UNIQUE KEYS))) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'ai_operating_alerts' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM ai_operating_alerts CROSS JOIN LATERAL (VALUES
    ('evidence', "evidence" IS NOT NULL AND NOT ("evidence"::text IS JSON WITH UNIQUE KEYS))) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'background_tasks' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM background_tasks CROSS JOIN LATERAL (VALUES
    ('request', "request" IS NOT NULL AND NOT ("request"::text IS JSON WITH UNIQUE KEYS)),
    ('result', "result" IS NOT NULL AND NOT ("result"::text IS JSON WITH UNIQUE KEYS))) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'catalog_pending_items' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM catalog_pending_items CROSS JOIN LATERAL (VALUES
    ('record_key', "record_key" IS NOT NULL AND NOT ("record_key"::text IS JSON WITH UNIQUE KEYS)),
    ('data', "data" IS NOT NULL AND NOT ("data"::text IS JSON WITH UNIQUE KEYS)),
    ('missing_fields', "missing_fields" IS NOT NULL AND NOT ("missing_fields"::text IS JSON WITH UNIQUE KEYS)),
    ('source_json', "source_json" IS NOT NULL AND NOT ("source_json"::text IS JSON WITH UNIQUE KEYS))) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'daily_sales_cache' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM daily_sales_cache CROSS JOIN LATERAL (VALUES
    ('rows_json', "rows_json" IS NOT NULL AND NOT ("rows_json"::text IS JSON WITH UNIQUE KEYS))) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'demand_documents' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM demand_documents CROSS JOIN LATERAL (VALUES
    ('raw_detail_json', "raw_detail_json" IS NOT NULL AND NOT ("raw_detail_json"::text IS JSON WITH UNIQUE KEYS)),
    ('raw_list_json', "raw_list_json" IS NOT NULL AND NOT ("raw_list_json"::text IS JSON WITH UNIQUE KEYS))) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'demand_records' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM demand_records CROSS JOIN LATERAL (VALUES
    ('snapshot', "snapshot" IS NOT NULL AND NOT ("snapshot"::text IS JSON WITH UNIQUE KEYS))) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'inventory_documents' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM inventory_documents CROSS JOIN LATERAL (VALUES
    ('raw_detail_json', "raw_detail_json" IS NOT NULL AND NOT ("raw_detail_json"::text IS JSON WITH UNIQUE KEYS)),
    ('raw_list_json', "raw_list_json" IS NOT NULL AND NOT ("raw_list_json"::text IS JSON WITH UNIQUE KEYS))) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'inventory_ledgers' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM inventory_ledgers CROSS JOIN LATERAL (VALUES
    ('inputs_json', "inputs_json" IS NOT NULL AND NOT ("inputs_json"::text IS JSON WITH UNIQUE KEYS)),
    ('raw_source_json', "raw_source_json" IS NOT NULL AND NOT ("raw_source_json"::text IS JSON WITH UNIQUE KEYS)),
    ('remarks_json', "remarks_json" IS NOT NULL AND NOT ("remarks_json"::text IS JSON WITH UNIQUE KEYS))) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'manyibao_business_cache' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM manyibao_business_cache CROSS JOIN LATERAL (VALUES
    ('cache_key', "cache_key" IS NOT NULL AND NOT ("cache_key"::text IS JSON WITH UNIQUE KEYS)),
    ('payload', "payload" IS NOT NULL AND NOT ("payload"::text IS JSON WITH UNIQUE KEYS))) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'marinade_sales_records' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM marinade_sales_records CROSS JOIN LATERAL (VALUES
    ('daily_sales_json', "daily_sales_json" IS NOT NULL AND NOT ("daily_sales_json"::text IS JSON WITH UNIQUE KEYS))) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'sales_records' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM sales_records CROSS JOIN LATERAL (VALUES
    ('raw_response_json', "raw_response_json" IS NOT NULL AND NOT ("raw_response_json"::text IS JSON WITH UNIQUE KEYS))) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'scrap_catalogs' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM scrap_catalogs CROSS JOIN LATERAL (VALUES
    ('raw_response_json', "raw_response_json" IS NOT NULL AND NOT ("raw_response_json"::text IS JSON WITH UNIQUE KEYS))) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'scrap_documents' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM scrap_documents CROSS JOIN LATERAL (VALUES
    ('raw_detail_json', "raw_detail_json" IS NOT NULL AND NOT ("raw_detail_json"::text IS JSON WITH UNIQUE KEYS))) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'scrap_records' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM scrap_records CROSS JOIN LATERAL (VALUES
    ('snapshot', "snapshot" IS NOT NULL AND NOT ("snapshot"::text IS JSON WITH UNIQUE KEYS))) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'staff_schedules' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM staff_schedules CROSS JOIN LATERAL (VALUES
    ('content_json', "content_json" IS NOT NULL AND NOT ("content_json"::text IS JSON WITH UNIQUE KEYS))) AS v(field, bad)
GROUP BY field
UNION ALL
SELECT 'work_hours_records' AS table_name, field, count(*) FILTER (WHERE bad) AS violations
FROM work_hours_records CROSS JOIN LATERAL (VALUES
    ('calculation_json', "calculation_json" IS NOT NULL AND NOT ("calculation_json"::text IS JSON WITH UNIQUE KEYS)),
    ('hourly_rates', "hourly_rates" IS NOT NULL AND NOT ("hourly_rates"::text IS JSON WITH UNIQUE KEYS))) AS v(field, bad)
GROUP BY field;

-- 对目标原生 JSON，筛查超出精确整数范围或经 double 文本往返会改变的数字。
-- 这是风险筛查，实际写入后仍需按业务精度对账。超过范围的值不尝试强转。
SELECT field, count(*) AS numbers, count(*) FILTER (WHERE CASE
           WHEN abs(n) > 9007199254740991 THEN true
           WHEN n <> 0 AND abs(n) < 1e-307 THEN true
           ELSE n <> n::double precision::text::numeric END) AS review_numbers
FROM (
    SELECT 'ai_conversations.facts' AS field, "facts"::jsonb AS doc FROM ai_conversations
    UNION ALL
    SELECT 'ai_operating_alerts.evidence' AS field, "evidence"::jsonb AS doc FROM ai_operating_alerts
    UNION ALL
    SELECT 'background_tasks.request' AS field, "request"::jsonb AS doc FROM background_tasks
    UNION ALL
    SELECT 'background_tasks.result' AS field, "result"::jsonb AS doc FROM background_tasks
    UNION ALL
    SELECT 'catalog_pending_items.record_key' AS field, "record_key"::jsonb AS doc FROM catalog_pending_items
    UNION ALL
    SELECT 'catalog_pending_items.data' AS field, "data"::jsonb AS doc FROM catalog_pending_items
    UNION ALL
    SELECT 'catalog_pending_items.missing_fields' AS field, "missing_fields"::jsonb AS doc FROM catalog_pending_items
    UNION ALL
    SELECT 'catalog_pending_items.source_json' AS field, "source_json"::jsonb AS doc FROM catalog_pending_items
    UNION ALL
    SELECT 'daily_sales_cache.rows_json' AS field, "rows_json"::jsonb AS doc FROM daily_sales_cache
    UNION ALL
    SELECT 'demand_records.snapshot' AS field, "snapshot"::jsonb AS doc FROM demand_records
    UNION ALL
    SELECT 'inventory_ledgers.remarks_json' AS field, "remarks_json"::jsonb AS doc FROM inventory_ledgers
    UNION ALL
    SELECT 'manyibao_business_cache.cache_key' AS field, "cache_key"::jsonb AS doc FROM manyibao_business_cache
    UNION ALL
    SELECT 'marinade_sales_records.daily_sales_json' AS field, "daily_sales_json"::jsonb AS doc FROM marinade_sales_records
    UNION ALL
    SELECT 'scrap_records.snapshot' AS field, "snapshot"::jsonb AS doc FROM scrap_records
    UNION ALL
    SELECT 'work_hours_records.hourly_rates' AS field, "hourly_rates"::jsonb AS doc FROM work_hours_records
) AS docs
CROSS JOIN LATERAL jsonb_path_query(doc, 'strict $.** ? (@.type() == "number")') AS x(val)
CROSS JOIN LATERAL (SELECT val::numeric AS n) AS num
GROUP BY field ORDER BY field;

-- 待办按业务键核对。未知类型必须人工处理，不能将源库 xmin 直接写入目标库。
SELECT p.target_table, p.action, count(*) AS total,
       count(*) FILTER (WHERE p.action = 'create' AND
           (d.id IS NOT NULL OR s.delivery_code IS NOT NULL OR m.manyibao_material_id IS NOT NULL)) AS conflicts,
       count(*) FILTER (WHERE p.action = 'update' AND p.target_table = 'catalog_delivery_suppliers'
           AND s.xmin::text IS DISTINCT FROM p.base_version) AS stale_or_missing,
       count(*) FILTER (WHERE p.target_table NOT IN ('catalog_delivery_options','catalog_delivery_suppliers',
           'catalog_supplier_materials') OR (p.action = 'update' AND p.target_table <> 'catalog_delivery_suppliers')) AS manual
FROM catalog_pending_items p
LEFT JOIN catalog_delivery_options d ON p.target_table = 'catalog_delivery_options'
    AND d.delivery_code = p.record_key->>'delivery_code'
    AND d.delivery_unit IS NOT DISTINCT FROM (p.record_key->>'delivery_unit')
LEFT JOIN catalog_delivery_suppliers s ON p.target_table = 'catalog_delivery_suppliers'
    AND s.delivery_code = p.record_key->>'delivery_code'
LEFT JOIN catalog_supplier_materials m ON p.target_table = 'catalog_supplier_materials'
    AND m.manyibao_material_id = p.record_key->>'manyibao_material_id'
GROUP BY p.target_table, p.action ORDER BY 1, 2;

-- 同时兼容上游原件和旧版归一化快照。无法辨识的快照不能算作通过。
SELECT origin, count(*) AS snapshots,
       count(*) FILTER (WHERE jsonb_typeof(items) IS DISTINCT FROM 'array') AS unknown_shape,
       sum(stats.lines) AS lines, max(stats.code_size) AS max_code, max(stats.name_size) AS max_name,
       sum(stats.oversize) AS oversize, sum(stats.missing_name) AS missing_name
FROM (
    SELECT 'inventory_documents' AS origin, raw_detail_json AS doc FROM inventory_documents WHERE raw_detail_json IS NOT NULL
    UNION ALL
    SELECT 'inventory_ledgers', raw_source_json FROM inventory_ledgers
) AS docs
CROSS JOIN LATERAL (SELECT coalesce(doc#>'{data,list}', doc->'rows') AS items) AS shape
CROSS JOIN LATERAL (
    SELECT count(*) AS lines, max(length(code)) AS code_size, max(length(name)) AS name_size,
           count(*) FILTER (WHERE length(code) > 191 OR length(name) > 512) AS oversize,
           count(*) FILTER (WHERE nullif(btrim(name),'') IS NULL) AS missing_name
    FROM jsonb_array_elements(CASE WHEN jsonb_typeof(items) = 'array' THEN items ELSE '[]'::jsonb END) AS j(item)
    CROSS JOIN LATERAL (SELECT coalesce(item->>'materialNum', item->>'code') AS code,
                               coalesce(item->>'materialName', item->>'name') AS name) AS fields
) AS stats
GROUP BY origin ORDER BY origin;

SELECT recipe_status, count(*) AS products, sum(recipe_line_count) AS lines,
       max(octet_length(recipe_summary)) AS max_summary_bytes
FROM catalog_product_recipes GROUP BY recipe_status ORDER BY recipe_status;

SELECT unit_compatible, count(*) AS conversions FROM catalog_delivery_conversions GROUP BY unit_compatible;

-- 这些是独立风险项，空单价和仅有列表的单据本身不等于坏数据。
SELECT (SELECT count(*) FROM catalog_materials WHERE unit_price IS NULL) AS no_price,
       (SELECT count(*) FROM inventory_documents WHERE raw_detail_json IS NULL) AS inventory_list_only,
       (SELECT count(*) FROM demand_documents WHERE raw_detail_json IS NULL) AS demand_list_only,
       (SELECT count(*) FROM scrap_documents WHERE raw_detail_json IS NULL) AS scrap_list_only,
       (SELECT count(*) FROM inventory_ledgers WHERE inputs_json <> '{}'::jsonb) AS edited_ledgers,
       (SELECT count(*) FROM inventory_ledgers WHERE remarks_json <> '{}'::jsonb) AS remarked_ledgers,
       (SELECT max(octet_length(source_file)) FROM work_hours_records) AS max_workbook_bytes;

-- 新增约束、窄生成列和摘要键的预检。含数字的键要复核规范化策略。
SELECT (SELECT count(*) FROM staff_schedules WHERE status = 'PUBLISHED' AND planned_minutes <= 0) AS published_zero,
       (SELECT count(*) FROM marinade_sales_records
        WHERE jsonb_array_length(daily_sales_json::jsonb) <> end_date - start_date + 1) AS day_mismatch,
       (SELECT count(*) FROM work_hours_records WHERE jsonb_array_length(hourly_rates) > employee_count) AS extra_rates,
       (SELECT count(*) FROM background_tasks WHERE kind = 'AI_DAILY'
        AND (jsonb_typeof(request) <> 'string' OR length(request#>>'{}') <> 10)) AS invalid_daily_key,
       (SELECT count(*) FROM catalog_pending_items
        WHERE jsonb_path_exists(record_key, 'strict $.** ? (@.type() == "number")')) AS pending_numeric_keys,
       (SELECT count(*) FROM manyibao_business_cache
        WHERE jsonb_path_exists(cache_key, 'strict $.** ? (@.type() == "number")')) AS cache_numeric_keys;

-- 结构快照包含视图和 Flyway 历史。比较业务对象时须单独排除历史表。
SELECT table_name, column_name, data_type, character_maximum_length,
       numeric_precision, numeric_scale, is_nullable, column_default, is_identity,
       is_generated, datetime_precision, collation_name
FROM information_schema.columns
WHERE table_schema='public'
ORDER BY 1,ordinal_position;

SELECT c.relname,t.contype,pg_get_constraintdef(t.oid),t.convalidated
FROM pg_constraint t
JOIN pg_class c on t.conrelid=c.oid
WHERE c.relnamespace='public'::regnamespace and t.contype in ('p','u','c','f')
ORDER BY 1,2,3;

SELECT tablename,indexname,indexdef
FROM pg_indexes
WHERE schemaname='public'
ORDER BY 1,2;

SELECT event_object_table,trigger_name,event_manipulation,action_timing
FROM information_schema.triggers
WHERE event_object_schema='public'
ORDER BY 1,2,3;

SELECT table_name,table_type
FROM information_schema.tables
WHERE table_schema='public'
ORDER BY 1;

SELECT count(*) AS applied, sum(CASE WHEN success THEN 0 ELSE 1 END) AS failures
FROM flyway_schema_history;

-- 补充来源完整性、工时异常、销售行数和待办版本核对。
SELECT (SELECT count(*) FROM catalog_materials WHERE nullif(btrim(standard_unit),'') IS NULL) AS missing_unit,
       (SELECT count(*) FROM inventory_ledgers WHERE document_id IS NULL OR inventory_date IS NULL
        OR source_remote_id IS NULL) AS missing_source,
       (SELECT count(*) FROM work_hours_records WHERE night_hours > total_hours
        OR triple_hours > total_hours) AS review_hours,
       (SELECT sum(line_count) FROM sales_records) AS sales_lines,
       (SELECT count(*) FROM catalog_pending_items WHERE action = 'update') AS rebase_count;

SELECT count(*) AS invalid_indexes FROM pg_index i
JOIN pg_class c ON c.oid = i.indrelid
WHERE c.relnamespace = 'public'::regnamespace AND NOT i.indisvalid;

-- 两端相同的定点数和空值探针，独立于当前业务数据。不能替代应用接口对账。
SELECT CAST(10 AS DECIMAL(20, 8)) * CAST(0.125 AS DECIMAL(20, 8)) AS sales_usage,
       CAST(3 AS DECIMAL(20, 8)) * CAST(2.5 AS DECIMAL(20, 8)) AS delivery_units,
       CAST(0.125 AS DECIMAL(20, 8)) * CAST(2.12345678 AS DECIMAL(28, 8)) AS scrap_value,
       CAST(4.50 AS DECIMAL(16, 2)) * CAST(15.25 AS DECIMAL(12, 2)) AS base_pay,
       CAST(NULL AS DECIMAL(28, 8)) * 5 IS NULL AS unknown_price_preserved,
       14 - (10 + CAST(7.25 AS DECIMAL(20, 8)) - 2) AS inventory_difference;

ROLLBACK;
