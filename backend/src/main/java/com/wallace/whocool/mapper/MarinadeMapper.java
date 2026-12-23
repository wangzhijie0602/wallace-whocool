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
import org.apache.ibatis.annotations.Update;

@Mapper
public interface MarinadeMapper {
    record DetailRow(UUID id, LocalDate startDate, LocalDate endDate, OffsetDateTime savedAt,
                     long lineCount, String name, long version, String dailySales) {
        public MarinadeModels.Record summary() {
            return new MarinadeModels.Record(id, startDate, endDate, savedAt, lineCount, name, version);
        }
    }

    @Insert(databaseId = "mysql", value = """
        INSERT INTO marinade_sales_records (id, owner_id, account_id, start_date, end_date, saved_at, line_count, name,
               daily_sales_json)
        VALUES (#{id}, #{owner}, #{account}, #{start}, #{end}, #{savedAt}, #{lineCount}, #{name}, #{sales})
        """)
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
        SELECT id, start_date, end_date, saved_at, line_count, name, version, daily_sales_json AS daily_sales
        FROM marinade_sales_records
        WHERE owner_id=#{owner} AND account_id=#{account} AND id=#{id}
        """)
    DetailRow detail(@Param("owner") long owner, @Param("account") long account, @Param("id") UUID id);

    /** 仅更新所属账号的指定版本，影响零行表示记录缺失或版本已经变化。 */
    @Update("""
        UPDATE marinade_sales_records SET name=#{name}, version=version+1
        WHERE owner_id=#{owner} AND account_id=#{account} AND id=#{id} AND version=#{version}
        """)
    int rename(
            @Param("name") String name,
            @Param("owner") long owner,
            @Param("account") long account,
            @Param("id") UUID id,
            @Param("version") long version);

    /** 改名事务内仅回查摘要，避免读取整年的逐日销量。 */
    @Select("""
        SELECT id, start_date, end_date, saved_at, line_count, name, version
        FROM marinade_sales_records
        WHERE owner_id=#{owner} AND account_id=#{account} AND id=#{id}
        """)
    MarinadeModels.Record summary(@Param("owner") long owner, @Param("account") long account, @Param("id") UUID id);

    @Delete("DELETE FROM marinade_sales_records WHERE owner_id=#{owner} AND account_id=#{account} AND id=#{id}")
    int delete(@Param("owner") long owner, @Param("account") long account, @Param("id") UUID id);

    @Select("""
        SELECT rows_json FROM daily_sales_cache
        WHERE account_id=#{account} AND owner_id=#{owner} AND sales_date=#{date}
        """)
    String dailySales(@Param("account") long account, @Param("owner") long owner, @Param("date") LocalDate date);

    /** 并发写入失败后在账号锁内读取已落库的销量，绕开事务旧快照和会话缓存。 */
    @Select("""
        SELECT rows_json FROM daily_sales_cache
        WHERE account_id=#{account} AND owner_id=#{owner} AND sales_date=#{date} FOR UPDATE
        """)
    @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
    String lockedDay(@Param("account") long account, @Param("owner") long owner, @Param("date") LocalDate date);

    /**
     * 调用方先锁定所属账号。同一日期仅首次写入返回 1，重复返回 0。
     * MySQL 的无变化更新也可能返回 1，因此通过左连接排除已缓存的日期。
     */
    @Insert(databaseId = "mysql", value = """
        INSERT INTO daily_sales_cache (account_id, owner_id, sales_date, rows_json)
        SELECT a.id, a.owner_id, #{date}, #{rows}
        FROM manyibao_accounts a
        LEFT JOIN daily_sales_cache c ON c.account_id=a.id AND c.owner_id=a.owner_id AND c.sales_date=#{date}
        WHERE a.id=#{account} AND a.owner_id=#{owner} AND c.account_id IS NULL
        """)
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
