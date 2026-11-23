-- 通过新的迁移更新仍在运行的触发器文案，保留已发布迁移的校验和与触发条件。
CREATE OR REPLACE FUNCTION protect_inventory_account_identity() RETURNS TRIGGER AS $$
BEGIN
    IF NEW.username IS DISTINCT FROM OLD.username
       AND (EXISTS (SELECT 1 FROM inventory_documents WHERE account_id = OLD.id)
            OR EXISTS (SELECT 1 FROM demand_documents WHERE account_id = OLD.id)
            OR EXISTS (SELECT 1 FROM scrap_documents WHERE account_id = OLD.id)) THEN
        RAISE EXCEPTION '满意堡账号同步业务数据后不能修改用户名';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE OR REPLACE FUNCTION protect_super_admin_account() RETURNS TRIGGER AS $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM app_user_roles ur JOIN app_roles r ON r.id = ur.role_id
        WHERE ur.user_id = OLD.id AND r.code = 'SUPER_ADMIN'
    ) THEN
        IF TG_OP = 'DELETE' THEN
            RAISE EXCEPTION '不能删除超级管理员';
        ELSIF NOT NEW.enabled THEN
            RAISE EXCEPTION '不能停用超级管理员';
        END IF;
    END IF;
    IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END $$ LANGUAGE plpgsql;
