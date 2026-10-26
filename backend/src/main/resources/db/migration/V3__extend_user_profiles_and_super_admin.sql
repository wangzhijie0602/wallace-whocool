-- 保留 V1/V2 校验记录，升级现有账号和持久化会话。
ALTER TABLE app_users ADD COLUMN credential_version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE spring_session ALTER COLUMN principal_name TYPE VARCHAR(254);

CREATE TABLE app_user_permissions (
    user_id BIGINT NOT NULL REFERENCES app_users(id) ON DELETE CASCADE,
    permission_id BIGINT NOT NULL REFERENCES app_permissions(id),
    PRIMARY KEY (user_id, permission_id)
);

INSERT INTO app_roles (code, name) VALUES ('SUPER_ADMIN', '超级管理员');
INSERT INTO app_role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM app_roles r CROSS JOIN app_permissions p WHERE r.code = 'SUPER_ADMIN';

-- 仅升级已存在的内置管理员，拒绝静默提升同名普通账号。
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM app_users WHERE username = 'admin') AND NOT EXISTS (
        SELECT 1 FROM app_users u JOIN app_user_roles ur ON ur.user_id = u.id
        JOIN app_roles r ON r.id = ur.role_id WHERE u.username = 'admin' AND r.code = 'ADMIN'
    ) THEN
        RAISE EXCEPTION 'Reserved admin account must already be an administrator';
    END IF;
END $$;
INSERT INTO app_user_roles (user_id, role_id)
SELECT u.id, r.id FROM app_users u CROSS JOIN app_roles r
WHERE u.username = 'admin' AND r.code = 'SUPER_ADMIN';
DELETE FROM app_user_roles ur USING app_users u, app_roles r
WHERE ur.user_id = u.id AND ur.role_id = r.id AND u.username = 'admin' AND r.code <> 'SUPER_ADMIN';
UPDATE app_users SET enabled = TRUE WHERE username = 'admin';

-- 数据库同时守护内置账号，防止绕过应用层误删、改名或封禁。
CREATE FUNCTION protect_super_admin_account() RETURNS trigger AS $$
BEGIN
    IF OLD.username = 'admin' THEN
        IF TG_OP = 'DELETE' THEN
            RAISE EXCEPTION 'The built-in admin cannot be deleted';
        END IF;
        IF NEW.username <> 'admin' OR NOT NEW.enabled THEN
            RAISE EXCEPTION 'The built-in admin cannot be renamed or banned';
        END IF;
    END IF;
    IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END $$ LANGUAGE plpgsql;
CREATE TRIGGER protect_super_admin BEFORE UPDATE OR DELETE ON app_users
FOR EACH ROW EXECUTE FUNCTION protect_super_admin_account();
