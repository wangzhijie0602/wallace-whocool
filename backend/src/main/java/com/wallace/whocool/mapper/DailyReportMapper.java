package com.wallace.whocool.mapper;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 限定当前用户与账号。区间快照不能拆成日数据，同日多份只选最新一份。 */
@Mapper
public interface DailyReportMapper {
    record Source(String id, OffsetDateTime time) { }

    String DAY = " WHERE owner_id=#{owner} AND account_id=#{account} AND start_date=#{day} AND end_date=#{day} ";
    String LATEST = " ORDER BY saved_at DESC,id DESC LIMIT 1";

    @Select("SELECT id::text,saved_at FROM demand_records" + DAY + LATEST)
    Source demand(@Param("owner") long owner, @Param("account") long account, @Param("day") LocalDate day);

    @Select("SELECT id::text,saved_at FROM scrap_records" + DAY + LATEST)
    Source scrap(@Param("owner") long owner, @Param("account") long account, @Param("day") LocalDate day);

    @Select("""
            SELECT id,updated_at FROM inventory_ledgers
            WHERE owner_id=#{owner} AND account_id=#{account} AND inventory_date=#{day}
            ORDER BY updated_at DESC,id DESC LIMIT 1
            """)
    Source inventory(@Param("owner") long owner, @Param("account") long account, @Param("day") LocalDate day);
}
