package com.wallace.whocool.mapper;

import com.wallace.whocool.vo.SalesModels;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface SalesRecordMapper {
    record DetailRow(String id, LocalDate startDate, LocalDate endDate, OffsetDateTime fetchedAt,
                     int lineCount, String name, long version, String raw) {
        public SalesModels.Record summary() {
            return new SalesModels.Record(id, startDate, endDate, fetchedAt, lineCount, name, version);
        }
    }

    /** 两期相交记录按整段匹配分类，跨越分界的记录只计一次。无完整基期时 previousId 为空。 */
    record Coverage(int currentCount, int previousCount, int overlaps, String previousId) { }

    @Select("""
            WITH candidates AS (
                SELECT id, fetched_at, CASE
                    WHEN start_date=#{start} AND end_date=#{end} THEN 'current'
                    WHEN start_date=#{previous} AND end_date=#{start} - 1 THEN 'previous'
                    ELSE 'overlap' END AS kind
                FROM sales_records WHERE owner_id=#{owner} AND account_id=#{account}
                    AND start_date <= #{end} AND end_date >= #{previous}
            )
            SELECT count(*) FILTER (WHERE kind='current') AS current_count,
                   count(*) FILTER (WHERE kind='previous') AS previous_count,
                   count(*) FILTER (WHERE kind='overlap') AS overlaps,
                   (SELECT id FROM candidates WHERE kind='previous' ORDER BY fetched_at DESC, id DESC LIMIT 1) AS previous_id
            FROM candidates
            """)
    Coverage coverage(@Param("owner") long owner, @Param("account") long account,
            @Param("previous") LocalDate previous, @Param("start") LocalDate start, @Param("end") LocalDate end);

    /** 只匹配完整同期原件，重复获取取最新一份，无记录时返回空。 */
    @Select("""
            SELECT id FROM sales_records WHERE owner_id=#{owner} AND account_id=#{account}
                AND start_date=#{start} AND end_date=#{end} ORDER BY fetched_at DESC, id DESC LIMIT 1
            """)
    String latestPeriod(@Param("owner") long owner, @Param("account") long account,
            @Param("start") LocalDate start, @Param("end") LocalDate end);

    record Ingredient(String code, String status, String materialCode, String materialName,
                      String unit, BigDecimal quantity) { }

    record Product(String code, String name) { }

    @Insert("""
        INSERT INTO sales_records(id,owner_id,account_id,start_date,end_date,fetched_at,line_count,raw_response_json,name)
        VALUES(#{id},#{owner},#{account},#{start},#{end},#{fetchedAt},#{lines},#{raw},#{name})
        """)
    int save(
            @Param("id") String id,
            @Param("owner") long owner,
            @Param("account") long account,
            @Param("start") LocalDate start,
            @Param("end") LocalDate end,
            @Param("fetchedAt") OffsetDateTime fetchedAt,
            @Param("lines") int lines,
            @Param("raw") String raw,
            @Param("name") String name);

    @Select("SELECT count(*) FROM sales_records WHERE owner_id=#{owner} AND account_id=#{account}")
    long count(@Param("owner") long owner, @Param("account") long account);

    @Select("""
        SELECT id, start_date, end_date, fetched_at, line_count, name, version
        FROM sales_records WHERE owner_id=#{owner} AND account_id=#{account}
        ORDER BY fetched_at DESC, id DESC LIMIT #{limit} OFFSET #{offset}
        """)
    List<SalesModels.Record> list(
            @Param("owner") long owner,
            @Param("account") long account,
            @Param("limit") int limit,
            @Param("offset") long offset);

    @Select("""
        SELECT id, start_date, end_date, fetched_at, line_count, name, version,raw_response_json
        FROM sales_records
        WHERE owner_id=#{owner} AND account_id=#{account} AND id=#{id}
        """)
    DetailRow detail(@Param("owner") long owner, @Param("account") long account, @Param("id") String id);

    @Select(value = """
        UPDATE sales_records
        SET name=#{name},version=version+1
        WHERE owner_id=#{owner} AND account_id=#{account} AND id=#{id} AND version=#{version}
        RETURNING id, start_date, end_date, fetched_at, line_count, name, version
        """, affectData = true)
    @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
    SalesModels.Record rename(
            @Param("name") String name,
            @Param("owner") long owner,
            @Param("account") long account,
            @Param("id") String id,
            @Param("version") long version);

    @Select("SELECT count(*) FROM sales_records WHERE owner_id=#{owner} AND account_id=#{account} AND id=#{id}")
    long countById(@Param("owner") long owner, @Param("account") long account, @Param("id") String id);

    @Delete("DELETE FROM sales_records WHERE owner_id=#{owner} AND account_id=#{account} AND id=#{id}")
    int delete(@Param("owner") long owner, @Param("account") long account, @Param("id") String id);

    int insertProducts(@Param("products") List<Product> products);

    List<Ingredient> ingredients(@Param("codes") List<String> codes);
}
