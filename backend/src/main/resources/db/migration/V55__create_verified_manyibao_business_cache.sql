CREATE TABLE manyibao_business_cache (
    kind TEXT NOT NULL,
    upstream_user_id TEXT NOT NULL,
    store_id TEXT NOT NULL,
    cache_key JSONB NOT NULL,
    payload JSONB NOT NULL,
    fetched_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (kind, upstream_user_id, store_id, cache_key)
);
