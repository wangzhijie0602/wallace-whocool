package com.wallace.whocool.mapper;

import com.wallace.whocool.mapper.AiConversationMapper.Scope;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** 提供统一的数据库时刻和用户锁。调用方必须在同一事务完成扣次和登记。 */
@Mapper
public interface AiUsageMapper {
    /** 锁定用户以串行化跨店首次扣次，返回数据库时间。用户已删除时返回空。 */
    @Select("SELECT CURRENT_TIMESTAMP(6) FROM app_users WHERE id=#{owner} FOR UPDATE")
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    OffsetDateTime lockClock(@Param("owner") long owner);

    /** 读取当前额度，尚未建立当日记录时返回空。 */
    @Select("SELECT calls FROM ai_daily_calls WHERE owner_id=#{owner} AND usage_day=#{day} FOR UPDATE")
    Integer calls(@Param("owner") long owner, @Param("day") LocalDate day);

    @Insert("INSERT INTO ai_daily_calls(owner_id,usage_day,calls) VALUES(#{owner},#{day},1)")
    int first(@Param("owner") long owner, @Param("day") LocalDate day);

    @Update("UPDATE ai_daily_calls SET calls=calls+1 WHERE owner_id=#{owner} AND usage_day=#{day} AND calls < #{limit}")
    int increment(@Param("owner") long owner, @Param("day") LocalDate day, @Param("limit") int limit);

    @Insert("""
            INSERT INTO ai_call_usage(id,owner_id,account_id,model,usage_day,started_at)
            VALUES(#{id},#{scope.owner},#{scope.account},#{model},#{day},#{started})
            """)
    int register(@Param("id") UUID id, @Param("scope") Scope scope, @Param("model") String model,
            @Param("day") LocalDate day, @Param("started") OffsetDateTime started);

    /** 仅首次结束生效，输入与输出用量各自允许未知。 */
    @Update("""
            UPDATE ai_call_usage SET input_tokens=#{input}, output_tokens=#{output},
                duration_ms=#{duration}, outcome=#{outcome}
            WHERE id=#{id} AND outcome='RUNNING'
            """)
    int finish(@Param("id") UUID id, @Param("input") Integer input, @Param("output") Integer output,
            @Param("duration") long duration, @Param("outcome") String outcome);

    /** 与消息中断恢复使用相同宽限期。进程退出时无法确认实际耗时和用量。 */
    @Update(databaseId = "mysql", value = """
            UPDATE ai_call_usage SET outcome='INTERRUPTED'
            WHERE outcome='RUNNING' AND started_at < CURRENT_TIMESTAMP(6) - INTERVAL 5 MINUTE
            """)
    @Update("""
            UPDATE ai_call_usage SET outcome='INTERRUPTED'
            WHERE outcome='RUNNING' AND started_at < CURRENT_TIMESTAMP - INTERVAL '5 minutes'
            """)
    int recover();
}
