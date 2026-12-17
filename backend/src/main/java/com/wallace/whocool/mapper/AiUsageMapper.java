package com.wallace.whocool.mapper;

import com.wallace.whocool.mapper.AiConversationMapper.Scope;
import java.util.UUID;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/** 按数据库的北京时间统一计算业务日，避免不同实例的时钟和时区影响扣减。 */
@Mapper
public interface AiUsageMapper {
    /** 在一条语句内竞争用户当日额度并登记调用。超限返回 0，登记失败整体回滚。 */
    @Insert("""
            WITH reserved AS (
                INSERT INTO ai_daily_calls(owner_id, usage_day, calls)
                VALUES (#{scope.owner}, ((CURRENT_TIMESTAMP AT TIME ZONE 'Asia/Shanghai')
                    - #{resetMinute} * INTERVAL '1 minute')::date, 1)
                ON CONFLICT (owner_id, usage_day) DO UPDATE SET calls = ai_daily_calls.calls + 1
                WHERE ai_daily_calls.calls < #{limit}
                RETURNING owner_id, usage_day
            )
            INSERT INTO ai_call_usage(id, owner_id, account_id, model, usage_day)
            SELECT #{id}, owner_id, #{scope.account}, #{model}, usage_day FROM reserved
            """)
    int reserve(@Param("id") UUID id, @Param("scope") Scope scope, @Param("model") String model,
            @Param("limit") int limit, @Param("resetMinute") int resetMinute);

    /** 仅首次结束生效，输入与输出用量各自允许未知。 */
    @Update("""
            UPDATE ai_call_usage SET input_tokens=#{input}, output_tokens=#{output},
                duration_ms=#{duration}, outcome=#{outcome}
            WHERE id=#{id} AND outcome='RUNNING'
            """)
    int finish(@Param("id") UUID id, @Param("input") Integer input, @Param("output") Integer output,
            @Param("duration") long duration, @Param("outcome") String outcome);

    /** 与消息中断恢复使用相同宽限期。进程退出时无法确认实际耗时和用量。 */
    @Update("""
            UPDATE ai_call_usage SET outcome='INTERRUPTED'
            WHERE outcome='RUNNING' AND started_at < CURRENT_TIMESTAMP - INTERVAL '5 minutes'
            """)
    int recover();
}
