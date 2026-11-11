CREATE UNIQUE INDEX app_roles_unique_name ON app_roles (lower(name));

INSERT INTO app_permissions (code, name) VALUES
    ('roles:create', '创建角色'),
    ('roles:delete', '删除角色');

UPDATE app_permissions SET name = '修改角色' WHERE code = 'roles:write';
