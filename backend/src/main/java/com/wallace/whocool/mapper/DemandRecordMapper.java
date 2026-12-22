package com.wallace.whocool.mapper;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface DemandRecordMapper {
    /** 每次插入使用独立的 JDBC 主键回填对象，禁止按最大编号推测新记录。 */
    final class GeneratedKey {
        private Long id;

        public Long getId() {
            return id;
        }

        public void setId(Long id) {
            this.id = id;
        }
    }

    /** 仅在插入成功且主键已回填时返回新记录编号，否则回滚外层汇总事务。 */
    default long save(long owner, long account, LocalDate start, LocalDate end, String name,
            int orders, int lines, String snapshot) {
        var key = new GeneratedKey();
        if (insertRecord(key, owner, account, start, end, name, orders, lines, snapshot) != 1 || key.getId() == null) {
            throw new IllegalStateException("要货记录主键回填失败");
        }
        return key.getId();
    }

    int insertRecord(@Param("key") GeneratedKey key,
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

    String MYSQL_ANALYSIS = "SELECT version,start_date,end_date,JSON_EXTRACT(snapshot,'$.summary') AS summary "
            + "FROM demand_records WHERE owner_id=#{owner} AND account_id=#{account} ";

    @Select(databaseId = "mysql", value = MYSQL_ANALYSIS + "AND id=#{id}")
    @Select(ANALYSIS + "AND id=#{id}")
    AnalysisRow analysis(@Param("owner") long owner, @Param("account") long account, @Param("id") long id);

    /** 配送日期不连续，取早于本期且跨度相同的最近一份，重复保存按时间和主键降序取一份。 */
    @Select(databaseId = "mysql", value = MYSQL_ANALYSIS + """
            AND end_date < #{start} AND period_days = #{days}
            ORDER BY end_date DESC, saved_at DESC, id DESC LIMIT 1
            """)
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

    History history(@Param("owner") long owner, @Param("account") long account, @Param("id") long id);

    /** 按版本更新，成功后在同一事务内读取历史摘要。 */
    @Update("""
            UPDATE demand_records SET name=#{name}, version=version+1
            WHERE owner_id=#{owner} AND account_id=#{account} AND id=#{id} AND version=#{version}
            """)
    int rename(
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
