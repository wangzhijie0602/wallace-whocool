package com.wallace.whocool.mapper;

import com.wallace.whocool.vo.ScheduleModels;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface ScheduleMapper {
    record DetailRow(String id, String name, long version, LocalDate startDate, LocalDate endDate,
                     String status, int employeeCount, int assignedDays, int plannedMinutes,
                     OffsetDateTime createdAt, OffsetDateTime updatedAt, String content) {
        public ScheduleModels.Summary summary() {
            return new ScheduleModels.Summary(id, name, version, startDate, endDate, status, employeeCount,
                assignedDays, plannedMinutes, createdAt, updatedAt);
        }
    }

    @Select("SELECT count(*) FROM staff_schedules WHERE owner_id=#{owner}")
    long count(@Param("owner") long owner);

    @Select("""
        SELECT id,name,version,start_date,end_date,status,employee_count,assigned_days,planned_minutes,created_at,
               updated_at
        FROM staff_schedules
        WHERE owner_id=#{owner}
        ORDER BY updated_at DESC, id DESC LIMIT #{limit} OFFSET #{offset}
        """)
    List<ScheduleModels.Summary> list(
            @Param("owner") long owner,
            @Param("limit") int limit,
            @Param("offset") long offset);

    @Select("""
        SELECT id,name,version,start_date,end_date,status,employee_count,assigned_days,planned_minutes,created_at,
               updated_at,content_json
        FROM staff_schedules
        WHERE owner_id=#{owner} AND id=#{id}
        """)
    DetailRow detail(@Param("owner") long owner, @Param("id") String id);

    @Insert("""
        INSERT INTO staff_schedules(id,owner_id,name,start_date,end_date,status,employee_count,assigned_days,
               planned_minutes,content_json,created_at,updated_at)
        VALUES(#{id},#{owner},#{name},#{start},#{end},'DRAFT',#{employees},#{days},#{minutes},#{content},#{now},#{now})
        """)
    int create(
            @Param("id") String id,
            @Param("owner") long owner,
            @Param("name") String name,
            @Param("start") LocalDate start,
            @Param("end") LocalDate end,
            @Param("employees") int employees,
            @Param("days") int days,
            @Param("minutes") int minutes,
            @Param("content") String content,
            @Param("now") OffsetDateTime now);

    @Update("""
        UPDATE staff_schedules
        SET name=#{name},status=#{status},employee_count=#{employees},assigned_days=#{days},planned_minutes=#{minutes},
               content_json=#{content},version=version+1,updated_at=#{now}
        WHERE owner_id=#{owner} AND id=#{id} AND version=#{version}
        """)
    int save(
            @Param("name") String name,
            @Param("status") String status,
            @Param("employees") int employees,
            @Param("days") int days,
            @Param("minutes") int minutes,
            @Param("content") String content,
            @Param("now") OffsetDateTime now,
            @Param("owner") long owner,
            @Param("id") String id,
            @Param("version") long version);

    @Delete("DELETE FROM staff_schedules WHERE owner_id=#{owner} AND id=#{id} AND version=#{version}")
    int delete(@Param("owner") long owner, @Param("id") String id, @Param("version") long version);

    @Select("SELECT count(*) FROM staff_schedules WHERE owner_id=#{owner} AND id=#{id}")
    long countById(@Param("owner") long owner, @Param("id") String id);
}
