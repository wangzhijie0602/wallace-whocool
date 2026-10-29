-- 上报时仅保存配送资料；物料关系和换算参数留待管理人员补齐。
ALTER TABLE catalog_delivery_options ALTER COLUMN material_code DROP NOT NULL;
ALTER TABLE catalog_delivery_options ALTER COLUMN conversion_factor DROP NOT NULL;
