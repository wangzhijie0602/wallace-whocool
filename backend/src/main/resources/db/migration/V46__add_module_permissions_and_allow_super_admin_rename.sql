CREATE OR REPLACE FUNCTION protect_super_admin_account() RETURNS trigger AS $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM app_user_roles ur JOIN app_roles r ON r.id = ur.role_id
        WHERE ur.user_id = OLD.id AND r.code = 'SUPER_ADMIN'
    ) THEN
        IF TG_OP = 'DELETE' THEN
            RAISE EXCEPTION 'The super administrator cannot be deleted';
        ELSIF NOT NEW.enabled THEN
            RAISE EXCEPTION 'The super administrator cannot be disabled';
        END IF;
    END IF;
    IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END $$ LANGUAGE plpgsql;

DO $$
DECLARE
    super_role_id BIGINT;
BEGIN
    SELECT id INTO STRICT super_role_id FROM app_roles WHERE code = 'SUPER_ADMIN';
    EXECUTE format('CREATE UNIQUE INDEX app_user_roles_single_super_admin ON app_user_roles(role_id) WHERE role_id = %s',
                   super_role_id);
END $$;

INSERT INTO app_permissions (code, name) VALUES
    ('inventory:access', '店铺运营 · 盘点'),
    ('demand:access', '店铺运营 · 要货'),
    ('sales:access', '店铺运营 · 销售'),
    ('scrap:access', '店铺运营 · 报废'),
    ('marinade:access', '日常运营 · 腌制'),
    ('work-hours:access', '日常运营 · 工时'),
    ('schedules:access', '日常运营 · 排班'),
    ('catalog:manage', '网站管理 · 货物资料');

-- 原有业务入口对所有登录账号开放。保留现有角色的访问，后续可在权限管理中调整。
INSERT INTO app_role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM app_roles r CROSS JOIN app_permissions p
WHERE r.code IN ('ADMIN', 'USER')
  AND p.code IN ('inventory:access', 'demand:access', 'sales:access', 'scrap:access',
                 'marinade:access', 'work-hours:access', 'schedules:access');
