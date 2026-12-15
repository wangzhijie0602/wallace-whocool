package com.wallace.whocool.mapper;

import com.wallace.whocool.service.ManyibaoBusinessCache;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface ManyibaoBusinessCacheMapper {
    @Select("""
        SELECT payload::text, fetched_at FROM manyibao_business_cache
        WHERE kind=#{kind} AND upstream_user_id=#{userId} AND store_id=#{storeId} AND cache_key=CAST(#{key} AS jsonb)
        """)
    ManyibaoBusinessCache.Entry find(
            @Param("kind") String kind,
            @Param("userId") String userId,
            @Param("storeId") String storeId,
            @Param("key") String key);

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
