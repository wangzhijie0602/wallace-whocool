DELETE FROM app_role_permissions rp
USING app_roles r
WHERE rp.role_id = r.id AND r.code = 'SUPER_ADMIN';
