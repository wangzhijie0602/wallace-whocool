package com.wallace.whocool.mapper;

import com.wallace.whocool.vo.WorkHoursModels;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface WorkHoursMapper {
    record DetailRow(String id, String name, long version, String sourceFilename, LocalDate startDate,
                     LocalDate endDate, int recordCount, int employeeCount, double totalHours, double nightHours,
                     double tripleHours, int subsidyDays, int anomalyCount, OffsetDateTime createdAt, OffsetDateTime updatedAt,
                     String calculation, String rates, long ratesVersion, BigDecimal subsidy) {
        public WorkHoursModels.Record summary() {
            return new WorkHoursModels.Record(id, name, version, sourceFilename, startDate, endDate, recordCount, employeeCount,
                totalHours, nightHours, tripleHours, subsidyDays, anomalyCount, createdAt, updatedAt);
        }
    }

    int create(
            @Param("owner") long owner,
            @Param("record") WorkHoursModels.Record record,
            @Param("bytes") byte[] bytes,
            @Param("calculation") String calculation);

    @Select("SELECT count(*) FROM work_hours_records WHERE owner_id=#{owner}")
    long count(@Param("owner") long owner);

    @Select("""
        SELECT id,name,version,source_filename,start_date,end_date,record_count,employee_count,total_hours,night_hours,
               triple_hours,subsidy_days,anomaly_count,created_at,updated_at
        FROM work_hours_records
        WHERE owner_id=#{owner}
        ORDER BY updated_at DESC, id DESC LIMIT #{limit} OFFSET #{offset}
        """)
    List<WorkHoursModels.Record> list(
            @Param("owner") long owner,
            @Param("limit") int limit,
            @Param("offset") long offset);

    @Select("""
        SELECT id,name,version,source_filename,start_date,end_date,record_count,employee_count,total_hours,night_hours,
               triple_hours,subsidy_days,anomaly_count,created_at,updated_at,calculation_json,hourly_rates,
               hourly_rates_version,subsidy_standard
        FROM work_hours_records
        WHERE owner_id=#{owner} AND id=#{id}
        """)
    DetailRow detail(@Param("owner") long owner, @Param("id") String id);

    /** 时薪和补贴共用计薪版本，独立于名称版本。MySQL 由 JSON 列校验绑定的数组。 */
    @Update(databaseId = "mysql", value = """
        UPDATE work_hours_records
        SET hourly_rates=#{rates},subsidy_standard=#{subsidy},hourly_rates_version=hourly_rates_version+1,
               updated_at=#{now}
        WHERE owner_id=#{owner} AND id=#{id} AND hourly_rates_version=#{version}
        """)
    @Update("""
        UPDATE work_hours_records
        SET hourly_rates=#{rates}::jsonb,subsidy_standard=#{subsidy},hourly_rates_version=hourly_rates_version+1,
               updated_at=#{now}
        WHERE owner_id=#{owner} AND id=#{id} AND hourly_rates_version=#{version}
        """)
    int saveRates(
            @Param("rates") String rates,
            @Param("subsidy") BigDecimal subsidy,
            @Param("now") OffsetDateTime now,
            @Param("owner") long owner,
            @Param("id") String id,
            @Param("version") long version);

    /** 仅更新当前用户的匹配版本，返回受影响行数。 */
    @Update("""
        UPDATE work_hours_records
        SET name=#{name},version=version+1,updated_at=#{now}
        WHERE owner_id=#{owner} AND id=#{id} AND version=#{version}
        """)
    int rename(
            @Param("name") String name,
            @Param("now") OffsetDateTime now,
            @Param("owner") long owner,
            @Param("id") String id,
            @Param("version") long version);

    /** 改名后只回查摘要，避免传输考勤原件、打卡明细或时薪。 */
    @Select("""
        SELECT id,name,version,source_filename,start_date,end_date,record_count,employee_count,total_hours,night_hours,
               triple_hours,subsidy_days,anomaly_count,created_at,updated_at
        FROM work_hours_records WHERE owner_id=#{owner} AND id=#{id}
        """)
    WorkHoursModels.Record summary(@Param("owner") long owner, @Param("id") String id);

    @Delete("DELETE FROM work_hours_records WHERE owner_id=#{owner} AND id=#{id} AND version=#{version}")
    int delete(@Param("owner") long owner, @Param("id") String id, @Param("version") long version);

    @Select("SELECT count(*) FROM work_hours_records WHERE owner_id=#{owner} AND id=#{id}")
    long countById(@Param("owner") long owner, @Param("id") String id);
}
