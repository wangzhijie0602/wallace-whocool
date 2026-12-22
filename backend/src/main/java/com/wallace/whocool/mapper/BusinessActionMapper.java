package com.wallace.whocool.mapper;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.*;

/** 预览即审计凭据，确认只接受凭据编号，不接受客户端重新提交的操作参数。 */
@Mapper
public interface BusinessActionMapper {
    /** 过期状态由数据库时间推导，重复读取不会延长确认期限。 */
    record Action(UUID id, long accountId, String username, OffsetDateTime accountUpdatedAt, String module,
            String operation, String targetId, long targetVersion, String period, String beforeValue, String afterValue,
            String state, OffsetDateTime createdAt, OffsetDateTime expiresAt, OffsetDateTime decidedAt) { }

    String PREFIX = """
            SELECT id,account_id,username,account_updated_at,module,operation,target_id,target_version,period,
                   before_value,after_value,
                   CASE WHEN state='PENDING' AND expires_at <=
            """;
    String SUFFIX = """
                    THEN 'EXPIRED' ELSE state END AS state,
                   created_at,expires_at,decided_at
            FROM ai_business_actions WHERE owner_id=#{owner} AND account_id=#{account}
            """;

    String SELECT = PREFIX + "clock_timestamp()" + SUFFIX;
    String MYSQL_SELECT = PREFIX + "CURRENT_TIMESTAMP(6)" + SUFFIX;

    @Insert("""
            INSERT INTO ai_business_actions(id,owner_id,account_id,username,account_updated_at,module,operation,
                target_id,target_version,period,before_value,after_value)
            VALUES(#{a.id},#{owner},#{a.accountId},#{a.username},#{a.accountUpdatedAt},#{a.module},#{a.operation},
                #{a.targetId},#{a.targetVersion},#{a.period},#{a.beforeValue},#{a.afterValue})
            """)
    void insert(@Param("owner") long owner, @Param("a") Action action);

    /** 同一凭据的确认和取消互斥，调用方须先锁定门店。 */
    @Select(databaseId = "mysql", value = MYSQL_SELECT + " AND id=#{id} FOR UPDATE")
    @Select(SELECT + " AND id=#{id} FOR UPDATE")
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    Action lock(@Param("owner") long owner, @Param("account") long account, @Param("id") UUID id);

    /** 业务写入与状态变更在同一事务提交。 */
    @Update(databaseId = "mysql", value = """
            UPDATE ai_business_actions SET state=#{state},decided_at=CURRENT_TIMESTAMP(6)
            WHERE owner_id=#{owner} AND account_id=#{account} AND id=#{id} AND state='PENDING'
            """)
    @Update("""
            UPDATE ai_business_actions SET state=#{state},decided_at=clock_timestamp()
            WHERE owner_id=#{owner} AND account_id=#{account} AND id=#{id} AND state='PENDING'
            """)
    int finish(@Param("owner") long owner, @Param("account") long account, @Param("id") UUID id, @Param("state") String state);

    @Select(databaseId = "mysql", value = MYSQL_SELECT + " ORDER BY created_at DESC,id LIMIT 20")
    @Select(SELECT + " ORDER BY created_at DESC,id LIMIT 20")
    List<Action> recent(@Param("owner") long owner, @Param("account") long account);
}
