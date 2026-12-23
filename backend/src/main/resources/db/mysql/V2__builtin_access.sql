-- 保持内置角色及权限编号与 PostgreSQL 从空库升级到 V81 的结果一致。
-- 历史权限保留用于识别旧记录，不授予已废弃的管理权限，不创建用户。
INSERT INTO app_roles (id, code, name) VALUES
    (1, 'ADMIN', '管理员'),
    (2, 'USER', '普通用户'),
    (3, 'SUPER_ADMIN', '超级管理员');

INSERT INTO app_permissions (id, code, name) VALUES
    (1, 'users:read', '查看用户'),
    (2, 'users:write', '管理用户状态和角色'),
    (3, 'roles:read', '查看角色和权限'),
    (4, 'roles:write', '修改角色'),
    (5, 'inventory:access', '店铺运营 · 盘点'),
    (6, 'demand:access', '店铺运营 · 要货'),
    (7, 'sales:access', '店铺运营 · 销售'),
    (8, 'scrap:access', '店铺运营 · 报废'),
    (9, 'marinade:access', '日常运营 · 腌制'),
    (10, 'work-hours:access', '日常运营 · 工时'),
    (11, 'schedules:access', '日常运营 · 排班'),
    (12, 'catalog:manage', '网站管理 · 货物资料'),
    (13, 'roles:create', '创建角色'),
    (14, 'roles:delete', '删除角色'),
    (15, 'users:create', '网站管理 · 创建账号'),
    (16, 'users:status', '网站管理 · 启用和停用账号'),
    (17, 'users:password', '网站管理 · 重置他人密码'),
    (18, 'users:delete', '网站管理 · 删除账号'),
    (19, 'roles:assign', '网站管理 · 分配角色'),
    (20, 'users:manage', '网站管理 · 用户管理'),
    (21, 'goods:price:view', '店铺运营 · 查看单价'),
    (22, 'ai:use', '店铺运营 · 使用 AI 分析');

INSERT INTO app_role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM app_roles r CROSS JOIN app_permissions p
WHERE (r.code IN ('ADMIN', 'USER') AND p.code IN (
    'inventory:access', 'demand:access', 'sales:access', 'scrap:access',
    'marinade:access', 'work-hours:access', 'schedules:access'
)) OR (r.code = 'ADMIN' AND p.code = 'users:manage');
