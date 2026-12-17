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

    /** 只读取要货汇总，不把台账、联系方式等传给分析服务。 */
    record AnalysisRow(long version, LocalDate start, LocalDate end, String summary) {
        /** 返回包含首尾配送日的快照日期范围。 */
        public String period() {
            return start + " 至 " + end;
        }
    }

    String ANALYSIS = "SELECT version,start_date,end_date,(snapshot->'summary')::text FROM demand_records "
            + "WHERE owner_id=#{owner} AND account_id=#{account} ";

    @Select(ANALYSIS + "AND id=#{id}")
    AnalysisRow analysis(@Param("owner") long owner, @Param("account") long account, @Param("id") long id);

    /** 配送日期不连续，取早于本期且跨度相同的最近一份，重复保存按时间和主键降序取一份。 */
    @Select(ANALYSIS + """
            AND end_date < #{start} AND end_date - start_date = #{days}
            ORDER BY end_date DESC, saved_at DESC, id DESC LIMIT 1
            """)
    AnalysisRow previous(@Param("owner") long owner, @Param("account") long account,
            @Param("start") LocalDate start, @Param("days") long days);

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
