package com.wallace.whocool.mapper;

import com.wallace.whocool.entity.ManyibaoAccount;
import java.util.List;
import org.apache.ibatis.annotations.*;

@Mapper
public interface ManyibaoAccountMapper {
    @Select("SELECT EXISTS(SELECT 1 FROM scrap_documents WHERE owner_id=#{owner} AND account_id=#{id})")
    boolean hasScrap(@Param("owner") long owner,@Param("id") long id);
    @Select("""
        SELECT EXISTS(
            SELECT 1 FROM sales_records WHERE owner_id=#{owner} AND account_id=#{id}
            UNION ALL
            SELECT 1 FROM daily_sales_cache WHERE owner_id=#{owner} AND account_id=#{id}
            UNION ALL
            SELECT 1 FROM marinade_sales_records WHERE owner_id=#{owner} AND account_id=#{id}
        )
        """)
    boolean hasSales(@Param("owner") long owner,@Param("id") long id);
    String COLUMNS = "id, owner_id, username, password_ciphertext, remark, created_at, updated_at, province_code, city_code";

    @Select("SELECT " + COLUMNS + " FROM manyibao_accounts WHERE owner_id = #{owner} AND id = #{id}")
    ManyibaoAccount find(@Param("owner") long owner, @Param("id") long id);

    @Select("SELECT " + COLUMNS + " FROM manyibao_accounts WHERE owner_id=#{owner} AND id=#{id} FOR UPDATE")
    ManyibaoAccount lock(@Param("owner") long owner, @Param("id") long id);

    @Select("SELECT EXISTS(SELECT 1 FROM demand_documents WHERE owner_id=#{owner} AND account_id=#{id})")
    boolean hasDemand(@Param("owner") long owner,@Param("id") long id);

    @Select("SELECT EXISTS(SELECT 1 FROM inventory_documents WHERE owner_id=#{owner} AND account_id=#{id})")
    boolean hasInventory(@Param("owner") long owner, @Param("id") long id);

    @Select("SELECT " + COLUMNS + " FROM manyibao_accounts WHERE owner_id = #{owner} AND (username ILIKE #{search} OR remark ILIKE #{search}) ORDER BY id DESC LIMIT #{size} OFFSET #{offset}")
    List<ManyibaoAccount> list(@Param("owner") long owner, @Param("search") String search,
                              @Param("size") int size, @Param("offset") long offset);

    @Select("SELECT count(*) FROM manyibao_accounts WHERE owner_id = #{owner} AND (username ILIKE #{search} OR remark ILIKE #{search})")
    long count(@Param("owner") long owner, @Param("search") String search);

    @Select(value = "INSERT INTO manyibao_accounts (owner_id, username, password_ciphertext, remark, province_code, city_code) VALUES (#{owner}, #{username}, #{ciphertext}, #{remark}, #{province}, #{city}) RETURNING " + COLUMNS, affectData = true)
    ManyibaoAccount create(@Param("owner") long owner, @Param("username") String username,
                           @Param("ciphertext") String ciphertext, @Param("remark") String remark, @Param("province") String province, @Param("city") String city);

    default ManyibaoAccount create(long owner, String username, String ciphertext, String remark) {
        return create(owner, username, ciphertext, remark, "13", "130900");
    }

    @Select(value = "UPDATE manyibao_accounts SET username = #{username}, password_ciphertext = #{ciphertext}, remark = #{remark}, province_code = #{province}, city_code = #{city}, updated_at = CURRENT_TIMESTAMP WHERE owner_id = #{owner} AND id = #{id} RETURNING " + COLUMNS, affectData = true)
    ManyibaoAccount update(@Param("owner") long owner, @Param("id") long id, @Param("username") String username,
                           @Param("ciphertext") String ciphertext, @Param("remark") String remark, @Param("province") String province, @Param("city") String city);

    @Delete("DELETE FROM manyibao_accounts WHERE owner_id = #{owner} AND id = #{id}")
    int delete(@Param("owner") long owner, @Param("id") long id);
}
