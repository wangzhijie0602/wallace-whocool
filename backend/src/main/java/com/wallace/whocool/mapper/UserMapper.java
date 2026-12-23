package com.wallace.whocool.mapper;

import java.util.List;
import com.wallace.whocool.entity.UserAccount;
import com.wallace.whocool.vo.AccountOwnerView;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface UserMapper {
    String COLUMNS = "id, username, password_hash, enabled, created_at, credential_version, created_by_user_id";
    String USER_SEARCH = """
         FROM app_users u
        WHERE (#{superAdmin} OR (u.created_by_user_id = #{actorId}
            AND NOT EXISTS (SELECT 1 FROM app_protected_accounts a WHERE a.user_id = u.id)))
          AND LOWER(username) LIKE LOWER(#{search})
        """;

    @Select("SELECT " + COLUMNS + " FROM app_users WHERE id = #{id}")
    UserAccount findById(long id);

    @Select("SELECT " + COLUMNS + " FROM app_users WHERE username = #{username}")
    UserAccount findByUsername(String username);

    @Insert("""
        INSERT INTO app_users (username, password_hash, created_by_user_id)
        VALUES (#{username}, #{passwordHash}, #{createdByUserId,jdbcType=BIGINT})
        """)
    void insertUser(@Param("username") String username, @Param("passwordHash") String passwordHash,
                    @Param("createdByUserId") Long createdByUserId);

    /** 在账号创建事务内通过唯一用户名读取数据库生成的编号和时间。 */
    default UserAccount create(String username, String passwordHash, Long createdByUserId) {
        insertUser(username, passwordHash, createdByUserId);
        return findByUsername(username);
    }

    @Select("SELECT " + COLUMNS + USER_SEARCH + " ORDER BY id DESC LIMIT #{size} OFFSET #{offset}")
    List<UserAccount> findPage(@Param("search") String search, @Param("size") int size,
                               @Param("offset") long offset, @Param("actorId") long actorId,
                               @Param("superAdmin") boolean superAdmin);

    @Select("SELECT count(*)" + USER_SEARCH)
    long count(@Param("search") String search, @Param("actorId") long actorId, @Param("superAdmin") boolean superAdmin);

    /** 只查询可公开的账号归属信息。归属账号不存在时返回 null。 */
    @Select("SELECT id, username FROM app_users WHERE id = #{id}")
    AccountOwnerView findOwner(long id);

    @Select("""
        SELECT u.id, u.username FROM app_users u
        WHERE u.enabled AND EXISTS (SELECT 1 FROM app_protected_accounts a WHERE a.user_id = u.id)
        ORDER BY u.username
        """)
    List<AccountOwnerView> findEligibleOwners();

    /** V51 以创建者初始化管理归属，后续可由超级管理员重新分配。 */
    @Update("UPDATE app_users SET created_by_user_id = #{ownerId} WHERE id = #{id} AND id <> #{ownerId}")
    void updateOwner(@Param("id") long id, @Param("ownerId") long ownerId);

    // 授权变更在 Service 持锁。MySQL 无管理员触发器，写入时仍须排除受保护账号。
    String NOT_SUPER = """
        NOT EXISTS (SELECT 1 FROM app_user_roles ur JOIN app_roles r ON r.id = ur.role_id
                         WHERE ur.user_id = #{id} AND r.code = 'SUPER_ADMIN')
        """;

    @Update("UPDATE app_users SET enabled = #{enabled}, credential_version = credential_version + 1"
            + " WHERE id = #{id} AND (#{enabled} OR " + NOT_SUPER + ")")
    void setEnabled(@Param("id") long id, @Param("enabled") boolean enabled);

    /** 使用会话建立时的用户名撤销会话，改名时传入旧用户名。 */
    @Delete("DELETE FROM SPRING_SESSION WHERE principal_name = #{username}")
    void deleteSessions(String username);

    @Update("UPDATE app_users SET username = #{username}, credential_version = credential_version + 1 WHERE id = #{id}")
    void updateUsername(@Param("id") long id, @Param("username") String username);

    @Update("UPDATE app_users SET password_hash = #{hash}, credential_version = credential_version + 1 WHERE id = #{id}")
    void updatePassword(@Param("id") long id, @Param("hash") String hash);

    @Delete("DELETE FROM app_users WHERE id = #{id} AND " + NOT_SUPER)
    void delete(long id);
}
