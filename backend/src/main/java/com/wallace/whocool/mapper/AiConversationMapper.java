package com.wallace.whocool.mapper;

import com.wallace.whocool.vo.AiHistory.Summary;
import com.wallace.whocool.vo.AiHistory.Turn;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** 先按完整归属校验会话并锁定，再在同一事务内按内部主键操作消息。 */
@Mapper
public interface AiConversationMapper {
    /** 门店业务使用已授权账号。跨店和非门店解读以 0 计量，不建立单店会话。 */
    record Scope(long owner, long account, String module, List<Long> comparisonAccounts) {
        /** 普通业务保持原有单店范围。多店清单仅供请求内工具复核，不写入会话。 */
        public Scope(long owner, long account, String module) {
            this(owner, account, module, List.of());
        }
    }

    /** 锁定后比较业务版本和摘要，防止配方发生变化后混用旧上下文。 */
    record Snapshot(String recordId, long version, String facts) { }

    String VISIBLE = " FROM ai_conversations WHERE owner_id=#{scope.owner} AND account_id=#{scope.account}"
            + " AND module=#{scope.module} AND updated_at > CURRENT_TIMESTAMP - INTERVAL '30 days'";
    String SNAPSHOT = "SELECT coalesce(ledger_id, marinade_id::text,sales_id,scrap_id::text,demand_id::text), record_version, facts::text"
            + VISIBLE + " AND id=#{id}";
    String TURNS = "SELECT question,answer,status,created_at FROM ai_messages WHERE conversation_id=#{id}";

    @Insert("""
            INSERT INTO ai_conversations(id,owner_id,account_id,module,ledger_id,marinade_id,sales_id,scrap_id,demand_id,record_version,facts)
            VALUES (#{id},#{scope.owner},#{scope.account},#{scope.module},#{ledger},#{marinade},#{sales},#{scrap},#{demand},#{version},CAST(#{facts} AS jsonb))
            """)
    void create(@Param("scope") Scope scope, @Param("id") UUID id, @Param("ledger") String ledger,
                @Param("marinade") UUID marinade, @Param("sales") String sales, @Param("scrap") Long scrap,
                @Param("demand") Long demand,
                @Param("version") long version, @Param("facts") String facts);

    @Select("SELECT count(*)" + VISIBLE)
    long count(@Param("scope") Scope scope);

    @Select("SELECT id,coalesce(ledger_id,marinade_id::text,sales_id,scrap_id::text,demand_id::text),record_version,facts->>'topic' AS topic,facts->>'period' AS period,"
            + "(SELECT status FROM ai_messages WHERE conversation_id=ai_conversations.id ORDER BY id DESC LIMIT 1),"
            + "updated_at" + VISIBLE + " ORDER BY updated_at DESC,id DESC LIMIT #{size} OFFSET #{offset}")
    List<Summary> page(@Param("scope") Scope scope, @Param("size") int size, @Param("offset") long offset);

    @Select(SNAPSHOT + " FOR UPDATE")
    Snapshot lock(@Param("scope") Scope scope, @Param("id") UUID id);

    @Select(SNAPSHOT)
    Snapshot find(@Param("scope") Scope scope, @Param("id") UUID id);

    @Delete("DELETE" + VISIBLE + " AND id=#{id}")
    int delete(@Param("scope") Scope scope, @Param("id") UUID id);

    @Select("SELECT count(*) FROM ai_messages WHERE conversation_id=#{id}")
    long messageCount(@Param("id") UUID id);

    @Select(TURNS + " ORDER BY id DESC LIMIT #{size} OFFSET #{offset}")
    List<Turn> messages(@Param("id") UUID id, @Param("size") int size, @Param("offset") long offset);

    @Select(TURNS + " AND status='SUCCEEDED' ORDER BY id DESC LIMIT 3")
    List<Turn> context(@Param("id") UUID id);

    /** 部分唯一索引阻止并发追问，冲突时返回空值。 */
    @Select(value = """
            INSERT INTO ai_messages(conversation_id,question,status) VALUES (#{id},#{question},'RUNNING')
            ON CONFLICT DO NOTHING RETURNING id
            """, affectData = true)
    Long begin(@Param("id") UUID id, @Param("question") String question);

    @Update("UPDATE ai_conversations SET updated_at=CURRENT_TIMESTAMP WHERE id=#{id}")
    void touch(@Param("id") UUID id);

    @Update("""
            UPDATE ai_messages SET status=#{status},answer=#{answer}
            WHERE id=#{message} AND conversation_id=#{id} AND status='RUNNING'
            """)
    int finish(@Param("id") UUID id, @Param("message") long message,
               @Param("status") String status, @Param("answer") String answer);

    @Update("""
            UPDATE ai_messages SET status='FAILED',answer='生成中断，请重新分析。'
            WHERE status='RUNNING' AND created_at < CURRENT_TIMESTAMP - INTERVAL '5 minutes'
            """)
    int interruptStale();

    @Delete("DELETE FROM ai_conversations WHERE updated_at <= CURRENT_TIMESTAMP - INTERVAL '30 days'")
    int purge();
}
