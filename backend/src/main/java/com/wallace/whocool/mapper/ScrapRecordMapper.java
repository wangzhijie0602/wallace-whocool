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
public interface ScrapRecordMapper {
    /** 仅在插入成功且主键已回填时返回新记录编号，否则回滚外层汇总事务。 */
    default long save(long owner, long account, String name, LocalDate start, LocalDate end,
            int orders, int lines, String snapshot) {
        var key = new GeneratedKey();
        if (insertRecord(key, owner, account, start, end, name, orders, lines, snapshot) != 1 || key.getId() == null) {
            throw new IllegalStateException("报废记录主键回填失败");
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

    @Select("SELECT count(*) FROM scrap_records WHERE owner_id=#{owner} AND account_id=#{account}")
    long count(@Param("owner") long owner, @Param("account") long account);

    /** 分析同时读取快照和版本，避免重命名后仍使用旧版本。 */
    record AnalysisRow(long version, LocalDate start, LocalDate end, String snapshot) { }

    @Select("""
            SELECT version, start_date, end_date, snapshot FROM scrap_records
            WHERE owner_id=#{owner} AND account_id=#{account} AND id=#{id}
            """)
    AnalysisRow analysis(@Param("owner") long owner, @Param("account") long account, @Param("id") long id);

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
            UPDATE scrap_records SET name=#{name}, version=version+1
            WHERE owner_id=#{owner} AND account_id=#{account} AND id=#{id} AND version=#{version}
            """)
    int rename(
            @Param("name") String name,
            @Param("owner") long owner,
            @Param("account") long account,
            @Param("id") long id,
            @Param("version") long version);

    @Select("SELECT snapshot FROM scrap_records WHERE owner_id=#{owner} AND account_id=#{account} AND id=#{id}")
    String snapshot(@Param("owner") long owner, @Param("account") long account, @Param("id") long id);

    @Select("""
        SELECT EXISTS(SELECT 1 FROM scrap_records WHERE owner_id=#{owner} AND account_id=#{account} AND id=#{id})
        """)
    Boolean exists(@Param("owner") long owner, @Param("account") long account, @Param("id") long id);

    @Delete("DELETE FROM scrap_records WHERE owner_id=#{owner} AND account_id=#{account} AND id=#{id}")
    int delete(@Param("owner") long owner, @Param("account") long account, @Param("id") long id);
}
