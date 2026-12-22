package com.wallace.whocool.mapper;

import com.wallace.whocool.vo.StoreKnowledge.Document;
import com.wallace.whocool.vo.StoreKnowledge.Edit;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.*;

/** 所有查询和修改同时绑定用户、门店，禁止仅凭文档编号读写。 */
@Mapper
public interface StoreKnowledgeMapper {
    String SELECT = """
            SELECT id,title,source,content,expires_on,version,updated_at FROM ai_store_documents
            WHERE owner_id=#{owner} AND account_id=#{account}
            """;
    String ORDER = " ORDER BY updated_at DESC,id";

    /** 管理列表包含过期文档，可更新后重新生效。 */
    @Select(SELECT + ORDER)
    List<Document> list(@Param("owner") long owner, @Param("account") long account);

    /** 在读取正文前排除过期文档，按上海日期计算。 */
    @Select(SELECT + " AND (expires_on IS NULL OR expires_on >= #{today})" + ORDER)
    List<Document> active(@Param("owner") long owner, @Param("account") long account, @Param("today") LocalDate today);

    @Select("SELECT count(*) FROM ai_store_documents WHERE owner_id=#{owner} AND account_id=#{account}")
    int count(@Param("owner") long owner, @Param("account") long account);

    @Insert("""
            INSERT INTO ai_store_documents(id, owner_id, account_id, title, source, content, expires_on)
            VALUES (#{id}, #{owner}, #{account}, #{edit.title}, #{edit.source}, #{edit.content}, #{edit.expiresOn})
            """)
    void create(@Param("owner") long owner, @Param("account") long account, @Param("id") UUID id,
            @Param("edit") Edit edit);

    /** 同一文档并发修改时只接受当前版本。 */
    @Update("""
            UPDATE ai_store_documents SET title=#{edit.title}, source=#{edit.source}, content=#{edit.content},
                expires_on=#{edit.expiresOn}, version=version+1, updated_at=CURRENT_TIMESTAMP(6)
            WHERE owner_id=#{owner} AND account_id=#{account} AND id=#{id} AND version=#{edit.version}
            """)
    int update(@Param("owner") long owner, @Param("account") long account, @Param("id") UUID id,
            @Param("edit") Edit edit);

    @Delete("""
            DELETE FROM ai_store_documents WHERE owner_id=#{owner} AND account_id=#{account}
                AND id=#{id} AND version=#{version}
            """)
    int delete(@Param("owner") long owner, @Param("account") long account, @Param("id") UUID id,
            @Param("version") long version);
}
