package com.wallace.whocool.mapper;

import com.wallace.whocool.service.ManyibaoBusinessCache;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface ManyibaoBusinessCacheMapper {
    // 摘要匹配联合唯一索引，随后核对完整有序参数，避免仅按摘要返回其他请求的原文。
    String MYSQL_KEY = """
            WHERE kind=#{kind} AND upstream_user_id=#{userId} AND store_id=#{storeId}
              AND cache_digest=UNHEX(SHA2(CAST(CAST(#{key} AS JSON) AS CHAR CHARACTER SET utf8mb4), 256))
              AND cache_key=CAST(#{key} AS JSON)
            """;

    @Select(databaseId = "mysql", value = "SELECT payload, fetched_at FROM manyibao_business_cache " + MYSQL_KEY)
    @Select("""
        SELECT payload::text, fetched_at FROM manyibao_business_cache
        WHERE kind=#{kind} AND upstream_user_id=#{userId} AND store_id=#{storeId} AND cache_key=CAST(#{key} AS jsonb)
        """)
    ManyibaoBusinessCache.Entry find(
            @Param("kind") String kind,
            @Param("userId") String userId,
            @Param("storeId") String storeId,
            @Param("key") String key);

    @Insert(databaseId = "mysql", value = """
        INSERT INTO manyibao_business_cache(kind, upstream_user_id, store_id, cache_key, payload)
        VALUES (#{kind}, #{userId}, #{storeId}, CAST(#{key} AS JSON), #{payload}) AS incoming
        ON DUPLICATE KEY UPDATE
            payload=IF(manyibao_business_cache.cache_key=incoming.cache_key, incoming.payload, manyibao_business_cache.payload),
            fetched_at=IF(manyibao_business_cache.cache_key=incoming.cache_key, CURRENT_TIMESTAMP(6), manyibao_business_cache.fetched_at)
        """)
    @Insert("""
        INSERT INTO manyibao_business_cache(kind, upstream_user_id, store_id, cache_key, payload)
        VALUES (#{kind}, #{userId}, #{storeId}, CAST(#{key} AS jsonb), CAST(#{payload} AS jsonb))
        ON CONFLICT (kind, upstream_user_id, store_id, cache_key) DO UPDATE
        SET payload=EXCLUDED.payload, fetched_at=EXCLUDED.fetched_at
        """)
    void save(
            @Param("kind") String kind,
            @Param("userId") String userId,
            @Param("storeId") String storeId,
            @Param("key") String key,
            @Param("payload") String payload);

    @Delete(databaseId = "mysql", value = "DELETE FROM manyibao_business_cache " + MYSQL_KEY)
    @Delete("""
        DELETE FROM manyibao_business_cache
        WHERE kind=#{kind} AND upstream_user_id=#{userId} AND store_id=#{storeId} AND cache_key=CAST(#{key} AS jsonb)
        """)
    void delete(
            @Param("kind") String kind,
            @Param("userId") String userId,
            @Param("storeId") String storeId,
            @Param("key") String key);
}
