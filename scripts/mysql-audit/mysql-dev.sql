-- 只读开发库预检，仅限 wallace-whocool-dev。请在无未提交事务的独立连接执行，遇错立即停止。

USE `wallace-whocool-dev`;

SET TRANSACTION ISOLATION LEVEL REPEATABLE READ;

START TRANSACTION READ ONLY;

SELECT version, success FROM flyway_schema_history ORDER BY installed_rank DESC LIMIT 1;

-- 逐表计数，排除 Flyway 历史和视图。
SELECT 'ai_business_actions' AS table_name, count(*) AS total FROM `ai_business_actions`
UNION ALL
SELECT 'ai_call_usage' AS table_name, count(*) AS total FROM `ai_call_usage`
UNION ALL
SELECT 'ai_conversations' AS table_name, count(*) AS total FROM `ai_conversations`
UNION ALL
SELECT 'ai_daily_calls' AS table_name, count(*) AS total FROM `ai_daily_calls`
UNION ALL
SELECT 'ai_messages' AS table_name, count(*) AS total FROM `ai_messages`
UNION ALL
SELECT 'ai_operating_alerts' AS table_name, count(*) AS total FROM `ai_operating_alerts`
UNION ALL
SELECT 'ai_settings' AS table_name, count(*) AS total FROM `ai_settings`
UNION ALL
SELECT 'ai_store_documents' AS table_name, count(*) AS total FROM `ai_store_documents`
UNION ALL
SELECT 'app_permissions' AS table_name, count(*) AS total FROM `app_permissions`
UNION ALL
SELECT 'app_role_delegations' AS table_name, count(*) AS total FROM `app_role_delegations`
UNION ALL
SELECT 'app_role_permissions' AS table_name, count(*) AS total FROM `app_role_permissions`
UNION ALL
SELECT 'app_roles' AS table_name, count(*) AS total FROM `app_roles`
UNION ALL
SELECT 'app_user_permissions' AS table_name, count(*) AS total FROM `app_user_permissions`
UNION ALL
SELECT 'app_user_roles' AS table_name, count(*) AS total FROM `app_user_roles`
UNION ALL
SELECT 'app_users' AS table_name, count(*) AS total FROM `app_users`
UNION ALL
SELECT 'application_locks' AS table_name, count(*) AS total FROM `application_locks`
UNION ALL
SELECT 'background_tasks' AS table_name, count(*) AS total FROM `background_tasks`
UNION ALL
SELECT 'catalog_delivery_options' AS table_name, count(*) AS total FROM `catalog_delivery_options`
UNION ALL
SELECT 'catalog_delivery_supplier_aliases' AS table_name, count(*) AS total FROM `catalog_delivery_supplier_aliases`
UNION ALL
SELECT 'catalog_delivery_suppliers' AS table_name, count(*) AS total FROM `catalog_delivery_suppliers`
UNION ALL
SELECT 'catalog_material_match_confirmations' AS table_name, count(*) AS total FROM `catalog_material_match_confirmations`
UNION ALL
SELECT 'catalog_materials' AS table_name, count(*) AS total FROM `catalog_materials`
UNION ALL
SELECT 'catalog_pending_items' AS table_name, count(*) AS total FROM `catalog_pending_items`
UNION ALL
SELECT 'catalog_products' AS table_name, count(*) AS total FROM `catalog_products`
UNION ALL
SELECT 'catalog_recipe_lines' AS table_name, count(*) AS total FROM `catalog_recipe_lines`
UNION ALL
SELECT 'catalog_supplier_materials' AS table_name, count(*) AS total FROM `catalog_supplier_materials`
UNION ALL
SELECT 'daily_sales_cache' AS table_name, count(*) AS total FROM `daily_sales_cache`
UNION ALL
SELECT 'demand_documents' AS table_name, count(*) AS total FROM `demand_documents`
UNION ALL
SELECT 'demand_records' AS table_name, count(*) AS total FROM `demand_records`
UNION ALL
SELECT 'inventory_documents' AS table_name, count(*) AS total FROM `inventory_documents`
UNION ALL
SELECT 'inventory_ledgers' AS table_name, count(*) AS total FROM `inventory_ledgers`
UNION ALL
SELECT 'manyibao_account_proxies' AS table_name, count(*) AS total FROM `manyibao_account_proxies`
UNION ALL
SELECT 'manyibao_accounts' AS table_name, count(*) AS total FROM `manyibao_accounts`
UNION ALL
SELECT 'manyibao_business_cache' AS table_name, count(*) AS total FROM `manyibao_business_cache`
UNION ALL
SELECT 'marinade_sales_records' AS table_name, count(*) AS total FROM `marinade_sales_records`
UNION ALL
SELECT 'sales_records' AS table_name, count(*) AS total FROM `sales_records`
UNION ALL
SELECT 'scrap_catalogs' AS table_name, count(*) AS total FROM `scrap_catalogs`
UNION ALL
SELECT 'scrap_documents' AS table_name, count(*) AS total FROM `scrap_documents`
UNION ALL
SELECT 'scrap_records' AS table_name, count(*) AS total FROM `scrap_records`
UNION ALL
SELECT 'spring_session' AS table_name, count(*) AS total FROM `SPRING_SESSION`
UNION ALL
SELECT 'spring_session_attributes' AS table_name, count(*) AS total FROM `SPRING_SESSION_ATTRIBUTES`
UNION ALL
SELECT 'staff_schedules' AS table_name, count(*) AS total FROM `staff_schedules`
UNION ALL
SELECT 'work_hours_records' AS table_name, count(*) AS total FROM `work_hours_records`;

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

-- 仅验证表示语义，不写入样本。JSON 数值相等并不保证序列化后的文本相同。
SELECT JSON_OBJECT('a',1) = JSON_OBJECT('a',1.0) AS numbers_equal,
       CAST(JSON_OBJECT('a',1) AS CHAR) = CAST(JSON_OBJECT('a',1.0) AS CHAR) AS same_number_text,
       CAST(JSON_OBJECT('a','x','b','y') AS CHAR) = CAST(JSON_OBJECT('b','y','a','x') AS CHAR) AS same_key_order,
       JSON_UNQUOTE(JSON_EXTRACT('{"q":123456789012.12345678}', '$.q')) AS json_decimal,
       _utf8mb4'A' COLLATE utf8mb4_0900_bin = _utf8mb4'a' AS case_equal,
       _utf8mb4'x ' COLLATE utf8mb4_0900_bin = _utf8mb4'x' AS trailing_space_equal;

SELECT @@sql_mode, @@lower_case_table_names, @@max_allowed_packet, @@session.time_zone, @@session.group_concat_max_len;

SELECT table_name, engine, table_collation, auto_increment
FROM information_schema.tables
WHERE table_schema = DATABASE() AND table_type = 'BASE TABLE' AND table_name <> 'flyway_schema_history'
ORDER BY table_name;

-- 结构快照包含视图和 Flyway 历史。比较业务对象时须单独排除历史表。
SELECT lower(table_name),lower(column_name), data_type, character_maximum_length,
       numeric_precision, numeric_scale, is_nullable, column_default, extra,
       generation_expression, datetime_precision, collation_name
FROM information_schema.columns
WHERE table_schema=database()
ORDER BY 1,ordinal_position;

SELECT lower(c.table_name),c.constraint_type,c.constraint_name,coalesce(k.check_clause,''),c.enforced
FROM information_schema.table_constraints c
LEFT JOIN information_schema.check_constraints k on k.constraint_schema=c.constraint_schema and k.constraint_name=c.constraint_name and c.constraint_type='CHECK'
WHERE c.table_schema=database()
ORDER BY 1,2,3;

SELECT lower(k.table_name) AS child_table,
       group_concat(lower(k.column_name) ORDER BY k.ordinal_position) AS child_columns,
       lower(k.referenced_table_name) AS parent_table,
       group_concat(lower(k.referenced_column_name) ORDER BY k.ordinal_position) AS parent_columns,
       r.delete_rule, r.update_rule
FROM information_schema.key_column_usage k
JOIN information_schema.referential_constraints r on r.constraint_schema=k.constraint_schema and r.constraint_name=k.constraint_name and r.table_name=k.table_name
WHERE k.table_schema=database()
GROUP BY 1,k.constraint_name,3,5,6
ORDER BY 1,2;

SELECT lower(table_name) AS relation_name, index_name, non_unique,
       group_concat(concat(coalesce(lower(column_name), expression),
                    if(collation = 'D', ' DESC', '')) ORDER BY seq_in_index) AS index_keys,
       is_visible
FROM information_schema.statistics
WHERE table_schema=database()
GROUP BY 1,2,3,5
ORDER BY 1,2;

SELECT event_object_table,trigger_name,event_manipulation,action_timing
FROM information_schema.triggers
WHERE event_object_schema=database()
ORDER BY 1,2,3;

SELECT lower(table_name),table_type,table_name,engine,table_collation
FROM information_schema.tables
WHERE table_schema=database()
ORDER BY 1;

SELECT count(*) AS applied, sum(CASE WHEN success THEN 0 ELSE 1 END) AS failures
FROM flyway_schema_history;

SELECT count(*) AS test_objects FROM information_schema.tables
WHERE table_schema = DATABASE() AND table_name REGEXP '^it_[0-9a-f]{16}_';

SELECT (SELECT count(*) FROM app_users WHERE enabled NOT IN (0, 1)) AS invalid_enabled,
       (SELECT count(*) FROM background_tasks WHERE recovered NOT IN (0, 1)) AS invalid_recovered;

-- 两端相同的定点数和空值探针，独立于当前业务数据。不能替代应用接口对账。
SELECT CAST(10 AS DECIMAL(20, 8)) * CAST(0.125 AS DECIMAL(20, 8)) AS sales_usage,
       CAST(3 AS DECIMAL(20, 8)) * CAST(2.5 AS DECIMAL(20, 8)) AS delivery_units,
       CAST(0.125 AS DECIMAL(20, 8)) * CAST(2.12345678 AS DECIMAL(28, 8)) AS scrap_value,
       CAST(4.50 AS DECIMAL(16, 2)) * CAST(15.25 AS DECIMAL(12, 2)) AS base_pay,
       CAST(NULL AS DECIMAL(28, 8)) * 5 IS NULL AS unknown_price_preserved,
       14 - (10 + CAST(7.25 AS DECIMAL(20, 8)) - 2) AS inventory_difference;

ROLLBACK;
