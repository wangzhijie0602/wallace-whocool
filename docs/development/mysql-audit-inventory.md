# 开发库结构清单 · PostgreSQL V81 与 MySQL V13

2026-12-22 实库快照，参见[兼容性审计](mysql-compatibility-audit.md)。表名按小写匹配，两张 Spring Session 表在 MySQL DDL 中为大写。下表的斜线左侧为 PostgreSQL，右侧为 MySQL。排除各自的 Flyway 历史表，表行数为精确计数，不能相加当作迁移记录数。

## 表、主键、数据行与 CHECK 数

| 表 | 列数 | 行数 | CHECK | 主键列，按声明顺序 |
| --- | --- | --- | --- | --- |
| `ai_business_actions` | 16 / 16 | 0 / 0 | 3 / 3 | `id` |
| `ai_call_usage` | 10 / 10 | 6 / 0 | 4 / 4 | `id` |
| `ai_conversations` | 12 / 13 | 4 / 0 | 3 / 3 | `id` |
| `ai_daily_calls` | 3 / 3 | 1 / 0 | 1 / 1 | `owner_id,usage_day` |
| `ai_messages` | 6 / 6 | 5 / 0 | 2 / 2 | `id` |
| `ai_operating_alerts` | 11 / 11 | 0 / 0 | 3 / 3 | `id` |
| `ai_settings` | 7 / 7 | 0 / 0 | 7 / 7 | `id` |
| `ai_store_documents` | 9 / 9 | 0 / 0 | 2 / 2 | `id` |
| `app_permissions` | 3 / 3 | 22 / 22 | 0 / 0 | `id` |
| `app_role_delegations` | 2 / 3 | 2 / 0 | 1 / 1 | `administrator_role_id,assignable_role_id` |
| `app_role_permissions` | 2 / 2 | 17 / 15 | 0 / 0 | `role_id,permission_id` |
| `app_roles` | 3 / 3 | 4 / 3 | 0 / 0 | `id` |
| `app_user_permissions` | 2 / 2 | 0 / 0 | 0 / 0 | `user_id,permission_id` |
| `app_user_roles` | 2 / 2 | 1 / 0 | 0 / 0 | `user_id,role_id` |
| `app_users` | 7 / 7 | 1 / 0 | 2 / 1 | `id` |
| `application_locks` | 0 / 1 | — / 2 | 0 / 0 | `lock_name` |
| `background_tasks` | 18 / 19 | 5 / 0 | 1 / 1 | `id` |
| `catalog_delivery_options` | 8 / 9 | 162 / 0 | 2 / 2 | `id` |
| `catalog_delivery_supplier_aliases` | 2 / 2 | 139 / 0 | 0 / 0 | `manyibao_material_id` |
| `catalog_delivery_suppliers` | 5 / 6 | 133 / 0 | 2 / 2 | `delivery_code` |
| `catalog_material_match_confirmations` | 14 / 14 | 0 / 0 | 1 / 1 | `id` |
| `catalog_materials` | 6 / 7 | 272 / 0 | 3 / 3 | `code` |
| `catalog_pending_items` | 10 / 12 | 129 / 0 | 6 / 6 | `id` |
| `catalog_products` | 3 / 4 | 329 / 0 | 3 / 3 | `code` |
| `catalog_recipe_lines` | 4 / 5 | 432 / 0 | 1 / 1 | `id` |
| `catalog_supplier_materials` | 5 / 6 | 162 / 0 | 0 / 0 | `manyibao_material_id` |
| `daily_sales_cache` | 4 / 4 | 10 / 0 | 1 / 1 | `account_id,owner_id,sales_date` |
| `demand_documents` | 15 / 15 | 601 / 0 | 2 / 4 | `account_id,remote_id` |
| `demand_records` | 11 / 12 | 4 / 0 | 0 / 0 | `id` |
| `inventory_documents` | 14 / 14 | 23 / 0 | 1 / 3 | `id` |
| `inventory_ledgers` | 16 / 16 | 7 / 0 | 1 / 3 | `id` |
| `manyibao_account_proxies` | 6 / 6 | 2 / 0 | 2 / 2 | `account_id` |
| `manyibao_accounts` | 9 / 9 | 2 / 0 | 2 / 2 | `id` |
| `manyibao_business_cache` | 6 / 7 | 10 / 0 | 0 / 1 | 源 `kind,upstream_user_id,store_id,cache_key`，目标用唯一索引 |
| `marinade_sales_records` | 10 / 10 | 3 / 0 | 5 / 6 | `id` |
| `sales_records` | 10 / 10 | 9 / 0 | 5 / 5 | `id` |
| `scrap_catalogs` | 4 / 4 | 1 / 0 | 0 / 1 | `account_id` |
| `scrap_documents` | 13 / 13 | 83 / 0 | 2 / 3 | `account_id,remote_id` |
| `scrap_records` | 11 / 11 | 0 / 0 | 0 / 0 | `id` |
| `spring_session` | 7 / 7 | 8 / 0 | 0 / 0 | `primary_id` |
| `spring_session_attributes` | 3 / 3 | 15 / 0 | 0 / 0 | `session_primary_id,attribute_name` |
| `staff_schedules` | 13 / 13 | 1 / 0 | 8 / 9 | `id` |
| `work_hours_records` | 21 / 21 | 1 / 0 | 15 / 16 | `id` |

## 目标收窄的无界文本列

| 源表 | 目标列及字符上限 | 源库最大字符数，— 表示没有非空值 |
| --- | --- | --- |
| `ai_business_actions` | `module VARCHAR(32)` | — |
| `ai_business_actions` | `operation VARCHAR(32)` | — |
| `ai_business_actions` | `state VARCHAR(32)` | — |
| `ai_call_usage` | `model VARCHAR(256)` | 15 |
| `ai_operating_alerts` | `direction VARCHAR(32)` | — |
| `ai_operating_alerts` | `item_key VARCHAR(512)` | — |
| `ai_operating_alerts` | `module VARCHAR(32)` | — |
| `ai_operating_alerts` | `state VARCHAR(32)` | — |
| `background_tasks` | `result_ref VARCHAR(256)` | — |
| `catalog_delivery_options` | `delivery_code VARCHAR(191)` | 6 |
| `catalog_delivery_options` | `delivery_unit VARCHAR(191)` | 1 |
| `catalog_delivery_options` | `material_code VARCHAR(191)` | 6 |
| `catalog_delivery_supplier_aliases` | `delivery_code VARCHAR(191)` | 6 |
| `catalog_delivery_supplier_aliases` | `manyibao_material_id VARCHAR(191)` | 5 |
| `catalog_delivery_suppliers` | `delivery_code VARCHAR(191)` | 6 |
| `catalog_delivery_suppliers` | `material_name VARCHAR(512)` | 18 |
| `catalog_material_match_confirmations` | `delivery_code VARCHAR(191)` | — |
| `catalog_material_match_confirmations` | `delivery_unit VARCHAR(191)` | — |
| `catalog_material_match_confirmations` | `material_code VARCHAR(191)` | — |
| `catalog_material_match_confirmations` | `material_name VARCHAR(512)` | — |
| `catalog_materials` | `code VARCHAR(191)` | 7 |
| `catalog_materials` | `name VARCHAR(512)` | 18 |
| `catalog_pending_items` | `action VARCHAR(16)` | 6 |
| `catalog_pending_items` | `target_table VARCHAR(100)` | 26 |
| `catalog_products` | `code VARCHAR(191)` | 10 |
| `catalog_products` | `name VARCHAR(512)` | 19 |
| `catalog_recipe_lines` | `material_code VARCHAR(191)` | 6 |
| `catalog_recipe_lines` | `product_code VARCHAR(191)` | 10 |
| `catalog_supplier_materials` | `manyibao_material_id VARCHAR(191)` | 5 |
| `catalog_supplier_materials` | `material_name VARCHAR(512)` | 19 |
| `manyibao_business_cache` | `kind VARCHAR(32)` | 9 |
| `manyibao_business_cache` | `store_id VARCHAR(191)` | 5 |
| `manyibao_business_cache` | `upstream_user_id VARCHAR(191)` | 5 |

## 外键对照

按子表、子列顺序、父表、父列顺序、删除和更新动作逐项匹配。两端相同。省略的动作按 NO ACTION 归一化。

| 子表和列 | 父表和列 | 删除 | 更新 |
| --- | --- | --- | --- |
| `ai_business_actions(account_id,owner_id)` | `manyibao_accounts(id,owner_id)` | CASCADE | NO ACTION |
| `ai_call_usage(owner_id,usage_day)` | `ai_daily_calls(owner_id,usage_day)` | NO ACTION | NO ACTION |
| `ai_conversations(account_id,owner_id)` | `manyibao_accounts(id,owner_id)` | CASCADE | NO ACTION |
| `ai_conversations(demand_id)` | `demand_records(id)` | CASCADE | NO ACTION |
| `ai_conversations(ledger_id)` | `inventory_ledgers(id)` | CASCADE | NO ACTION |
| `ai_conversations(marinade_id)` | `marinade_sales_records(id)` | CASCADE | NO ACTION |
| `ai_conversations(sales_id)` | `sales_records(id)` | CASCADE | NO ACTION |
| `ai_conversations(scrap_id)` | `scrap_records(id)` | CASCADE | NO ACTION |
| `ai_messages(conversation_id)` | `ai_conversations(id)` | CASCADE | NO ACTION |
| `ai_operating_alerts(account_id,owner_id)` | `manyibao_accounts(id,owner_id)` | CASCADE | NO ACTION |
| `ai_store_documents(account_id,owner_id)` | `manyibao_accounts(id,owner_id)` | CASCADE | NO ACTION |
| `app_role_delegations(administrator_role_id)` | `app_roles(id)` | CASCADE | NO ACTION |
| `app_role_delegations(assignable_role_id)` | `app_roles(id)` | CASCADE | NO ACTION |
| `app_role_permissions(permission_id)` | `app_permissions(id)` | NO ACTION | NO ACTION |
| `app_role_permissions(role_id)` | `app_roles(id)` | CASCADE | NO ACTION |
| `app_user_permissions(permission_id)` | `app_permissions(id)` | NO ACTION | NO ACTION |
| `app_user_permissions(user_id)` | `app_users(id)` | CASCADE | NO ACTION |
| `app_user_roles(role_id)` | `app_roles(id)` | NO ACTION | NO ACTION |
| `app_user_roles(user_id)` | `app_users(id)` | CASCADE | NO ACTION |
| `app_users(created_by_user_id)` | `app_users(id)` | SET NULL | NO ACTION |
| `background_tasks(account_id,owner_id)` | `manyibao_accounts(id,owner_id)` | CASCADE | NO ACTION |
| `background_tasks(ledger_id)` | `inventory_ledgers(id)` | SET NULL | NO ACTION |
| `catalog_delivery_options(material_code)` | `catalog_materials(code)` | NO ACTION | NO ACTION |
| `catalog_delivery_supplier_aliases(delivery_code)` | `catalog_delivery_suppliers(delivery_code)` | NO ACTION | CASCADE |
| `catalog_recipe_lines(material_code)` | `catalog_materials(code)` | NO ACTION | NO ACTION |
| `catalog_recipe_lines(product_code)` | `catalog_products(code)` | NO ACTION | NO ACTION |
| `daily_sales_cache(account_id,owner_id)` | `manyibao_accounts(id,owner_id)` | CASCADE | NO ACTION |
| `demand_documents(account_id,owner_id)` | `manyibao_accounts(id,owner_id)` | CASCADE | NO ACTION |
| `demand_records(account_id,owner_id)` | `manyibao_accounts(id,owner_id)` | CASCADE | NO ACTION |
| `inventory_documents(account_id,owner_id)` | `manyibao_accounts(id,owner_id)` | CASCADE | NO ACTION |
| `inventory_ledgers(document_id,owner_id,account_id)` | `inventory_documents(id,owner_id,account_id)` | CASCADE | NO ACTION |
| `manyibao_account_proxies(account_id)` | `manyibao_accounts(id)` | CASCADE | NO ACTION |
| `manyibao_accounts(owner_id)` | `app_users(id)` | CASCADE | NO ACTION |
| `marinade_sales_records(account_id,owner_id)` | `manyibao_accounts(id,owner_id)` | CASCADE | NO ACTION |
| `sales_records(account_id,owner_id)` | `manyibao_accounts(id,owner_id)` | CASCADE | NO ACTION |
| `scrap_catalogs(account_id,owner_id)` | `manyibao_accounts(id,owner_id)` | CASCADE | NO ACTION |
| `scrap_documents(account_id,owner_id)` | `manyibao_accounts(id,owner_id)` | CASCADE | NO ACTION |
| `scrap_records(account_id,owner_id)` | `manyibao_accounts(id,owner_id)` | CASCADE | NO ACTION |
| `spring_session_attributes(session_primary_id)` | `spring_session(primary_id)` | CASCADE | NO ACTION |
| `staff_schedules(owner_id)` | `app_users(id)` | CASCADE | NO ACTION |
| `work_hours_records(owner_id)` | `app_users(id)` | CASCADE | NO ACTION |

## 非主键索引清单

含 V81 的 61 条和 V13 的 86 条，保留索引列顺序、过滤条件及降序标记。U 表示唯一。主键索引见首表。两端表达式写法不同，不按名称判断等价。

### `ai_business_actions`

| 库 | 唯一 | 名称 | 列或表达式 |
| --- | --- | --- | --- |
| PG | — | `ai_business_actions_history` | `(owner_id, account_id, created_at DESC, id)` |
| MySQL | — | `account_id` | `account_id,owner_id` |
| MySQL | — | `ai_business_actions_history` | `owner_id,account_id,created_at DESC,id` |

### `ai_call_usage`

| 库 | 唯一 | 名称 | 列或表达式 |
| --- | --- | --- | --- |
| PG | — | `ai_call_usage_daily_idx` | `(owner_id, usage_day, account_id, model)` |
| PG | — | `ai_call_usage_running_idx` | `(started_at) WHERE ((outcome)::text = 'RUNNING'::text)` |
| MySQL | — | `ai_call_usage_daily_idx` | `owner_id,usage_day,account_id,model` |
| MySQL | — | `ai_call_usage_running_idx` | `outcome,started_at` |

### `ai_conversations`

| 库 | 唯一 | 名称 | 列或表达式 |
| --- | --- | --- | --- |
| PG | — | `ai_conversations_demand_idx` | `(demand_id) WHERE (demand_id IS NOT NULL)` |
| PG | — | `ai_conversations_expiry_idx` | `(updated_at)` |
| PG | — | `ai_conversations_ledger_idx` | `(ledger_id) WHERE (ledger_id IS NOT NULL)` |
| PG | — | `ai_conversations_marinade_idx` | `(marinade_id) WHERE (marinade_id IS NOT NULL)` |
| PG | — | `ai_conversations_sales_idx` | `(sales_id) WHERE (sales_id IS NOT NULL)` |
| PG | — | `ai_conversations_scope_idx` | `(owner_id, account_id, module, updated_at DESC, id DESC)` |
| PG | — | `ai_conversations_scrap_idx` | `(scrap_id) WHERE (scrap_id IS NOT NULL)` |
| MySQL | — | `account_id` | `account_id,owner_id` |
| MySQL | — | `ai_conversations_demand_idx` | `demand_id` |
| MySQL | — | `ai_conversations_expiry_idx` | `updated_at` |
| MySQL | — | `ai_conversations_ledger_idx` | `ledger_id` |
| MySQL | — | `ai_conversations_marinade_idx` | `marinade_id` |
| MySQL | — | `ai_conversations_sales_idx` | `sales_id` |
| MySQL | — | `ai_conversations_scope_idx` | `owner_id,account_id,module,updated_at DESC,id DESC` |
| MySQL | — | `ai_conversations_scrap_idx` | `scrap_id` |

### `ai_messages`

| 库 | 唯一 | 名称 | 列或表达式 |
| --- | --- | --- | --- |
| PG | — | `ai_messages_history_idx` | `(conversation_id, id DESC)` |
| PG | U | `ai_messages_running_idx` | `(conversation_id) WHERE ((status)::text = 'RUNNING'::text)` |
| MySQL | — | `ai_messages_history_idx` | `conversation_id,id DESC` |
| MySQL | — | `idx_ai_messages_recovery` | `status,created_at` |
| MySQL | U | `uk_running_message` | `(case when (status = 'RUNNING') then conversation_id end)` |

### `ai_operating_alerts`

| 库 | 唯一 | 名称 | 列或表达式 |
| --- | --- | --- | --- |
| PG | U | `ai_operating_alerts_owner_id_account_id_module_item_key_key` | `(owner_id, account_id, module, item_key)` |
| MySQL | — | `account_id` | `account_id,owner_id` |
| MySQL | U | `owner_id` | `owner_id,account_id,module,item_key` |

### `ai_store_documents`

| 库 | 唯一 | 名称 | 列或表达式 |
| --- | --- | --- | --- |
| PG | — | `ai_store_documents_scope` | `(owner_id, account_id, updated_at DESC, id)` |
| MySQL | — | `account_id` | `account_id,owner_id` |
| MySQL | — | `ai_store_documents_scope` | `owner_id,account_id,updated_at DESC,id` |

### `app_permissions`

| 库 | 唯一 | 名称 | 列或表达式 |
| --- | --- | --- | --- |
| PG | U | `app_permissions_code_key` | `(code)` |
| MySQL | U | `code` | `code` |

### `app_role_delegations`

| 库 | 唯一 | 名称 | 列或表达式 |
| --- | --- | --- | --- |
| PG | — | `app_role_delegations_assignable_idx` | `(assignable_role_id)` |
| MySQL | — | `app_role_delegations_assignable_idx` | `assignable_role_id` |

### `app_role_permissions`

| 库 | 唯一 | 名称 | 列或表达式 |
| --- | --- | --- | --- |
| PG | — | `app_role_permissions_permission_idx` | `(permission_id)` |
| MySQL | — | `app_role_permissions_permission_idx` | `permission_id` |

### `app_roles`

| 库 | 唯一 | 名称 | 列或表达式 |
| --- | --- | --- | --- |
| PG | U | `app_roles_code_key` | `(code)` |
| PG | U | `app_roles_unique_name` | `(lower((name)::text))` |
| MySQL | U | `code` | `code` |
| MySQL | U | `uk_role_name` | `lower(name)` |

### `app_user_permissions`

| 库 | 唯一 | 名称 | 列或表达式 |
| --- | --- | --- | --- |
| MySQL | — | `permission_id` | `permission_id` |

### `app_user_roles`

| 库 | 唯一 | 名称 | 列或表达式 |
| --- | --- | --- | --- |
| PG | — | `app_user_roles_role_idx` | `(role_id)` |
| PG | U | `app_user_roles_single_super_admin` | `(role_id) WHERE (role_id = 3)` |
| MySQL | — | `app_user_roles_role_idx` | `role_id` |
| MySQL | U | `uk_super_admin` | `(case when (role_id = 3) then role_id end)` |

### `app_users`

| 库 | 唯一 | 名称 | 列或表达式 |
| --- | --- | --- | --- |
| PG | — | `app_users_creator_idx` | `(created_by_user_id, id DESC)` |
| PG | U | `app_users_username_key` | `(username)` |
| MySQL | — | `app_users_creator_idx` | `created_by_user_id,id DESC` |
| MySQL | U | `username` | `username` |

### `background_tasks`

| 库 | 唯一 | 名称 | 列或表达式 |
| --- | --- | --- | --- |
| PG | U | `background_daily_report_idx` | `(owner_id, account_id, request) WHERE ((kind)::text = 'AI_DAILY'::text)` |
| PG | — | `background_tasks_active_idx` | `(account_id, created_at, id) WHERE ((status)::text = ANY ((ARRAY['QUEUED'::character varying, 'RUNNING'::character varying])::text[]))` |
| PG | — | `background_tasks_inbox_idx` | `(owner_id, created_at DESC)` |
| PG | — | `background_tasks_ledger_idx` | `(ledger_id) WHERE (ledger_id IS NOT NULL)` |
| PG | — | `background_tasks_queue_idx` | `(created_at) WHERE ((status)::text = 'QUEUED'::text)` |
| PG | — | `background_tasks_result_ref_idx` | `(owner_id, account_id, kind, result_ref, finished_at DESC) WHERE (((status)::text = 'SUCCEEDED'::text) AND (result_ref IS NOT NULL))` |
| PG | U | `background_tasks_running_idx` | `(account_id) WHERE ((status)::text = 'RUNNING'::text)` |
| MySQL | — | `account_id` | `account_id,owner_id` |
| MySQL | — | `background_tasks_active_idx` | `account_id,status,created_at,id` |
| MySQL | — | `background_tasks_inbox_idx` | `owner_id,created_at DESC` |
| MySQL | — | `background_tasks_ledger_idx` | `ledger_id` |
| MySQL | — | `background_tasks_queue_idx` | `status,created_at,id` |
| MySQL | — | `background_tasks_result_ref_idx` | `owner_id,account_id,kind,result_ref,finished_at DESC` |
| MySQL | — | `idx_task_execution_token` | `execution_token` |
| MySQL | — | `idx_task_finished` | `finished_at` |
| MySQL | — | `idx_task_lease` | `status,lease_until,id` |
| MySQL | U | `uk_daily_report` | `owner_id,account_id,daily_key` |
| MySQL | U | `uk_running_account` | `(case when (status = 'RUNNING') then account_id end)` |

### `catalog_delivery_options`

| 库 | 唯一 | 名称 | 列或表达式 |
| --- | --- | --- | --- |
| PG | — | `catalog_delivery_code_idx` | `(delivery_code)` |
| PG | U | `catalog_delivery_code_unit_unique` | `(delivery_code, delivery_unit) NULLS NOT DISTINCT` |
| PG | — | `catalog_delivery_material_idx` | `(material_code)` |
| MySQL | — | `catalog_delivery_code_idx` | `delivery_code` |
| MySQL | — | `catalog_delivery_material_idx` | `material_code` |
| MySQL | U | `uk_delivery_unit` | `delivery_code,(delivery_unit is null),coalesce(delivery_unit,'')` |

### `catalog_delivery_supplier_aliases`

| 库 | 唯一 | 名称 | 列或表达式 |
| --- | --- | --- | --- |
| MySQL | — | `delivery_code` | `delivery_code` |

### `catalog_material_match_confirmations`

| 库 | 唯一 | 名称 | 列或表达式 |
| --- | --- | --- | --- |
| PG | U | `catalog_material_match_confirmations_pending_id_key` | `(pending_id)` |
| MySQL | U | `pending_id` | `pending_id` |

### `catalog_materials`

| 库 | 唯一 | 名称 | 列或表达式 |
| --- | --- | --- | --- |
| PG | — | `catalog_materials_name_idx` | `(name)` |
| MySQL | — | `catalog_materials_name_idx` | `name` |

### `catalog_pending_items`

| 库 | 唯一 | 名称 | 列或表达式 |
| --- | --- | --- | --- |
| PG | U | `catalog_pending_items_target_table_record_key_key` | `(target_table, record_key)` |
| PG | — | `catalog_pending_type_idx` | `(target_table, created_at DESC, id DESC)` |
| MySQL | — | `catalog_pending_type_idx` | `target_table,created_at DESC,id DESC` |
| MySQL | U | `uk_pending` | `target_table,record_digest` |

### `catalog_products`

| 库 | 唯一 | 名称 | 列或表达式 |
| --- | --- | --- | --- |
| PG | — | `catalog_products_name_idx` | `(name)` |
| MySQL | — | `catalog_products_name_idx` | `name` |

### `catalog_recipe_lines`

| 库 | 唯一 | 名称 | 列或表达式 |
| --- | --- | --- | --- |
| PG | — | `catalog_recipe_material_idx` | `(material_code)` |
| PG | — | `catalog_recipe_product_idx` | `(product_code)` |
| MySQL | — | `catalog_recipe_material_idx` | `material_code` |
| MySQL | — | `catalog_recipe_product_idx` | `product_code` |

### `catalog_supplier_materials`

| 库 | 唯一 | 名称 | 列或表达式 |
| --- | --- | --- | --- |
| PG | — | `catalog_supplier_materials_name_idx` | `(material_name)` |
| MySQL | — | `catalog_supplier_materials_name_idx` | `material_name` |

### `demand_documents`

| 库 | 唯一 | 名称 | 列或表达式 |
| --- | --- | --- | --- |
| PG | — | `demand_documents_scope_order_idx` | `(owner_id, account_id, up_bill_no)` |
| MySQL | — | `account_id` | `account_id,owner_id` |
| MySQL | — | `demand_documents_scope_order_idx` | `owner_id,account_id,up_bill_no` |

### `demand_records`

| 库 | 唯一 | 名称 | 列或表达式 |
| --- | --- | --- | --- |
| PG | — | `demand_records_period_idx` | `(owner_id, account_id, end_date DESC, saved_at DESC, id DESC)` |
| PG | — | `demand_records_scope_idx` | `(owner_id, account_id, id DESC)` |
| MySQL | — | `account_id` | `account_id,owner_id` |
| MySQL | — | `demand_records_baseline_idx` | `owner_id,account_id,period_days,end_date DESC,saved_at DESC,id DESC` |
| MySQL | — | `demand_records_period_idx` | `owner_id,account_id,end_date DESC,saved_at DESC,id DESC` |
| MySQL | — | `demand_records_scope_idx` | `owner_id,account_id,id DESC` |

### `inventory_documents`

| 库 | 唯一 | 名称 | 列或表达式 |
| --- | --- | --- | --- |
| PG | U | `inventory_document_scope_unique` | `(id, owner_id, account_id)` |
| PG | — | `inventory_documents_account_date_idx` | `(owner_id, account_id, busi_date DESC, id DESC)` |
| PG | U | `inventory_remote_account_unique` | `(account_id, remote_id)` |
| MySQL | U | `account_id` | `account_id,remote_id` |
| MySQL | — | `account_id_2` | `account_id,owner_id` |
| MySQL | U | `id` | `id,owner_id,account_id` |
| MySQL | — | `idx_inventory_latest_store` | `owner_id,account_id,fetched_at DESC,id DESC` |
| MySQL | — | `inventory_documents_account_date_idx` | `owner_id,account_id,busi_date DESC,id DESC` |

### `inventory_ledgers`

| 库 | 唯一 | 名称 | 列或表达式 |
| --- | --- | --- | --- |
| PG | — | `inventory_ledgers_account_idx` | `(owner_id, account_id, created_at DESC)` |
| MySQL | — | `document_id` | `document_id,owner_id,account_id` |
| MySQL | — | `idx_ledger_month` | `owner_id,account_id,source_store_id,inventory_date DESC,updated_at DESC,id DESC` |
| MySQL | — | `idx_ledger_page` | `owner_id,account_id,updated_at DESC,id` |
| MySQL | — | `inventory_ledgers_account_idx` | `owner_id,account_id,created_at DESC` |

### `manyibao_accounts`

| 库 | 唯一 | 名称 | 列或表达式 |
| --- | --- | --- | --- |
| PG | U | `manyibao_accounts_id_owner_unique` | `(id, owner_id)` |
| PG | — | `manyibao_accounts_owner_id_idx` | `(owner_id, id DESC)` |
| PG | U | `manyibao_accounts_owner_username_unique` | `(owner_id, username)` |
| MySQL | U | `id` | `id,owner_id` |
| MySQL | — | `manyibao_accounts_owner_id_idx` | `owner_id,id DESC` |
| MySQL | U | `owner_id` | `owner_id,username` |

### `manyibao_business_cache`

| 库 | 唯一 | 名称 | 列或表达式 |
| --- | --- | --- | --- |
| MySQL | U | `uk_cache` | `kind,upstream_user_id,store_id,cache_digest` |

### `marinade_sales_records`

| 库 | 唯一 | 名称 | 列或表达式 |
| --- | --- | --- | --- |
| PG | — | `marinade_sales_records_account_saved` | `(account_id, owner_id, saved_at DESC, id DESC)` |
| MySQL | — | `marinade_sales_records_account_saved` | `account_id,owner_id,saved_at DESC,id DESC` |

### `sales_records`

| 库 | 唯一 | 名称 | 列或表达式 |
| --- | --- | --- | --- |
| PG | — | `sales_records_account_date_idx` | `(owner_id, account_id, fetched_at DESC, id DESC)` |
| PG | — | `sales_records_period_idx` | `(owner_id, account_id, end_date, start_date)` |
| MySQL | — | `account_id` | `account_id,owner_id` |
| MySQL | — | `sales_records_account_date_idx` | `owner_id,account_id,fetched_at DESC,id DESC` |
| MySQL | — | `sales_records_latest_period_idx` | `owner_id,account_id,end_date,start_date,fetched_at DESC,id DESC` |

### `scrap_catalogs`

| 库 | 唯一 | 名称 | 列或表达式 |
| --- | --- | --- | --- |
| MySQL | — | `account_id` | `account_id,owner_id` |

### `scrap_documents`

| 库 | 唯一 | 名称 | 列或表达式 |
| --- | --- | --- | --- |
| PG | — | `scrap_documents_scope_idx` | `(owner_id, account_id, bill_date)` |
| MySQL | — | `account_id` | `account_id,owner_id` |
| MySQL | — | `scrap_documents_scope_idx` | `owner_id,account_id,bill_date` |

### `scrap_records`

| 库 | 唯一 | 名称 | 列或表达式 |
| --- | --- | --- | --- |
| PG | — | `scrap_records_scope_idx` | `(owner_id, account_id, id DESC)` |
| MySQL | — | `account_id` | `account_id,owner_id` |
| MySQL | — | `scrap_records_period_idx` | `owner_id,account_id,start_date,end_date,saved_at DESC,id DESC` |
| MySQL | — | `scrap_records_scope_idx` | `owner_id,account_id,id DESC` |

### `spring_session`

| 库 | 唯一 | 名称 | 列或表达式 |
| --- | --- | --- | --- |
| PG | U | `spring_session_ix1` | `(session_id)` |
| PG | — | `spring_session_ix2` | `(expiry_time)` |
| PG | — | `spring_session_ix3` | `(principal_name)` |
| MySQL | U | `spring_session_ix1` | `session_id` |
| MySQL | — | `spring_session_ix2` | `expiry_time` |
| MySQL | — | `spring_session_ix3` | `principal_name` |

### `staff_schedules`

| 库 | 唯一 | 名称 | 列或表达式 |
| --- | --- | --- | --- |
| PG | — | `staff_schedules_owner_updated_idx` | `(owner_id, updated_at DESC, id DESC)` |
| MySQL | — | `staff_schedules_owner_updated_idx` | `owner_id,updated_at DESC,id DESC` |

### `work_hours_records`

| 库 | 唯一 | 名称 | 列或表达式 |
| --- | --- | --- | --- |
| PG | — | `work_hours_owner_updated_idx` | `(owner_id, updated_at DESC, id DESC)` |
| MySQL | — | `work_hours_owner_updated_idx` | `owner_id,updated_at DESC,id DESC` |
