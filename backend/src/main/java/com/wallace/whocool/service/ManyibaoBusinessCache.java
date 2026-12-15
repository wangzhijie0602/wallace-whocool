package com.wallace.whocool.service;

import java.time.OffsetDateTime;
import java.util.Arrays;
import com.wallace.whocool.mapper.ManyibaoBusinessCacheMapper;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/** 按已验证的满意堡用户和门店共享业务响应，供绑定到同一远端身份的网站账号读取。 */
@Service
public class ManyibaoBusinessCache {
    enum Kind { DEMAND, SCRAP, SCRAP_CATALOG, INVENTORY, DAILY_SALES }
    public record Entry(String raw, OffsetDateTime fetchedAt) { }

    private final ManyibaoBusinessCacheMapper mapper;
    private final JsonMapper json;

    public ManyibaoBusinessCache(ManyibaoBusinessCacheMapper mapper, JsonMapper json) {
        this.mapper = mapper;
        this.json = json;
    }

    /** 按业务类型和有序参数查找完整响应，未命中时返回 {@code null}。 */
    Entry find(Kind kind, ManyibaoClient.CacheIdentity identity, Object... key) {
        return mapper.find(kind.name(), identity.userId(), identity.storeId(), encode(key));
    }

    /** 写入完整响应，并在同一缓存项冲突时一并更新时间。 */
    void save(Kind kind, ManyibaoClient.CacheIdentity identity, String raw, Object... key) {
        mapper.save(kind.name(), identity.userId(), identity.storeId(), encode(key), raw);
    }

    void delete(Kind kind, ManyibaoClient.CacheIdentity identity, Object... key) {
        mapper.delete(kind.name(), identity.userId(), identity.storeId(), encode(key));
    }

    private String encode(Object[] key) {
        return json.writeValueAsString(Arrays.asList(key));
    }
}
