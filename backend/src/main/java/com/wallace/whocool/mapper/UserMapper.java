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
    String COLUMNS = "id, username, email, display_name, password_hash, enabled, created_at";

    @Select("SELECT " + COLUMNS + " FROM app_users WHERE id = #{id}")
    UserAccount findById(long id);

    @Select("SELECT " + COLUMNS + " FROM app_users WHERE username = #{username}")
    UserAccount findByUsername(String username);

    // RETURNING keeps the database-generated ID and timestamp authoritative.
    @Select(value = """
        INSERT INTO app_users (username, email, display_name, password_hash)
        VALUES (#{username}, #{email}, #{displayName}, #{passwordHash})
        RETURNING id, username, email, display_name, password_hash, enabled, created_at
        """, affectData = true)
    UserAccount create(@Param("username") String username, @Param("email") String email,
                       @Param("displayName") String displayName, @Param("passwordHash") String passwordHash);

    @Select("""
        SELECT id, username, email, display_name, password_hash, enabled, created_at FROM app_users
        WHERE username ILIKE #{search} OR email ILIKE #{search} OR display_name ILIKE #{search}
        ORDER BY id DESC LIMIT #{size} OFFSET #{offset}
        """)
    List<UserAccount> findPage(@Param("search") String search, @Param("size") int size,
                               @Param("offset") long offset);

    @Select("SELECT count(*) FROM app_users WHERE username ILIKE #{search} OR email ILIKE #{search} OR display_name ILIKE #{search}")
    long count(String search);

    @Update("UPDATE app_users SET enabled = #{enabled} WHERE id = #{id}")
    void setEnabled(@Param("id") long id, @Param("enabled") boolean enabled);

    @Delete("DELETE FROM spring_session WHERE principal_name = #{username}")
    void deleteSessions(String username);

    @Select("""
        SELECT count(*) FROM app_users u
        JOIN app_user_roles ur ON ur.user_id = u.id
        JOIN app_roles r ON r.id = ur.role_id
        WHERE r.code = 'ADMIN' AND u.enabled AND u.id <> #{excludedId}
        """)
    long countOtherEnabledAdmins(long excludedId);
}
