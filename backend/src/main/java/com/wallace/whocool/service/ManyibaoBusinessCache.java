package com.wallace.whocool.service;

import java.time.OffsetDateTime;
import java.util.Arrays;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/** 按已验证的满意堡用户和门店共享业务响应，供绑定到同一远端身份的网站账号读取。 */
@Service
public class ManyibaoBusinessCache {
    enum Kind { DEMAND, SCRAP, SCRAP_CATALOG, INVENTORY, DAILY_SALES }
    record Entry(String raw, OffsetDateTime fetchedAt) { }

    private final JdbcTemplate jdbc;
    private final JsonMapper json;

    public ManyibaoBusinessCache(JdbcTemplate jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** 按业务类型和有序参数查找完整响应，未命中时返回 {@code null}。 */
    Entry find(Kind kind, ManyibaoClient.CacheIdentity identity, Object... key) {
        var rows = jdbc.query("""
            SELECT payload::text, fetched_at FROM manyibao_business_cache
            WHERE kind=? AND upstream_user_id=? AND store_id=? AND cache_key=CAST(? AS jsonb)
            """, (row, index) -> new Entry(row.getString(1), row.getObject(2, OffsetDateTime.class)),
            kind.name(), identity.userId(), identity.storeId(), encode(key));
        return rows.isEmpty() ? null : rows.getFirst();
    }

    /** 写入完整响应，并在同一缓存项冲突时一并更新时间。 */
    void save(Kind kind, ManyibaoClient.CacheIdentity identity, String raw, Object... key) {
        jdbc.update("""
            INSERT INTO manyibao_business_cache(kind, upstream_user_id, store_id, cache_key, payload)
            VALUES (?, ?, ?, CAST(? AS jsonb), CAST(? AS jsonb))
            ON CONFLICT (kind, upstream_user_id, store_id, cache_key) DO UPDATE
            SET payload=EXCLUDED.payload, fetched_at=EXCLUDED.fetched_at
            """, kind.name(), identity.userId(), identity.storeId(), encode(key), raw);
    }

    void delete(Kind kind, ManyibaoClient.CacheIdentity identity, Object... key) {
        jdbc.update("""
            DELETE FROM manyibao_business_cache
            WHERE kind=? AND upstream_user_id=? AND store_id=? AND cache_key=CAST(? AS jsonb)
            """, kind.name(), identity.userId(), identity.storeId(), encode(key));
    }

    private String encode(Object[] key) {
        return json.writeValueAsString(Arrays.asList(key));
    }
}
