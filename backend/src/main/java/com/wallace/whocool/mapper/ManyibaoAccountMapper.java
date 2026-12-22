package com.wallace.whocool.mapper;

import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.vo.ManyibaoAccountView;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface ManyibaoAccountMapper {
    String COLUMNS = "id, owner_id, username, password_ciphertext, remark, created_at, updated_at, "
            + "province_code, city_code";
    String VIEW_COLUMNS = "id, username, remark, created_at, updated_at, NULL AS store_name, "
            + "province_code, city_code";
    String SEARCH = " FROM manyibao_accounts WHERE owner_id = #{owner}"
            + " AND (LOWER(username) LIKE LOWER(#{search}) OR LOWER(remark) LIKE LOWER(#{search}))";

    /** 按所属用户查询业务请求所需的凭据。不属于该用户或不存在时返回 null。 */
    @Select("SELECT " + COLUMNS + " FROM manyibao_accounts WHERE owner_id = #{owner} AND id = #{id}")
    ManyibaoAccount find(@Param("owner") long owner, @Param("id") long id);

    /** 锁定要修改的账号。不属于该用户或不存在时返回 null。 */
    @Select("SELECT " + COLUMNS + " FROM manyibao_accounts WHERE owner_id = #{owner} AND id = #{id} FOR UPDATE")
    ManyibaoAccount lock(@Param("owner") long owner, @Param("id") long id);

    /** 只读取公开资料。不属于该用户或不存在时返回 null。 */
    @Select("SELECT " + VIEW_COLUMNS + " FROM manyibao_accounts WHERE owner_id = #{owner} AND id = #{id}")
    ManyibaoAccountView findView(@Param("owner") long owner, @Param("id") long id);

    @Select("SELECT " + VIEW_COLUMNS + SEARCH + " ORDER BY id DESC LIMIT #{size} OFFSET #{offset}")
    List<ManyibaoAccountView> list(@Param("owner") long owner, @Param("search") String search,
            @Param("size") int size, @Param("offset") long offset);

    @Select("SELECT COUNT(*)" + SEARCH)
    long count(@Param("owner") long owner, @Param("search") String search);

    @Select("SELECT EXISTS (SELECT 1 FROM inventory_documents WHERE owner_id = #{owner} AND account_id = #{id})")
    boolean hasInventory(@Param("owner") long owner, @Param("id") long id);

    @Select("SELECT EXISTS (SELECT 1 FROM demand_documents WHERE owner_id = #{owner} AND account_id = #{id})")
    boolean hasDemand(@Param("owner") long owner, @Param("id") long id);

    @Select("""
        SELECT EXISTS (
            SELECT 1 FROM scrap_documents WHERE owner_id = #{owner} AND account_id = #{id}
            UNION ALL
            SELECT 1 FROM scrap_records WHERE owner_id = #{owner} AND account_id = #{id}
        )
        """)
    boolean hasScrap(@Param("owner") long owner, @Param("id") long id);

    @Select("""
        SELECT EXISTS (
            SELECT 1 FROM sales_records WHERE owner_id = #{owner} AND account_id = #{id}
            UNION ALL
            SELECT 1 FROM daily_sales_cache WHERE owner_id = #{owner} AND account_id = #{id}
            UNION ALL
            SELECT 1 FROM marinade_sales_records WHERE owner_id = #{owner} AND account_id = #{id}
        )
        """)
    boolean hasSales(@Param("owner") long owner, @Param("id") long id);

    @Insert("""
        INSERT INTO manyibao_accounts (owner_id, username, password_ciphertext, remark, province_code, city_code)
        VALUES (#{owner}, #{username}, #{ciphertext}, #{remark}, #{province}, #{city})
        """)
    void insertAccount(@Param("owner") long owner, @Param("username") String username,
            @Param("ciphertext") String ciphertext, @Param("remark") String remark,
            @Param("province") String province, @Param("city") String city);

    @Select("SELECT " + COLUMNS + " FROM manyibao_accounts WHERE owner_id = #{owner} AND username = #{username}")
    ManyibaoAccount byUsername(@Param("owner") long owner, @Param("username") String username);

    /** 与插入共用事务，回查必须携带归属人，避免跨用户读取同名绑定。 */
    default ManyibaoAccount create(long owner, String username, String ciphertext, String remark,
            String province, String city) {
        insertAccount(owner, username, ciphertext, remark, province, city);
        return byUsername(owner, username);
    }

    /** 兼容未显式传地区的内部调用，沿用 V39 的默认地区。 */
    default ManyibaoAccount create(long owner, String username, String ciphertext, String remark) {
        return create(owner, username, ciphertext, remark, "13", "130900");
    }

    @Update("""
        UPDATE manyibao_accounts
        SET username = #{username}, password_ciphertext = #{ciphertext}, remark = #{remark},
            province_code = #{province}, city_code = #{city}, updated_at = CURRENT_TIMESTAMP(6)
        WHERE owner_id = #{owner} AND id = #{id}
          AND (username = #{username} OR (
              NOT EXISTS (SELECT 1 FROM inventory_documents WHERE account_id = #{id})
              AND NOT EXISTS (SELECT 1 FROM demand_documents WHERE account_id = #{id})
              AND NOT EXISTS (SELECT 1 FROM scrap_documents WHERE account_id = #{id})))
        """)
    int updateAccount(@Param("owner") long owner, @Param("id") long id, @Param("username") String username,
            @Param("ciphertext") String ciphertext, @Param("remark") String remark,
            @Param("province") String province, @Param("city") String city);

    /** 调用方先锁定归属账号并检查历史单据。未匹配或存在禁止改名的单据时返回 null。 */
    default ManyibaoAccount update(long owner, long id, String username, String ciphertext, String remark,
            String province, String city) {
        return updateAccount(owner, id, username, ciphertext, remark, province, city) == 1 ? find(owner, id) : null;
    }

    @Delete("DELETE FROM manyibao_accounts WHERE owner_id = #{owner} AND id = #{id}")
    int delete(@Param("owner") long owner, @Param("id") long id);
}
