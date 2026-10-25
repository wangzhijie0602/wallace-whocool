INSERT INTO app_roles (code, name) VALUES ('ADMIN', '管理员'), ('USER', '普通用户');
INSERT INTO app_permissions (code, name) VALUES
    ('users:read', '查看用户'),
    ('users:write', '管理用户状态和角色'),
    ('roles:read', '查看角色和权限'),
    ('roles:write', '调整角色权限');

INSERT INTO app_role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM app_roles r CROSS JOIN app_permissions p WHERE r.code = 'ADMIN';
-- Public registration always receives USER, whose initial management permissions are empty.
