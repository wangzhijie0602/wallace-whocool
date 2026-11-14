INSERT INTO app_permissions (code, name) VALUES
    ('users:create', '网站管理 · 创建账号'),
    ('users:status', '网站管理 · 启用和停用账号'),
    ('users:password', '网站管理 · 重置他人密码'),
    ('users:delete', '网站管理 · 删除账号'),
    ('roles:assign', '网站管理 · 分配角色');

-- V48 的账号管理权限在升级时转换为独立操作权限。可分配角色由超管显式配置。
INSERT INTO app_role_permissions (role_id, permission_id)
SELECT rp.role_id, next.id
FROM app_role_permissions rp
JOIN app_permissions previous ON previous.id = rp.permission_id AND previous.code = 'users:write'
CROSS JOIN app_permissions next
WHERE next.code IN ('users:create', 'users:status', 'users:password', 'users:delete', 'roles:assign');

-- 保留 V48 直授记录用于迁移核对，并将相同权限组合映射到同一补充角色。
DO $$
DECLARE
    grants RECORD;
    role_code TEXT;
    role_id BIGINT;
BEGIN
    FOR grants IN
        SELECT permission_ids, array_agg(user_id) AS user_ids
        FROM (
            SELECT up.user_id, array_agg(DISTINCT p.id ORDER BY p.id) AS permission_ids
            FROM app_user_permissions up
            JOIN app_permissions previous ON previous.id = up.permission_id
            JOIN app_permissions p ON p.id = previous.id OR (
                previous.code = 'users:write'
                AND p.code IN ('users:create', 'users:status', 'users:password', 'users:delete', 'roles:assign')
            )
            WHERE previous.code NOT IN ('roles:read', 'roles:create', 'roles:write', 'roles:delete')
              AND p.code <> 'users:write'
            GROUP BY up.user_id
        ) grants_per_user GROUP BY permission_ids
    LOOP
        LOOP
            role_code := 'MIG_' || replace(gen_random_uuid()::text, '-', '');
            INSERT INTO app_roles (code, name) VALUES (role_code, '迁移补充授权 ' || role_code)
                ON CONFLICT DO NOTHING RETURNING id INTO role_id;
            EXIT WHEN FOUND;
        END LOOP;
        INSERT INTO app_role_permissions (role_id, permission_id)
            SELECT role_id, unnest(grants.permission_ids);
        INSERT INTO app_user_roles (user_id, role_id)
            SELECT unnest(grants.user_ids), role_id;
    END LOOP;
END $$;

DELETE FROM app_role_permissions rp USING app_permissions p
WHERE rp.permission_id = p.id AND p.code IN ('users:write', 'roles:read', 'roles:create', 'roles:write', 'roles:delete');

CREATE VIEW app_protected_roles AS
SELECT r.id FROM app_roles r
WHERE r.code = 'SUPER_ADMIN' OR EXISTS (
    SELECT 1 FROM app_role_permissions rp JOIN app_permissions p ON p.id = rp.permission_id
    WHERE rp.role_id = r.id AND p.code IN ('users:create', 'users:status', 'users:password', 'users:delete', 'roles:assign')
);

CREATE VIEW app_protected_accounts AS
SELECT DISTINCT ur.user_id FROM app_user_roles ur JOIN app_protected_roles r ON r.id = ur.role_id;

CREATE TABLE app_role_delegations (
    administrator_role_id BIGINT NOT NULL REFERENCES app_roles(id) ON DELETE CASCADE,
    assignable_role_id BIGINT NOT NULL REFERENCES app_roles(id) ON DELETE CASCADE,
    PRIMARY KEY (administrator_role_id, assignable_role_id),
    CHECK (administrator_role_id <> assignable_role_id)
);
CREATE INDEX app_role_delegations_assignable_idx ON app_role_delegations(assignable_role_id);

CREATE TABLE app_access_audit (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    actor_id BIGINT NOT NULL,
    action TEXT NOT NULL,
    target_id BIGINT NOT NULL,
    before_value JSONB NOT NULL,
    after_value JSONB NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
