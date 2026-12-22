package com.wallace.whocool.mapper;

import com.wallace.whocool.service.BackgroundTaskService;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface BackgroundTaskMapper {
    @Select("""
        SELECT id FROM background_tasks
        WHERE owner_id=#{owner} AND account_id=#{account} AND kind=#{kind} AND request=CAST(#{payload} AS jsonb)
            AND status IN ('QUEUED', 'RUNNING')
        ORDER BY created_at LIMIT 1
        """)
    UUID activeId(
            @Param("owner") long owner,
            @Param("account") long account,
            @Param("kind") String kind,
            @Param("payload") String payload);

    record DailyTask(UUID id, String status) { }

    /** 在门店锁内串行复用回执，并与过期清理、执行结束互斥。 */
    @Select(value = """
            SELECT id, status FROM background_tasks
            WHERE owner_id=#{owner} AND account_id=#{account} AND kind='AI_DAILY'
                AND request=CAST(#{payload} AS jsonb) FOR UPDATE
            """, affectData = true)
    @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
    DailyTask dailyTask(@Param("owner") long owner, @Param("account") long account, @Param("payload") String payload);

    /** 原位重排终态任务。清理上轮内容和租约，保留消息主键，领取时生成新的执行令牌。 */
    @Update("""
            UPDATE background_tasks SET status='QUEUED', created_at=CURRENT_TIMESTAMP, finished_at=NULL,
                read_at=NULL, result=NULL, result_ref=NULL, lease_until=NULL, execution_token=NULL, recovered=false,
                error_status=NULL, error_code=NULL, error_message=NULL
            WHERE id=#{id} AND kind='AI_DAILY' AND status IN ('FAILED','SUCCEEDED')
            """)
    int requeueDaily(@Param("id") UUID id);

    @Select("SELECT count(*) FROM background_tasks WHERE account_id=#{account} AND status IN ('QUEUED', 'RUNNING')")
    Integer activeCount(@Param("account") long account);

    /** 同一事务内的总量检查和插入共用该锁，禁止从缓存复用锁查询。 */
    @Select(value = "SELECT 1 FROM pg_advisory_xact_lock(hashtext(current_schema()), hashtext('background_tasks.capacity'))", affectData = true)
    @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
    Integer lockCapacity();

    @Select("SELECT count(*) FROM background_tasks WHERE status IN ('QUEUED','RUNNING')")
    Integer totalActive();

    @Insert("""
        INSERT INTO background_tasks(id, owner_id, account_id, kind, request)
        VALUES (#{id}, #{owner}, #{account}, #{kind}, CAST(#{payload} AS jsonb))
        """)
    int submit(
            @Param("id") UUID id,
            @Param("owner") long owner,
            @Param("account") long account,
            @Param("kind") String kind,
            @Param("payload") String payload);

    List<BackgroundTaskService.Notice> notices(
            @Param("owner") long owner,
            @Param("includeLedgers") boolean includeLedgers,
            @Param("limit") int limit,
            @Param("kinds") List<String> kinds);

    int markRead(@Param("id") UUID id, @Param("owner") long owner, @Param("kinds") List<String> kinds);

    @Update("""
        UPDATE inventory_ledgers SET notice_read_at=CURRENT_TIMESTAMP
        WHERE id=#{id} AND owner_id=#{owner} AND notice_read_at IS NULL
        """)
    int markLedgerRead(@Param("id") String id, @Param("owner") long owner);

    @Select("""
        SELECT CASE WHEN read_at IS NULL THEN id::text ELSE '' END FROM background_tasks
        WHERE owner_id=#{owner} AND account_id=#{account} AND kind='DEMAND_LEDGER' AND status='SUCCEEDED'
            AND request=CAST(#{request} AS jsonb) AND result=CAST(#{result} AS jsonb)
        ORDER BY finished_at DESC, id DESC LIMIT 1
        """)
    String ledgerReceipt(
            @Param("owner") long owner,
            @Param("account") long account,
            @Param("request") String request,
            @Param("result") String result);

    @Select("""
        SELECT CASE WHEN read_at IS NULL THEN id::text ELSE '' END FROM background_tasks
        WHERE owner_id=#{owner} AND account_id=#{account} AND kind=#{kind} AND status='SUCCEEDED' AND result_ref=#{reference}
            AND (result IS NULL OR CAST(#{snapshot} AS jsonb) IS NULL OR result=CAST(#{snapshot} AS jsonb))
        ORDER BY finished_at DESC, id DESC LIMIT 1
        """)
    String receipt(
            @Param("owner") long owner,
            @Param("account") long account,
            @Param("kind") String kind,
            @Param("reference") String reference,
            @Param("snapshot") String snapshot);

    @Select("""
        SELECT id, execution_token, owner_id, account_id, kind, request::text, status,
               result::text, result_ref, COALESCE(error_status,0), error_code, error_message
        FROM background_tasks
        WHERE id=#{id} AND owner_id=#{owner}
        """)
    BackgroundTaskService.Job find(@Param("id") UUID id, @Param("owner") long owner);

    /** 原子领取一个可执行的账号队首，没有可领取任务时返回 null。 */
    BackgroundTaskService.Job claim(@Param("token") UUID token);

    @Update("""
        UPDATE background_tasks SET status='SUCCEEDED', finished_at=CURRENT_TIMESTAMP,
            lease_until=NULL, result=CAST(#{result} AS jsonb), result_ref=#{reference}
        WHERE id=#{id} AND status='RUNNING' AND execution_token=#{token}
        """)
    int succeed(
            @Param("result") String result,
            @Param("reference") String reference,
            @Param("id") UUID id,
            @Param("token") UUID token);

    /** 仅续租本实例仍在执行的非空令牌集合，已过期的租约不可复活。 */
    int renew(@Param("tokens") UUID[] tokens);

    @Select(value = """
        UPDATE background_tasks SET status='QUEUED', lease_until=NULL, execution_token=NULL, recovered=TRUE
        WHERE status='RUNNING' AND lease_until < CURRENT_TIMESTAMP
          AND execution_token IS NOT NULL AND NOT recovered AND kind IN ('INVENTORY_PAGE','INVENTORY_SYNC')
        RETURNING owner_id
        """, affectData = true)
    @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
    List<Long> recover();

    @Select(value = """
        UPDATE background_tasks SET status='FAILED', finished_at=CURRENT_TIMESTAMP, error_status=503,
            lease_until=NULL, error_code='BACKGROUND_TASK_INTERRUPTED', error_message='后台任务中断，请重新发起'
        WHERE status='RUNNING' AND lease_until < CURRENT_TIMESTAMP
          AND (execution_token IS NULL OR recovered OR kind NOT IN ('INVENTORY_PAGE','INVENTORY_SYNC'))
        RETURNING owner_id
        """, affectData = true)
    @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
    List<Long> interrupt();

    @Delete("DELETE FROM background_tasks WHERE finished_at < CURRENT_TIMESTAMP - INTERVAL '14 days'")
    int expire();

    @Select(value = """
        SELECT id FROM background_tasks WHERE id=#{id} AND execution_token=#{token} AND status='RUNNING'
            AND lease_until >= CURRENT_TIMESTAMP FOR UPDATE
        """, affectData = true)
    @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
    UUID lockLease(@Param("id") UUID id, @Param("token") UUID token);

    @Update("""
        UPDATE background_tasks SET status='FAILED', finished_at=CURRENT_TIMESTAMP,
            lease_until=NULL, error_status=#{status}, error_code=#{code}, error_message=#{message}
        WHERE id=#{id} AND status='RUNNING' AND execution_token=#{token}
        """)
    int fail(
            @Param("status") int status,
            @Param("code") String code,
            @Param("message") String message,
            @Param("id") UUID id,
            @Param("token") UUID token);
}
