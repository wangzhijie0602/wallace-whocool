package com.wallace.whocool.mapper;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface DemandRecordMapper {
    @Select(value = """
        INSERT INTO demand_records(owner_id, account_id, start_date, end_date, name, order_count, line_count, snapshot)
        VALUES (#{owner}, #{account}, #{start}, #{end}, #{name}, #{orders}, #{lines}, CAST(#{snapshot} AS jsonb))
        RETURNING id
        """, affectData = true)
    @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
    long save(
            @Param("owner") long owner,
            @Param("account") long account,
            @Param("start") LocalDate start,
            @Param("end") LocalDate end,
            @Param("name") String name,
            @Param("orders") int orders,
            @Param("lines") int lines,
            @Param("snapshot") String snapshot);

    @Select("SELECT count(*) FROM demand_records WHERE owner_id=#{owner} AND account_id=#{account}")
    long count(@Param("owner") long owner, @Param("account") long account);

    record History(long id, String name, long version, OffsetDateTime savedAt, LocalDate startDate,
                   LocalDate endDate, int orderCount, int lineCount, String dates) { }

    List<History> list(
            @Param("owner") long owner,
            @Param("account") long account,
            @Param("limit") int limit,
            @Param("offset") long offset);

    History rename(
            @Param("name") String name,
            @Param("owner") long owner,
            @Param("account") long account,
            @Param("id") long id,
            @Param("version") long version);

    @Select("SELECT snapshot FROM demand_records WHERE owner_id=#{owner} AND account_id=#{account} AND id=#{id}")
    String snapshot(@Param("owner") long owner, @Param("account") long account, @Param("id") long id);

    @Select("""
        SELECT EXISTS(SELECT 1 FROM demand_records WHERE owner_id=#{owner} AND account_id=#{account} AND id=#{id})
        """)
    Boolean exists(@Param("owner") long owner, @Param("account") long account, @Param("id") long id);

    @Delete("DELETE FROM demand_records WHERE owner_id=#{owner} AND account_id=#{account} AND id=#{id}")
    int delete(@Param("owner") long owner, @Param("account") long account, @Param("id") long id);
}
