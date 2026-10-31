-- 代理绑定独立于登录会话保存；应用重启、密码更新及令牌刷新均不更换可用出口。
CREATE TABLE manyibao_account_proxies (
    account_id BIGINT PRIMARY KEY REFERENCES manyibao_accounts(id) ON DELETE CASCADE,
    proxy_host VARCHAR(15) NOT NULL CHECK (proxy_host ~ '^[0-9]{1,3}(\.[0-9]{1,3}){3}$'),
    proxy_port INTEGER NOT NULL CHECK (proxy_port BETWEEN 1 AND 65535),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
