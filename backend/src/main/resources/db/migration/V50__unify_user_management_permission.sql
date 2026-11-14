INSERT INTO app_permissions (code, name) VALUES ('users:manage', '网站管理 · 用户管理');

-- V49 已把持有任一写权限的角色视为账号管理角色。仅有旧查看权限的角色不提升为管理员。
INSERT INTO app_role_permissions (role_id, permission_id)
SELECT DISTINCT rp.role_id, management.id
FROM app_role_permissions rp
JOIN app_permissions legacy ON legacy.id = rp.permission_id
CROSS JOIN app_permissions management
WHERE management.code = 'users:manage'
  AND legacy.code IN ('users:create', 'users:status', 'users:password', 'users:delete', 'roles:assign');

DELETE FROM app_role_permissions rp USING app_permissions p
WHERE rp.permission_id = p.id
  AND p.code IN ('users:read', 'users:create', 'users:status', 'users:password', 'users:delete', 'roles:assign');

CREATE OR REPLACE VIEW app_protected_roles AS
SELECT r.id FROM app_roles r
WHERE r.code = 'SUPER_ADMIN' OR EXISTS (
    SELECT 1 FROM app_role_permissions rp JOIN app_permissions p ON p.id = rp.permission_id
    WHERE rp.role_id = r.id AND p.code = 'users:manage'
);
