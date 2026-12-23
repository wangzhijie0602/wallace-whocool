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
    @Select(databaseId = "mysql", value = """
        SELECT id FROM background_tasks
        WHERE owner_id=#{owner} AND account_id=#{account} AND kind=#{kind} AND request=CAST(#{payload} AS JSON)
            AND status IN ('QUEUED','RUNNING')
        ORDER BY created_at,id LIMIT 1
        """)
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
    @Select(databaseId = "mysql", value = """
            SELECT id, status FROM background_tasks
            WHERE owner_id=#{owner} AND account_id=#{account} AND kind='AI_DAILY'
                AND daily_key=JSON_UNQUOTE(#{payload}) FOR UPDATE
            """, affectData = true)
    @Select(value = """
            SELECT id, status FROM background_tasks
            WHERE owner_id=#{owner} AND account_id=#{account} AND kind='AI_DAILY'
                AND request=CAST(#{payload} AS jsonb) FOR UPDATE
            """, affectData = true)
    @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
    DailyTask dailyTask(@Param("owner") long owner, @Param("account") long account, @Param("payload") String payload);

    /** 原位重排终态任务。清理上轮内容和租约，保留消息主键，领取时生成新的执行令牌。 */
    @Update("""
            UPDATE background_tasks SET status='QUEUED', created_at=CURRENT_TIMESTAMP(6), finished_at=NULL,
                read_at=NULL, result=NULL, result_ref=NULL, lease_until=NULL, execution_token=NULL, recovered=false,
                error_status=NULL, error_code=NULL, error_message=NULL
            WHERE id=#{id} AND kind='AI_DAILY' AND status IN ('FAILED','SUCCEEDED')
            """)
    int requeueDaily(@Param("id") UUID id);

    @Select("SELECT count(*) FROM background_tasks WHERE account_id=#{account} AND status IN ('QUEUED', 'RUNNING')")
    Integer activeCount(@Param("account") long account);

    /** 同一事务内的总量检查和插入共用该锁，禁止从缓存复用锁查询。 */
    @Select(databaseId = "mysql", value = """
            SELECT 1 FROM application_locks WHERE lock_name='background_tasks.capacity' FOR UPDATE
            """, affectData = true)
    @Select(value = "SELECT 1 FROM pg_advisory_xact_lock(hashtext(current_schema()), hashtext('background_tasks.capacity'))", affectData = true)
    @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
    Integer lockCapacity();

    @Select("SELECT count(*) FROM background_tasks WHERE status IN ('QUEUED','RUNNING')")
    Integer totalActive();

    @Insert(databaseId = "mysql", value = """
        INSERT INTO background_tasks(id, owner_id, account_id, kind, request)
        VALUES (#{id}, #{owner}, #{account}, #{kind}, CAST(#{payload} AS JSON))
        """)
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
        UPDATE inventory_ledgers SET notice_read_at=CURRENT_TIMESTAMP(6)
        WHERE id=#{id} AND owner_id=#{owner} AND notice_read_at IS NULL
        """)
    int markLedgerRead(@Param("id") String id, @Param("owner") long owner);

    String ledgerReceipt(
            @Param("owner") long owner,
            @Param("account") long account,
            @Param("request") String request,
            @Param("result") String result);

    String receipt(
            @Param("owner") long owner,
            @Param("account") long account,
            @Param("kind") String kind,
            @Param("reference") String reference,
            @Param("snapshot") String snapshot);

    @Select("""
        SELECT id, execution_token, owner_id, account_id, kind, request, status,
               result, result_ref, COALESCE(error_status,0), error_code, error_message
        FROM background_tasks
        WHERE id=#{id} AND owner_id=#{owner}
        """)
    BackgroundTaskService.Job find(@Param("id") UUID id, @Param("owner") long owner);

    record Candidate(UUID id, long owner) { }

    /** 必须在同一短事务内锁定队首、更新执行凭证并回查任务。 */
    Candidate lockNext();

    int start(@Param("id") UUID id, @Param("token") UUID token);

    /** 过期或被接管的任务不能写入结果。 */
    int succeed(
            @Param("result") String result,
            @Param("reference") String reference,
            @Param("id") UUID id,
            @Param("token") UUID token);

    /** 仅续租本实例仍在执行的非空令牌集合，已过期的租约不可复活。 */
    int renew(@Param("tokens") UUID[] tokens);

    record Expired(UUID id, long owner, boolean retryable) { }

    /** 锁定有限的过期批次，其他实例可跳过本批，不等待长事务。 */
    List<Expired> lockExpired(@Param("limit") int limit);

    /** 仅更新本事务已锁定的过期行，调用方不得传空集合。 */
    int finishExpired(@Param("ids") List<UUID> ids, @Param("retry") boolean retry);

    @Delete(databaseId = "mysql", value = "DELETE FROM background_tasks WHERE finished_at < CURRENT_TIMESTAMP(6) - INTERVAL 14 DAY")
    @Delete("DELETE FROM background_tasks WHERE finished_at < CURRENT_TIMESTAMP(6) - INTERVAL '14 days'")
    int expire();

    @Select(value = """
        SELECT id FROM background_tasks WHERE id=#{id} AND execution_token=#{token} AND status='RUNNING'
            AND lease_until >= CURRENT_TIMESTAMP(6) FOR UPDATE
        """, affectData = true)
    @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
    UUID lockLease(@Param("id") UUID id, @Param("token") UUID token);

    @Update("""
        UPDATE background_tasks SET status='FAILED', finished_at=CURRENT_TIMESTAMP(6),
            lease_until=NULL, error_status=#{status}, error_code=#{code}, error_message=#{message}
        WHERE id=#{id} AND status='RUNNING' AND execution_token=#{token} AND lease_until >= CURRENT_TIMESTAMP(6)
        """)
    int fail(
            @Param("status") int status,
            @Param("code") String code,
            @Param("message") String message,
            @Param("id") UUID id,
            @Param("token") UUID token);
}
