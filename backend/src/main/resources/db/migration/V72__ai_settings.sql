-- 固定单行供所有实例共享。首次保存前沿用部署配置，首次保存后由管理员维护。
CREATE TABLE ai_settings (
    id SMALLINT PRIMARY KEY CHECK (id = 1),
    daily_limit INTEGER NOT NULL CHECK (daily_limit > 0),
    user_concurrency INTEGER NOT NULL CHECK (user_concurrency BETWEEN 1 AND instance_concurrency),
    instance_concurrency INTEGER NOT NULL CHECK (instance_concurrency BETWEEN 1 AND 128),
    max_tokens INTEGER NOT NULL CHECK (max_tokens BETWEEN 1 AND 8192),
    reset_minute INTEGER NOT NULL CHECK (reset_minute BETWEEN 0 AND 1439),
    version BIGINT NOT NULL CHECK (version > 0)
);
