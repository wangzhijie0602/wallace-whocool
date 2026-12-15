-- 外部解读可能发送业务摘要并产生费用，普通角色须显式授权。超级管理员沿用全权限规则。
INSERT INTO app_permissions (code, name) VALUES ('ai:use', '店铺运营 · 使用 AI 分析');
