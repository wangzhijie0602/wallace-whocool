package com.wallace.whocool.mapper;

import com.wallace.whocool.entity.ManyibaoAccount;
import com.wallace.whocool.vo.ManyibaoAccountView;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface ManyibaoAccountMapper {
    String COLUMNS = "id, owner_id, username, password_ciphertext, remark, created_at, updated_at, "
            + "province_code, city_code";
    String VIEW_COLUMNS = "id, username, remark, created_at, updated_at, NULL::text AS store_name, "
            + "province_code, city_code";
    String SEARCH = " FROM manyibao_accounts WHERE owner_id = #{owner}"
            + " AND (username ILIKE #{search} OR remark ILIKE #{search})";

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

    @Select(value = """
        INSERT INTO manyibao_accounts (owner_id, username, password_ciphertext, remark, province_code, city_code)
        VALUES (#{owner}, #{username}, #{ciphertext}, #{remark}, #{province}, #{city})
        RETURNING """ + " " + COLUMNS, affectData = true)
    ManyibaoAccount create(@Param("owner") long owner, @Param("username") String username,
            @Param("ciphertext") String ciphertext, @Param("remark") String remark,
            @Param("province") String province, @Param("city") String city);

    /** 兼容未显式传地区的内部调用，沿用 V39 的默认地区。 */
    default ManyibaoAccount create(long owner, String username, String ciphertext, String remark) {
        return create(owner, username, ciphertext, remark, "13", "130900");
    }

    @Select(value = """
        UPDATE manyibao_accounts
        SET username = #{username}, password_ciphertext = #{ciphertext}, remark = #{remark},
            province_code = #{province}, city_code = #{city}, updated_at = CURRENT_TIMESTAMP
        WHERE owner_id = #{owner} AND id = #{id}
        RETURNING """ + " " + COLUMNS, affectData = true)
    ManyibaoAccount update(@Param("owner") long owner, @Param("id") long id, @Param("username") String username,
            @Param("ciphertext") String ciphertext, @Param("remark") String remark,
            @Param("province") String province, @Param("city") String city);

    @Delete("DELETE FROM manyibao_accounts WHERE owner_id = #{owner} AND id = #{id}")
    int delete(@Param("owner") long owner, @Param("id") long id);
}
