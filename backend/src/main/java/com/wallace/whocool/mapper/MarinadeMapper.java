package com.wallace.whocool.mapper;

import com.wallace.whocool.vo.MarinadeModels;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface MarinadeMapper {
    record DetailRow(UUID id, LocalDate startDate, LocalDate endDate, OffsetDateTime savedAt,
                     long lineCount, String name, long version, String dailySales) {
        public MarinadeModels.Record summary() {
            return new MarinadeModels.Record(id, startDate, endDate, savedAt, lineCount, name, version);
        }
    }

    @Insert("""
        INSERT INTO marinade_sales_records (id, owner_id, account_id, start_date, end_date, saved_at, line_count, name,
               daily_sales_json)
        VALUES (#{id}, #{owner}, #{account}, #{start}, #{end}, #{savedAt}, #{lineCount}, #{name}, CAST(#{sales} AS jsonb))
        """)
    int create(
            @Param("id") UUID id,
            @Param("owner") long owner,
            @Param("account") long account,
            @Param("start") LocalDate start,
            @Param("end") LocalDate end,
            @Param("savedAt") OffsetDateTime savedAt,
            @Param("lineCount") long lineCount,
            @Param("name") String name,
            @Param("sales") String sales);

    @Select("SELECT count(*) FROM marinade_sales_records WHERE owner_id=#{owner} AND account_id=#{account}")
    long count(@Param("owner") long owner, @Param("account") long account);

    @Select("""
        SELECT id, start_date, end_date, saved_at, line_count, name, version
        FROM marinade_sales_records
        WHERE owner_id=#{owner} AND account_id=#{account}
        ORDER BY saved_at DESC,id DESC LIMIT #{limit} OFFSET #{offset}
        """)
    List<MarinadeModels.Record> list(
            @Param("owner") long owner,
            @Param("account") long account,
            @Param("limit") int limit,
            @Param("offset") long offset);

    @Select("""
        SELECT id, start_date, end_date, saved_at, line_count, name, version, daily_sales_json::text
        FROM marinade_sales_records
        WHERE owner_id=#{owner} AND account_id=#{account} AND id=#{id}
        """)
    DetailRow detail(@Param("owner") long owner, @Param("account") long account, @Param("id") UUID id);

    @Select(value = """
        UPDATE marinade_sales_records SET name=#{name}, version=version+1
        WHERE owner_id=#{owner} AND account_id=#{account} AND id=#{id} AND version=#{version}
        RETURNING id, start_date, end_date, saved_at, line_count, name, version
        """, affectData = true)
    @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
    MarinadeModels.Record rename(
            @Param("name") String name,
            @Param("owner") long owner,
            @Param("account") long account,
            @Param("id") UUID id,
            @Param("version") long version);

    @Select("""
        SELECT EXISTS(SELECT 1
        FROM marinade_sales_records
        WHERE owner_id=#{owner} AND account_id=#{account} AND id=#{id})
        """)
    Boolean exists(@Param("owner") long owner, @Param("account") long account, @Param("id") UUID id);

    @Delete("DELETE FROM marinade_sales_records WHERE owner_id=#{owner} AND account_id=#{account} AND id=#{id}")
    int delete(@Param("owner") long owner, @Param("account") long account, @Param("id") UUID id);

    @Select("""
        SELECT rows_json::text FROM daily_sales_cache
        WHERE account_id=#{account} AND owner_id=#{owner} AND sales_date=#{date}
        """)
    String dailySales(@Param("account") long account, @Param("owner") long owner, @Param("date") LocalDate date);

    @Insert("""
        INSERT INTO daily_sales_cache (account_id, owner_id, sales_date, rows_json)
        VALUES (#{account}, #{owner}, #{date}, CAST(#{rows} AS jsonb))
        ON CONFLICT (account_id, owner_id, sales_date) DO NOTHING
        """)
    int cacheDay(
            @Param("account") long account,
            @Param("owner") long owner,
            @Param("date") LocalDate date,
            @Param("rows") String rows);
}
