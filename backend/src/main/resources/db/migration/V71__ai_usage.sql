-- 用户跨门店共享每日次数。按请求开始日记账，删除会话不返还已发起的调用。
CREATE TABLE ai_daily_calls (
    owner_id BIGINT NOT NULL,
    usage_day DATE NOT NULL,
    calls INTEGER NOT NULL CHECK (calls > 0),
    PRIMARY KEY (owner_id, usage_day)
);

-- 用量独立于会话，仅保留计量所需字段。NULL 表示供应商未报告，0 表示明确报告为零。
CREATE TABLE ai_call_usage (
    id UUID PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    model TEXT NOT NULL,
    usage_day DATE NOT NULL,
    started_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    input_tokens INTEGER CHECK (input_tokens >= 0),
    output_tokens INTEGER CHECK (output_tokens >= 0),
    duration_ms BIGINT CHECK (duration_ms >= 0),
    outcome VARCHAR(16) NOT NULL DEFAULT 'RUNNING'
        CHECK (outcome IN ('RUNNING', 'SUCCEEDED', 'FAILED', 'CANCELLED', 'INTERRUPTED')),
    FOREIGN KEY (owner_id, usage_day) REFERENCES ai_daily_calls(owner_id, usage_day)
);
CREATE INDEX ai_call_usage_daily_idx ON ai_call_usage(owner_id, usage_day, account_id, model);
CREATE INDEX ai_call_usage_running_idx ON ai_call_usage(started_at) WHERE outcome = 'RUNNING';
