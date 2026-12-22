-- MySQL 空库基线，对应 PostgreSQL V81。业务时间统一按 UTC 写入，标识符比较区分大小写。
-- 仅通过 MySQL 专用 Flyway 路径执行，不复用 PostgreSQL 的版本记录。

CREATE TABLE ai_daily_calls (
    `owner_id` BIGINT NOT NULL,
    `usage_day` DATE NOT NULL,
    `calls` INTEGER NOT NULL,
    PRIMARY KEY (owner_id, usage_day),
    CHECK (calls > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE ai_settings (
    `id` SMALLINT NOT NULL,
    `daily_limit` INTEGER NOT NULL,
    `user_concurrency` INTEGER NOT NULL,
    `instance_concurrency` INTEGER NOT NULL,
    `max_tokens` INTEGER NOT NULL,
    `reset_minute` INTEGER NOT NULL,
    `version` BIGINT NOT NULL,
    PRIMARY KEY (id),
    CHECK (version > 0),
    CHECK (id = 1),
    CHECK (daily_limit > 0),
    CHECK ((user_concurrency >= 1) AND (user_concurrency <= instance_concurrency)),
    CHECK ((instance_concurrency >= 1) AND (instance_concurrency <= 128)),
    CHECK ((max_tokens >= 1) AND (max_tokens <= 8192)),
    CHECK ((reset_minute >= 0) AND (reset_minute <= 1439))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE app_permissions (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `code` VARCHAR(80) NOT NULL,
    `name` VARCHAR(80) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE (code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE app_roles (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `code` VARCHAR(40) NOT NULL,
    `name` VARCHAR(80) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE (code),
    UNIQUE KEY uk_role_name ((LOWER(name)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE app_users (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `username` VARCHAR(254) NOT NULL,
    `password_hash` VARCHAR(512) NOT NULL,
    `enabled` BOOLEAN NOT NULL DEFAULT true,
    `created_at` DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    `credential_version` BIGINT NOT NULL DEFAULT 0,
    `created_by_user_id` BIGINT,
    PRIMARY KEY (id),
    UNIQUE (username),
    KEY app_users_creator_idx (created_by_user_id, id DESC),
    CHECK ((username) = lower(TRIM((username)))),
    FOREIGN KEY (created_by_user_id) REFERENCES app_users(id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE catalog_delivery_suppliers (
    `delivery_code` VARCHAR(191) NOT NULL,
    `material_name` VARCHAR(512) NOT NULL,
    `supplier_name` LONGTEXT,
    `contact_phone` LONGTEXT,
    `storage_condition` LONGTEXT,
    PRIMARY KEY (delivery_code),
    CHECK (TRIM(material_name) <> ''),
    CHECK (TRIM(delivery_code) <> '')
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE catalog_material_match_confirmations (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `pending_id` BIGINT NOT NULL,
    `actor_id` BIGINT NOT NULL,
    `confirmed_at` DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    `delivery_code` VARCHAR(191) NOT NULL,
    `delivery_name` LONGTEXT NOT NULL,
    `specification` LONGTEXT NOT NULL,
    `delivery_unit` VARCHAR(191) NOT NULL,
    `material_code` VARCHAR(191) NOT NULL,
    `material_name` VARCHAR(512) NOT NULL,
    `standard_unit` LONGTEXT NOT NULL,
    `conversion_factor` DECIMAL(50,20) NOT NULL,
    `conversion_unit` LONGTEXT NOT NULL,
    `basis` LONGTEXT NOT NULL,
    PRIMARY KEY (id),
    UNIQUE (pending_id),
    CHECK (conversion_factor > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE catalog_materials (
    `code` VARCHAR(191) NOT NULL,
    `name` VARCHAR(512) NOT NULL,
    `standard_unit` LONGTEXT,
    `unit_price` DECIMAL(28,8),
    `unit_price_date` DATE,
    `unit_price_observed_at` DATETIME(6),
    PRIMARY KEY (code),
    KEY catalog_materials_name_idx (name),
    CHECK ((unit_price > 0) AND (unit_price <= 1000000000000)),
    CHECK (TRIM(name) <> ''),
    CHECK (TRIM(code) <> '')
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE catalog_pending_items (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `target_table` VARCHAR(100) NOT NULL,
    `record_key` JSON NOT NULL,
    `data` JSON NOT NULL,
    `missing_fields` JSON NOT NULL,
    `created_at` DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    `updated_at` DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    `action` VARCHAR(16) NOT NULL DEFAULT 'create',
    `base_version` LONGTEXT,
    `source_json` JSON,
    PRIMARY KEY (id),
    KEY catalog_pending_type_idx (target_table, created_at DESC, id DESC),
    record_digest BINARY(32) GENERATED ALWAYS AS (UNHEX(SHA2(CAST(record_key AS CHAR CHARACTER SET utf8mb4), 256))) STORED,
    UNIQUE KEY uk_pending (target_table, record_digest),
    CHECK (JSON_TYPE(missing_fields) = 'ARRAY'),
    CHECK (TRIM(target_table) <> ''),
    CHECK ((JSON_TYPE(record_key) = 'OBJECT') AND (JSON_LENGTH(record_key) > 0)),
    CHECK (((action = 'create') AND (base_version IS NULL)) OR ((action = 'update') AND (base_version IS NOT NULL) AND (base_version REGEXP '^[0-9]{1,10}$'))),
    CHECK (action IN ('create', 'update')),
    CHECK (JSON_TYPE(data) = 'OBJECT')
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE catalog_products (
    `code` VARCHAR(191) NOT NULL,
    `name` VARCHAR(512) NOT NULL,
    `status` LONGTEXT,
    PRIMARY KEY (code),
    KEY catalog_products_name_idx (name),
    CHECK (TRIM(code) <> ''),
    CHECK (TRIM(name) <> ''),
    CHECK ((status IS NULL) OR (status IN ('_已下架', '_料包', '_无需记录', '_包材', '_礼品')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE catalog_recipe_lines (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `product_code` VARCHAR(191) NOT NULL,
    `material_code` VARCHAR(191) NOT NULL,
    `quantity` DECIMAL(50,20) NOT NULL,
    PRIMARY KEY (id),
    KEY catalog_recipe_product_idx (product_code),
    KEY catalog_recipe_material_idx (material_code),
    CHECK ((quantity >= 0)),
    FOREIGN KEY (material_code) REFERENCES catalog_materials(code),
    FOREIGN KEY (product_code) REFERENCES catalog_products(code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE catalog_supplier_materials (
    `manyibao_material_id` VARCHAR(191) NOT NULL,
    `material_name` VARCHAR(512) NOT NULL,
    `supplier_name` LONGTEXT,
    `contact_phone` LONGTEXT,
    `storage_condition` LONGTEXT,
    PRIMARY KEY (manyibao_material_id),
    KEY catalog_supplier_materials_name_idx (material_name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE manyibao_accounts (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `owner_id` BIGINT NOT NULL,
    `username` VARCHAR(256) NOT NULL,
    `password_ciphertext` LONGTEXT NOT NULL,
    `remark` VARCHAR(2000) NOT NULL DEFAULT '',
    `created_at` DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    `updated_at` DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    `province_code` VARCHAR(2) NOT NULL DEFAULT '13',
    `city_code` VARCHAR(6) DEFAULT '130900',
    PRIMARY KEY (id),
    UNIQUE (owner_id, username),
    UNIQUE (id, owner_id),
    KEY manyibao_accounts_owner_id_idx (owner_id, id DESC),
    CHECK (length(TRIM((username))) > 0),
    CHECK (((province_code) REGEXP '^[0-9]{2}$') AND ((city_code IS NULL) OR ((province_code IS NOT NULL) AND ((city_code) REGEXP '^[0-9]{6}$')))),
    FOREIGN KEY (owner_id) REFERENCES app_users(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE manyibao_business_cache (
    `kind` VARCHAR(32) NOT NULL,
    `upstream_user_id` VARCHAR(191) NOT NULL,
    `store_id` VARCHAR(191) NOT NULL,
    `cache_key` JSON NOT NULL,
    `payload` JSON NOT NULL,
    `fetched_at` DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    cache_digest BINARY(32) GENERATED ALWAYS AS (UNHEX(SHA2(CAST(cache_key AS CHAR CHARACTER SET utf8mb4), 256))) STORED,
    UNIQUE KEY uk_cache (kind, upstream_user_id, store_id, cache_digest)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE marinade_sales_records (
    `id` CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `owner_id` BIGINT NOT NULL,
    `account_id` BIGINT NOT NULL,
    `start_date` DATE NOT NULL,
    `end_date` DATE NOT NULL,
    `saved_at` DATETIME(6) NOT NULL,
    `line_count` BIGINT NOT NULL,
    `daily_sales_json` JSON NOT NULL,
    `name` VARCHAR(120) NOT NULL,
    `version` BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    KEY marinade_sales_records_account_saved (account_id, owner_id, saved_at DESC, id DESC),
    CHECK (JSON_TYPE(daily_sales_json) = 'ARRAY'),
    CHECK (end_date >= start_date),
    CHECK ((length(TRIM((name))) > 0) AND ((name) NOT REGEXP '[[:cntrl:]]')),
    CHECK (version >= 0),
    CHECK (line_count >= 0),
    FOREIGN KEY (account_id, owner_id) REFERENCES manyibao_accounts(id, owner_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE sales_records (
    `id` VARCHAR(36) NOT NULL,
    `owner_id` BIGINT NOT NULL,
    `account_id` BIGINT NOT NULL,
    `start_date` DATE NOT NULL,
    `end_date` DATE NOT NULL,
    `fetched_at` DATETIME(6) NOT NULL,
    `line_count` INTEGER NOT NULL,
    `raw_response_json` LONGTEXT NOT NULL,
    `name` VARCHAR(120) NOT NULL,
    `version` BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    KEY sales_records_period_idx (owner_id, account_id, end_date, start_date),
    KEY sales_records_account_date_idx (owner_id, account_id, fetched_at DESC, id DESC),
    CHECK (end_date >= start_date),
    CHECK ((length(TRIM((name))) > 0) AND ((name) NOT REGEXP '[[:cntrl:]]')),
    CHECK (version >= 0),
    CHECK (JSON_TYPE((raw_response_json)) = 'OBJECT'),
    CHECK (line_count >= 0),
    FOREIGN KEY (account_id, owner_id) REFERENCES manyibao_accounts(id, owner_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE scrap_catalogs (
    `owner_id` BIGINT NOT NULL,
    `account_id` BIGINT NOT NULL,
    `raw_response_json` JSON NOT NULL,
    `fetched_at` DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (account_id),
    FOREIGN KEY (account_id, owner_id) REFERENCES manyibao_accounts(id, owner_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE scrap_documents (
    `owner_id` BIGINT NOT NULL,
    `account_id` BIGINT NOT NULL,
    `remote_id` VARCHAR(32) NOT NULL,
    `store_id` VARCHAR(32) NOT NULL,
    `bill_no` VARCHAR(128) NOT NULL,
    `bill_date` DATE NOT NULL,
    `raw_detail_json` JSON,
    `detail_fetched_at` DATETIME(6),
    `listed_at` DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    `store_name` VARCHAR(256) NOT NULL,
    `status` VARCHAR(128) NOT NULL,
    `reason` VARCHAR(512) NOT NULL,
    `amount` DECIMAL(50,20),
    PRIMARY KEY (account_id, remote_id),
    KEY scrap_documents_scope_idx (owner_id, account_id, bill_date),
    CHECK ((remote_id) REGEXP '^[0-9]{1,32}$'),
    CHECK ((raw_detail_json IS NULL) = (detail_fetched_at IS NULL)),
    FOREIGN KEY (account_id, owner_id) REFERENCES manyibao_accounts(id, owner_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE scrap_records (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `owner_id` BIGINT NOT NULL,
    `account_id` BIGINT NOT NULL,
    `name` VARCHAR(120) NOT NULL,
    `version` BIGINT NOT NULL DEFAULT 0,
    `saved_at` DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    `start_date` DATE NOT NULL,
    `end_date` DATE NOT NULL,
    `order_count` INTEGER NOT NULL,
    `line_count` INTEGER NOT NULL,
    `snapshot` JSON NOT NULL,
    PRIMARY KEY (id),
    KEY scrap_records_scope_idx (owner_id, account_id, id DESC),
    FOREIGN KEY (account_id, owner_id) REFERENCES manyibao_accounts(id, owner_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE SPRING_SESSION (
    `primary_id` CHAR(36) NOT NULL,
    `session_id` CHAR(36) NOT NULL,
    `creation_time` BIGINT NOT NULL,
    `last_access_time` BIGINT NOT NULL,
    `max_inactive_interval` INTEGER NOT NULL,
    `expiry_time` BIGINT NOT NULL,
    `principal_name` VARCHAR(254),
    PRIMARY KEY (primary_id),
    KEY spring_session_ix3 (principal_name),
    KEY spring_session_ix2 (expiry_time),
    UNIQUE KEY spring_session_ix1 (session_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE SPRING_SESSION_ATTRIBUTES (
    `session_primary_id` CHAR(36) NOT NULL,
    `attribute_name` VARCHAR(200) NOT NULL,
    `attribute_bytes` LONGBLOB NOT NULL,
    PRIMARY KEY (session_primary_id, attribute_name),
    FOREIGN KEY (session_primary_id) REFERENCES SPRING_SESSION(primary_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE staff_schedules (
    `id` VARCHAR(36) NOT NULL,
    `owner_id` BIGINT NOT NULL,
    `name` VARCHAR(120) NOT NULL,
    `version` BIGINT NOT NULL DEFAULT 0,
    `start_date` DATE NOT NULL,
    `end_date` DATE NOT NULL,
    `status` VARCHAR(16) NOT NULL,
    `employee_count` INTEGER NOT NULL,
    `assigned_days` INTEGER NOT NULL,
    `planned_minutes` INTEGER NOT NULL,
    `content_json` LONGTEXT NOT NULL,
    `created_at` DATETIME(6) NOT NULL,
    `updated_at` DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY staff_schedules_owner_updated_idx (owner_id, updated_at DESC, id DESC),
    CHECK ((employee_count >= 0) AND (employee_count <= 200)),
    CHECK (planned_minutes >= 0),
    CHECK ((length(TRIM((name))) > 0) AND ((name) NOT REGEXP '[[:cntrl:]]')),
    CHECK (JSON_TYPE((content_json)) = 'OBJECT'),
    CHECK (version >= 0),
    CHECK ((end_date >= start_date) AND (DATEDIFF(end_date, start_date) < 93)),
    CHECK ((status) IN ('DRAFT', 'PUBLISHED')),
    CHECK (assigned_days >= 0),
    FOREIGN KEY (owner_id) REFERENCES app_users(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE work_hours_records (
    `id` VARCHAR(36) NOT NULL,
    `owner_id` BIGINT NOT NULL,
    `name` VARCHAR(120) NOT NULL,
    `version` BIGINT NOT NULL DEFAULT 0,
    `source_filename` VARCHAR(180) NOT NULL,
    `source_file` LONGBLOB NOT NULL,
    `start_date` DATE NOT NULL,
    `end_date` DATE NOT NULL,
    `record_count` INTEGER NOT NULL,
    `employee_count` INTEGER NOT NULL,
    `total_hours` DECIMAL(16,2) NOT NULL,
    `night_hours` DECIMAL(16,2) NOT NULL,
    `triple_hours` DECIMAL(16,2) NOT NULL,
    `subsidy_days` INTEGER NOT NULL,
    `anomaly_count` INTEGER NOT NULL,
    `calculation_json` LONGTEXT NOT NULL,
    `created_at` DATETIME(6) NOT NULL,
    `updated_at` DATETIME(6) NOT NULL,
    `hourly_rates` JSON NOT NULL DEFAULT (JSON_ARRAY()),
    `hourly_rates_version` BIGINT NOT NULL DEFAULT 0,
    `subsidy_standard` DECIMAL(12,2) NOT NULL DEFAULT 3,
    PRIMARY KEY (id),
    KEY work_hours_owner_updated_idx (owner_id, updated_at DESC, id DESC),
    CHECK (JSON_TYPE(hourly_rates) = 'ARRAY'),
    CHECK ((subsidy_standard >= 0) AND (subsidy_standard <= (1000000))),
    CHECK (night_hours >= 0),
    CHECK (hourly_rates_version >= 0),
    CHECK (anomaly_count >= 0),
    CHECK (JSON_TYPE((calculation_json)) = 'OBJECT'),
    CHECK (end_date >= start_date),
    CHECK (employee_count > 0),
    CHECK ((length(TRIM((name))) > 0) AND ((name) NOT REGEXP '[[:cntrl:]]')),
    CHECK (version >= 0),
    CHECK (triple_hours >= 0),
    CHECK (total_hours >= 0),
    CHECK (subsidy_days >= 0),
    CHECK (record_count > 0),
    CHECK ((octet_length(source_file) >= 1) AND (octet_length(source_file) <= 10485760)),
    FOREIGN KEY (owner_id) REFERENCES app_users(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE ai_business_actions (
    `id` CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `owner_id` BIGINT NOT NULL,
    `account_id` BIGINT NOT NULL,
    `username` LONGTEXT NOT NULL,
    `account_updated_at` DATETIME(6) NOT NULL,
    `module` VARCHAR(32) NOT NULL,
    `operation` VARCHAR(32) NOT NULL,
    `target_id` LONGTEXT NOT NULL,
    `target_version` BIGINT NOT NULL,
    `period` LONGTEXT NOT NULL,
    `before_value` LONGTEXT NOT NULL,
    `after_value` LONGTEXT NOT NULL,
    `state` VARCHAR(32) NOT NULL DEFAULT 'PENDING',
    `created_at` DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    `expires_at` DATETIME(6) NOT NULL DEFAULT (CURRENT_TIMESTAMP(6) + INTERVAL 10 MINUTE),
    `decided_at` DATETIME(6),
    PRIMARY KEY (id),
    KEY ai_business_actions_history (owner_id, account_id, created_at DESC, id),
    CHECK (module IN ('sales', 'demand', 'scrap', 'inventory')),
    CHECK (state IN ('PENDING', 'CANCELLED', 'EXECUTED', 'STALE')),
    CHECK (operation IN ('RENAME', 'DISMISS', 'RESTORE')),
    FOREIGN KEY (account_id, owner_id) REFERENCES manyibao_accounts(id, owner_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE ai_call_usage (
    `id` CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `owner_id` BIGINT NOT NULL,
    `account_id` BIGINT NOT NULL,
    `model` VARCHAR(256) NOT NULL,
    `usage_day` DATE NOT NULL,
    `started_at` DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    `input_tokens` INTEGER,
    `output_tokens` INTEGER,
    `duration_ms` BIGINT,
    `outcome` VARCHAR(16) NOT NULL DEFAULT 'RUNNING',
    PRIMARY KEY (id),
    KEY ai_call_usage_daily_idx (owner_id, usage_day, account_id, model),
    KEY ai_call_usage_running_idx (outcome, started_at),
    CHECK (output_tokens >= 0),
    CHECK ((outcome) IN ('RUNNING', 'SUCCEEDED', 'FAILED', 'CANCELLED', 'INTERRUPTED')),
    CHECK (duration_ms >= 0),
    CHECK (input_tokens >= 0),
    FOREIGN KEY (owner_id, usage_day) REFERENCES ai_daily_calls(owner_id, usage_day)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE ai_operating_alerts (
    `id` CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `owner_id` BIGINT NOT NULL,
    `account_id` BIGINT NOT NULL,
    `module` VARCHAR(32) NOT NULL,
    `item_key` VARCHAR(512) NOT NULL,
    `state` VARCHAR(32) NOT NULL,
    `first_day` DATE NOT NULL,
    `last_day` DATE NOT NULL,
    `direction` VARCHAR(32) NOT NULL,
    `evidence` JSON NOT NULL,
    `version` BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE (owner_id, account_id, module, item_key),
    CHECK (module IN ('sales', 'scrap', 'demand', 'inventory')),
    CHECK (state IN ('ACTIVE', 'DISMISSED', 'RECOVERED')),
    CHECK (direction IN ('HIGH', 'LOW', 'NORMAL')),
    FOREIGN KEY (account_id, owner_id) REFERENCES manyibao_accounts(id, owner_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE ai_store_documents (
    `id` CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `owner_id` BIGINT NOT NULL,
    `account_id` BIGINT NOT NULL,
    `title` VARCHAR(100) NOT NULL,
    `source` VARCHAR(200) NOT NULL,
    `content` LONGTEXT NOT NULL,
    `expires_on` DATE,
    `version` BIGINT NOT NULL DEFAULT 1,
    `updated_at` DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    KEY ai_store_documents_scope (owner_id, account_id, updated_at DESC, id),
    CHECK ((char_length(content) >= 1) AND (char_length(content) <= 12000)),
    CHECK (version > 0),
    FOREIGN KEY (account_id, owner_id) REFERENCES manyibao_accounts(id, owner_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE app_role_delegations (
    `administrator_role_id` BIGINT NOT NULL,
    `assignable_role_id` BIGINT NOT NULL,
    PRIMARY KEY (administrator_role_id, assignable_role_id),
    KEY app_role_delegations_assignable_idx (assignable_role_id),
    FOREIGN KEY (administrator_role_id) REFERENCES app_roles(id) ON DELETE CASCADE,
    FOREIGN KEY (assignable_role_id) REFERENCES app_roles(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE app_role_permissions (
    `role_id` BIGINT NOT NULL,
    `permission_id` BIGINT NOT NULL,
    PRIMARY KEY (role_id, permission_id),
    KEY app_role_permissions_permission_idx (permission_id),
    FOREIGN KEY (permission_id) REFERENCES app_permissions(id),
    FOREIGN KEY (role_id) REFERENCES app_roles(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE app_user_permissions (
    `user_id` BIGINT NOT NULL,
    `permission_id` BIGINT NOT NULL,
    PRIMARY KEY (user_id, permission_id),
    FOREIGN KEY (user_id) REFERENCES app_users(id) ON DELETE CASCADE,
    FOREIGN KEY (permission_id) REFERENCES app_permissions(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE app_user_roles (
    `user_id` BIGINT NOT NULL,
    `role_id` BIGINT NOT NULL,
    PRIMARY KEY (user_id, role_id),
    KEY app_user_roles_role_idx (role_id),
    -- V81 的 SUPER_ADMIN 固定为角色 3，初始化数据必须保持该编号。
    UNIQUE KEY uk_super_admin ((CASE WHEN role_id = 3 THEN role_id END)),
    FOREIGN KEY (role_id) REFERENCES app_roles(id),
    FOREIGN KEY (user_id) REFERENCES app_users(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE catalog_delivery_options (
    `material_code` VARCHAR(191) NOT NULL,
    `delivery_code` VARCHAR(191) NOT NULL,
    `delivery_name` LONGTEXT NOT NULL,
    `specification` LONGTEXT,
    `delivery_unit` VARCHAR(191),
    `conversion_factor` DECIMAL(50,20) NOT NULL,
    `conversion_unit` LONGTEXT,
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    PRIMARY KEY (id),
    KEY catalog_delivery_code_idx (delivery_code),
    KEY catalog_delivery_material_idx (material_code),
    -- NULL 单位之间视为相同，空串和 NULL 仍要区分。
    UNIQUE KEY uk_delivery_unit (delivery_code, (delivery_unit IS NULL), (COALESCE(delivery_unit, ''))),
    CHECK (TRIM(delivery_code) <> ''),
    CHECK ((conversion_factor > 0)),
    FOREIGN KEY (material_code) REFERENCES catalog_materials(code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE catalog_delivery_supplier_aliases (
    `manyibao_material_id` VARCHAR(191) NOT NULL,
    `delivery_code` VARCHAR(191) NOT NULL,
    PRIMARY KEY (manyibao_material_id),
    FOREIGN KEY (delivery_code) REFERENCES catalog_delivery_suppliers(delivery_code) ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE daily_sales_cache (
    `owner_id` BIGINT NOT NULL,
    `account_id` BIGINT NOT NULL,
    `sales_date` DATE NOT NULL,
    `rows_json` JSON NOT NULL,
    PRIMARY KEY (account_id, owner_id, sales_date),
    CHECK (JSON_TYPE(rows_json) = 'ARRAY'),
    FOREIGN KEY (account_id, owner_id) REFERENCES manyibao_accounts(id, owner_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE demand_documents (
    `owner_id` BIGINT NOT NULL,
    `account_id` BIGINT NOT NULL,
    `remote_id` VARCHAR(39) NOT NULL,
    `store_id` VARCHAR(32) NOT NULL,
    `store_name` VARCHAR(256) NOT NULL,
    `bill_no` VARCHAR(128) NOT NULL DEFAULT '',
    `up_bill_no` VARCHAR(128) NOT NULL DEFAULT '',
    `deliver_date` DATE NOT NULL,
    `supplier_id` VARCHAR(128) NOT NULL DEFAULT '',
    `supplier_name` VARCHAR(256) NOT NULL DEFAULT '',
    `bill_type` VARCHAR(128) NOT NULL DEFAULT '',
    `detail_fetched_at` DATETIME(6),
    `listed_at` DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    `raw_detail_json` JSON,
    `raw_list_json` JSON,
    PRIMARY KEY (account_id, remote_id),
    KEY demand_documents_scope_order_idx (owner_id, account_id, up_bill_no),
    CHECK ((remote_id) REGEXP '^(driver:)?[0-9]{1,32}$'),
    CHECK ((raw_detail_json IS NULL) = (detail_fetched_at IS NULL)),
    FOREIGN KEY (account_id, owner_id) REFERENCES manyibao_accounts(id, owner_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE demand_records (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `owner_id` BIGINT NOT NULL,
    `account_id` BIGINT NOT NULL,
    `saved_at` DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    `start_date` DATE NOT NULL,
    `end_date` DATE NOT NULL,
    `order_count` INTEGER NOT NULL,
    `line_count` INTEGER NOT NULL,
    `snapshot` JSON NOT NULL,
    `name` VARCHAR(120) NOT NULL,
    `version` BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    KEY demand_records_scope_idx (owner_id, account_id, id DESC),
    KEY demand_records_period_idx (owner_id, account_id, end_date DESC, saved_at DESC, id DESC),
    FOREIGN KEY (account_id, owner_id) REFERENCES manyibao_accounts(id, owner_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE inventory_documents (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `owner_id` BIGINT NOT NULL,
    `account_id` BIGINT NOT NULL,
    `remote_id` VARCHAR(32) NOT NULL,
    `store_id` VARCHAR(32) NOT NULL,
    `store_name` VARCHAR(256) NOT NULL,
    `org_code` VARCHAR(128) NOT NULL DEFAULT '',
    `busi_date` DATE NOT NULL,
    `bill_no` VARCHAR(128) NOT NULL DEFAULT '',
    `status` VARCHAR(128) NOT NULL DEFAULT '',
    `fetched_at` DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    `detail_fetched_at` DATETIME(6),
    `raw_detail_json` JSON,
    `raw_list_json` JSON,
    PRIMARY KEY (id),
    UNIQUE (account_id, remote_id),
    UNIQUE (id, owner_id, account_id),
    KEY inventory_documents_account_date_idx (owner_id, account_id, busi_date DESC, id DESC),
    CHECK ((raw_detail_json IS NULL) = (detail_fetched_at IS NULL)),
    FOREIGN KEY (account_id, owner_id) REFERENCES manyibao_accounts(id, owner_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE inventory_ledgers (
    `id` VARCHAR(36) NOT NULL,
    `owner_id` BIGINT NOT NULL,
    `account_id` BIGINT NOT NULL,
    `document_id` BIGINT NOT NULL,
    `inputs_json` JSON NOT NULL DEFAULT (JSON_OBJECT()),
    `version` BIGINT NOT NULL DEFAULT 0,
    `created_at` DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    `updated_at` DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    `name` VARCHAR(120),
    `raw_source_json` JSON NOT NULL,
    `source_store_id` VARCHAR(32) NOT NULL,
    `source_remote_id` VARCHAR(32) NOT NULL,
    `source_store_name` VARCHAR(256) NOT NULL,
    `inventory_date` DATE NOT NULL,
    `remarks_json` JSON NOT NULL DEFAULT (JSON_OBJECT()),
    `notice_read_at` DATETIME(6),
    PRIMARY KEY (id),
    KEY inventory_ledgers_account_idx (owner_id, account_id, created_at DESC),
    CHECK ((name IS NULL) OR ((length(TRIM((name))) > 0) AND ((name) NOT REGEXP '[[:cntrl:]]'))),
    FOREIGN KEY (document_id, owner_id, account_id) REFERENCES inventory_documents(id, owner_id, account_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE manyibao_account_proxies (
    `account_id` BIGINT NOT NULL,
    `proxy_host` VARCHAR(15) NOT NULL,
    `proxy_port` INTEGER NOT NULL,
    `created_at` DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    `auth_ciphertext` LONGTEXT NOT NULL DEFAULT (''),
    `provider_key` VARCHAR(80) NOT NULL DEFAULT '',
    PRIMARY KEY (account_id),
    CHECK ((proxy_port >= 1) AND (proxy_port <= 65535)),
    CHECK ((proxy_host) REGEXP '^[0-9]{1,3}([.][0-9]{1,3}){3}$'),
    FOREIGN KEY (account_id) REFERENCES manyibao_accounts(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE ai_conversations (
    `id` CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `owner_id` BIGINT NOT NULL,
    `account_id` BIGINT NOT NULL,
    `module` VARCHAR(16) NOT NULL,
    `ledger_id` VARCHAR(36),
    `marinade_id` CHAR(36) CHARACTER SET ascii COLLATE ascii_bin,
    `record_version` BIGINT NOT NULL,
    `facts` JSON NOT NULL,
    `updated_at` DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    `sales_id` VARCHAR(36),
    `scrap_id` BIGINT,
    `demand_id` BIGINT,
    PRIMARY KEY (id),
    KEY ai_conversations_demand_idx (demand_id),
    KEY ai_conversations_marinade_idx (marinade_id),
    KEY ai_conversations_ledger_idx (ledger_id),
    KEY ai_conversations_expiry_idx (updated_at),
    KEY ai_conversations_scope_idx (owner_id, account_id, module, updated_at DESC, id DESC),
    KEY ai_conversations_sales_idx (sales_id),
    KEY ai_conversations_scrap_idx (scrap_id),
    CHECK (record_version >= 0),
    CHECK (JSON_TYPE(facts) = 'OBJECT'),
    FOREIGN KEY (scrap_id) REFERENCES scrap_records(id) ON DELETE CASCADE,
    FOREIGN KEY (account_id, owner_id) REFERENCES manyibao_accounts(id, owner_id) ON DELETE CASCADE,
    FOREIGN KEY (demand_id) REFERENCES demand_records(id) ON DELETE CASCADE,
    FOREIGN KEY (sales_id) REFERENCES sales_records(id) ON DELETE CASCADE,
    FOREIGN KEY (marinade_id) REFERENCES marinade_sales_records(id) ON DELETE CASCADE,
    FOREIGN KEY (ledger_id) REFERENCES inventory_ledgers(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE ai_messages (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `conversation_id` CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `question` LONGTEXT NOT NULL,
    `answer` LONGTEXT NOT NULL DEFAULT (''),
    `status` VARCHAR(16) NOT NULL,
    `created_at` DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    KEY ai_messages_history_idx (conversation_id, id DESC),
    UNIQUE KEY uk_running_message ((CASE WHEN status = 'RUNNING' THEN conversation_id END)),
    CHECK ((status) IN ('RUNNING', 'SUCCEEDED', 'LOCAL', 'FAILED', 'CANCELLED')),
    CHECK ((((status) = 'RUNNING') AND (answer = '')) OR (((status) <> 'RUNNING') AND (answer <> ''))),
    FOREIGN KEY (conversation_id) REFERENCES ai_conversations(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE background_tasks (
    `id` CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `owner_id` BIGINT NOT NULL,
    `account_id` BIGINT NOT NULL,
    `kind` VARCHAR(32) NOT NULL,
    `request` JSON NOT NULL,
    `status` VARCHAR(12) NOT NULL DEFAULT 'QUEUED',
    `created_at` DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    `lease_until` DATETIME(6),
    `finished_at` DATETIME(6),
    `read_at` DATETIME(6),
    `result` JSON,
    `error_status` INTEGER,
    `error_code` VARCHAR(100),
    `error_message` LONGTEXT,
    `result_ref` VARCHAR(256),
    `ledger_id` VARCHAR(36),
    `execution_token` CHAR(36) CHARACTER SET ascii COLLATE ascii_bin,
    `recovered` BOOLEAN NOT NULL DEFAULT false,
    PRIMARY KEY (id),
    KEY background_tasks_inbox_idx (owner_id, created_at DESC),
    KEY background_tasks_queue_idx (status, created_at, id),
    KEY background_tasks_result_ref_idx (owner_id, account_id, kind, result_ref, finished_at DESC),
    KEY background_tasks_ledger_idx (ledger_id),
    KEY background_tasks_active_idx (account_id, status, created_at, id),
    -- 仅运行中任务占用账号，历史任务不参与互斥。
    UNIQUE KEY uk_running_account ((CASE WHEN status = 'RUNNING' THEN account_id END)),
    daily_key VARCHAR(10) GENERATED ALWAYS AS (CASE WHEN kind = 'AI_DAILY' THEN JSON_UNQUOTE(request) END) STORED,
    UNIQUE KEY uk_daily_report (owner_id, account_id, daily_key),
    CHECK ((status) IN ('QUEUED', 'RUNNING', 'SUCCEEDED', 'FAILED')),
    FOREIGN KEY (account_id, owner_id) REFERENCES manyibao_accounts(id, owner_id) ON DELETE CASCADE,
    FOREIGN KEY (ledger_id) REFERENCES inventory_ledgers(id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

-- 任务入队事务先锁定这一行，再检查全局容量，事务结束即释放。
CREATE TABLE application_locks (
    lock_name VARCHAR(100) NOT NULL PRIMARY KEY
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

INSERT INTO application_locks (lock_name) VALUES ('background_tasks.capacity');
