-- 旧绑定没有服务商标记，首次查询时按当前订单重新提取；不修改业务账号或业务缓存。
ALTER TABLE manyibao_account_proxies
    ADD COLUMN auth_ciphertext TEXT NOT NULL DEFAULT '',
    ADD COLUMN provider_key VARCHAR(80) NOT NULL DEFAULT '';
