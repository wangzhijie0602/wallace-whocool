package com.wallace.whocool.mapper;

import java.util.List;
import com.wallace.whocool.entity.UserAccount;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface UserMapper {
    String COLUMNS = "id, username, email, display_name, password_hash, enabled, created_at, credential_version";

    @Select("SELECT " + COLUMNS + " FROM app_users WHERE id = #{id}")
    UserAccount findById(long id);

    @Select("SELECT " + COLUMNS + " FROM app_users WHERE username = #{username}")
    UserAccount findByUsername(String username);

    // 通过 RETURNING 读取数据库生成的主键和时间，避免由应用自行推算。
    @Select(value = """
        INSERT INTO app_users (username, email, display_name, password_hash)
        VALUES (#{username}, #{email}, #{displayName}, #{passwordHash})
        RETURNING id, username, email, display_name, password_hash, enabled, created_at, credential_version
        """, affectData = true)
    UserAccount create(@Param("username") String username, @Param("email") String email,
                       @Param("displayName") String displayName, @Param("passwordHash") String passwordHash);

    @Select("""
        SELECT id, username, email, display_name, password_hash, enabled, created_at, credential_version FROM app_users
        WHERE username ILIKE #{search} OR email ILIKE #{search} OR display_name ILIKE #{search}
        ORDER BY id DESC LIMIT #{size} OFFSET #{offset}
        """)
    List<UserAccount> findPage(@Param("search") String search, @Param("size") int size,
                               @Param("offset") long offset);

    @Select("SELECT count(*) FROM app_users WHERE username ILIKE #{search} OR email ILIKE #{search} OR display_name ILIKE #{search}")
    long count(String search);

    @Update("UPDATE app_users SET enabled = #{enabled}, credential_version = credential_version + 1 WHERE id = #{id}")
    void setEnabled(@Param("id") long id, @Param("enabled") boolean enabled);

    @Delete("DELETE FROM spring_session WHERE principal_name = #{username}")
    void deleteSessions(String username);

    @Update("UPDATE app_users SET email = #{email}, username = #{username}, display_name = #{displayName}, credential_version = credential_version + 1 WHERE id = #{id}")
    void updateProfile(@Param("id") long id, @Param("email") String email,
                       @Param("username") String username, @Param("displayName") String displayName);

    @Update("UPDATE app_users SET password_hash = #{hash}, credential_version = credential_version + 1 WHERE id = #{id}")
    void updatePassword(@Param("id") long id, @Param("hash") String hash);

    @Delete("DELETE FROM app_users WHERE id = #{id}")
    void delete(long id);
}
