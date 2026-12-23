-- 资料编辑接口的凭证是最多十位的十进制字符串。所有写入路径必须同时递增 row_version。
ALTER TABLE catalog_products ADD COLUMN row_version INT UNSIGNED NOT NULL DEFAULT 1;
ALTER TABLE catalog_materials ADD COLUMN row_version INT UNSIGNED NOT NULL DEFAULT 1;
ALTER TABLE catalog_recipe_lines ADD COLUMN row_version INT UNSIGNED NOT NULL DEFAULT 1;
ALTER TABLE catalog_delivery_options ADD COLUMN row_version INT UNSIGNED NOT NULL DEFAULT 1;
ALTER TABLE catalog_delivery_suppliers ADD COLUMN row_version INT UNSIGNED NOT NULL DEFAULT 1;
ALTER TABLE catalog_supplier_materials ADD COLUMN row_version INT UNSIGNED NOT NULL DEFAULT 1;
ALTER TABLE catalog_pending_items ADD COLUMN row_version INT UNSIGNED NOT NULL DEFAULT 1;

CREATE SQL SECURITY INVOKER VIEW app_protected_roles AS
SELECT r.id FROM app_roles r
WHERE r.code = 'SUPER_ADMIN' OR EXISTS (
    SELECT 1 FROM app_role_permissions rp JOIN app_permissions p ON p.id = rp.permission_id
    WHERE rp.role_id = r.id AND p.code = 'users:manage'
);

CREATE SQL SECURITY INVOKER VIEW app_protected_accounts AS
SELECT DISTINCT ur.user_id FROM app_user_roles ur JOIN app_protected_roles r ON r.id = ur.role_id;

CREATE SQL SECURITY INVOKER VIEW catalog_recipe_details AS
SELECT r.id, r.product_code, p.name AS product_name, r.material_code,
       m.name AS material_name, r.quantity, m.standard_unit AS unit
FROM catalog_recipe_lines r
JOIN catalog_products p ON p.code = r.product_code
JOIN catalog_materials m ON m.code = r.material_code;

CREATE SQL SECURITY INVOKER VIEW catalog_delivery_conversions AS
SELECT d.delivery_code, d.material_code, d.delivery_name, d.specification,
       d.delivery_unit, d.conversion_factor, d.conversion_unit,
       m.name AS material_name, m.standard_unit,
       COALESCE(NULLIF(TRIM(m.standard_unit), '') IS NOT NULL
           AND d.conversion_unit = m.standard_unit
           AND NULLIF(TRIM(d.delivery_unit), '') IS NOT NULL, FALSE) AS unit_compatible
FROM catalog_delivery_options d
JOIN catalog_materials m ON m.code = d.material_code;

-- 汇总字符串按行号排序。连接初始化必须提高 group_concat_max_len，截断时返回 NULL，避免展示残缺配方。
-- 版本单独聚合定长二进制值，包含明细主键以区分相同物料的多行，避免长配方末尾的变动被截掉。
CREATE SQL SECURITY INVOKER VIEW catalog_product_recipes AS
SELECT p.code, p.name, p.status AS status_override,
       COALESCE(p.status, IF(a.line_count IS NULL, '未记录', '已记录')) AS status,
       COALESCE(a.line_count, 0) AS recipe_line_count,
       CASE WHEN a.line_count IS NULL THEN 'MISSING'
            WHEN a.missing_units = 0 THEN 'RECORDED' ELSE 'UNIT_MISSING' END AS recipe_status,
       CASE WHEN a.line_count IS NULL THEN ''
            WHEN OCTET_LENGTH(a.summary) = a.expected_bytes THEN a.summary END AS recipe_summary,
       CAST(p.row_version AS CHAR) AS version,
       MD5(CONCAT(p.row_version, ':', COALESCE(a.line_versions, ''))) AS recipe_version
FROM catalog_products p
LEFT JOIN (
    SELECT product_code, COUNT(*) AS line_count, SUM(missing_unit) AS missing_units,
           GROUP_CONCAT(label ORDER BY id SEPARATOR '；') AS summary,
           SUM(OCTET_LENGTH(label)) + (COUNT(*) - 1) * OCTET_LENGTH('；') AS expected_bytes,
           HEX(BIT_XOR(UNHEX(line_token))) AS line_versions
    FROM (
        SELECT r.id, r.product_code, NULLIF(TRIM(m.standard_unit), '') IS NULL AS missing_unit,
               CONCAT(m.name, ' × ', TRIM(TRAILING '.' FROM TRIM(TRAILING '0' FROM CAST(r.quantity AS CHAR))),
                      ' ', COALESCE(NULLIF(m.standard_unit, ''), '单位待确认')) AS label,
               MD5(CONCAT_WS(':', r.id, r.row_version, m.row_version)) AS line_token
        FROM catalog_recipe_lines r JOIN catalog_materials m ON m.code = r.material_code
    ) lines_by_product
    GROUP BY product_code
) a ON a.product_code = p.code;
