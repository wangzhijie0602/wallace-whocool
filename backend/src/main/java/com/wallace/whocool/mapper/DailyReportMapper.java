package com.wallace.whocool.mapper;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 限定当前用户与账号。区间快照不能拆成日数据，同段多份只选最新一份。 */
@Mapper
public interface DailyReportMapper {
    record Source(String id, OffsetDateTime time) { }

    String PERIOD = " WHERE owner_id=#{owner} AND account_id=#{account} AND start_date=#{start} AND end_date=#{end} ";
    String LATEST = " ORDER BY saved_at DESC,id DESC LIMIT 1";

    /** 日报仅匹配完整单日要货记录。 */
    default Source demand(long owner, long account, LocalDate day) {
        return demandPeriod(owner, account, day, day);
    }

    /** 仅取完整同段的最新要货快照，不拆分或拼接区间。 */
    @Select(databaseId = "mysql", value = "SELECT CAST(id AS CHAR),saved_at FROM demand_records" + PERIOD + LATEST)
    @Select("SELECT id::text,saved_at FROM demand_records" + PERIOD + LATEST)
    Source demandPeriod(@Param("owner") long owner, @Param("account") long account,
            @Param("start") LocalDate start, @Param("end") LocalDate end);

    /** 日报仅匹配完整单日报废记录。 */
    default Source scrap(long owner, long account, LocalDate day) {
        return scrapPeriod(owner, account, day, day);
    }

    /** 仅取完整同段的最新报废快照。 */
    @Select(databaseId = "mysql", value = "SELECT CAST(id AS CHAR),saved_at FROM scrap_records" + PERIOD + LATEST)
    @Select("SELECT id::text,saved_at FROM scrap_records" + PERIOD + LATEST)
    Source scrapPeriod(@Param("owner") long owner, @Param("account") long account,
            @Param("start") LocalDate start, @Param("end") LocalDate end);

    @Select("""
            SELECT id,updated_at FROM inventory_ledgers
            WHERE owner_id=#{owner} AND account_id=#{account} AND inventory_date=#{day}
            ORDER BY updated_at DESC,id DESC LIMIT 1
            """)
    Source inventory(@Param("owner") long owner, @Param("account") long account, @Param("day") LocalDate day);
}
