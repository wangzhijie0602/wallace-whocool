package com.wallace.whocool.mapper;

import java.util.List;
import com.wallace.whocool.entity.Permission;
import com.wallace.whocool.entity.Role;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface AccessMapper {
    @Select("SELECT id, code, name FROM app_roles ORDER BY id")
    List<Role> findRoles();

    /** 查找角色。目标不存在时返回 null。 */
    @Select("SELECT id, code, name FROM app_roles WHERE id = #{id}")
    Role findRole(long id);

    /** 按角色代码查找。未配置该角色时返回 null。 */
    @Select("SELECT id, code, name FROM app_roles WHERE code = #{code}")
    Role findRoleByCode(String code);

    @Insert("INSERT INTO app_roles (code, name) VALUES (#{code}, #{name})")
    void insertRole(@Param("code") String code, @Param("name") String name);

    /** 调用方持有授权事务锁，同一事务按唯一角色代码回查生成的主键。 */
    default Role createRole(String code, String name) {
        insertRole(code, name);
        return findRoleByCode(code);
    }

    @Update("UPDATE app_roles SET name = #{name} WHERE id = #{id}")
    void renameRole(@Param("id") long id, @Param("name") String name);

    @Select("SELECT EXISTS (SELECT 1 FROM app_user_roles WHERE role_id = #{id})")
    boolean roleInUse(long id);

    @Delete("DELETE FROM app_roles WHERE id = #{id}")
    void deleteRole(long id);

    @Select("""
        SELECT r.id, r.code, r.name FROM app_roles r
        JOIN app_user_roles ur ON ur.role_id = r.id
        WHERE ur.user_id = #{userId} ORDER BY r.id
        """)
    List<Role> findUserRoles(long userId);

    @Select("""
        SELECT ur.user_id FROM app_user_roles ur JOIN app_roles r ON r.id = ur.role_id
        WHERE r.code = 'SUPER_ADMIN'
        """)
    Long findSuperAdminId();

    @Select("""
        SELECT EXISTS (SELECT 1 FROM app_user_roles ur JOIN app_roles r ON r.id = ur.role_id
                       WHERE ur.user_id = #{userId} AND r.code = 'SUPER_ADMIN')
        """)
    boolean isSuperAdmin(long userId);

    @Select("SELECT id, code, name FROM app_permissions ORDER BY id")
    List<Permission> findPermissions();

    @Select("""
        SELECT p.id, p.code, p.name FROM app_permissions p
        JOIN app_role_permissions rp ON rp.permission_id = p.id
        WHERE rp.role_id = #{roleId} ORDER BY p.id
        """)
    List<Permission> findRolePermissions(long roleId);

    String EFFECTIVE_PERMISSIONS = """
        FROM app_permissions p
        WHERE p.code NOT IN ('users:read', 'users:create', 'users:status', 'users:password', 'users:delete', 'roles:assign')
        AND (EXISTS (SELECT 1 FROM app_user_roles ur JOIN app_roles r ON r.id = ur.role_id
                WHERE ur.user_id = #{userId} AND r.code = 'SUPER_ADMIN')
        OR EXISTS (SELECT 1 FROM app_role_permissions rp JOIN app_user_roles ur ON ur.role_id = rp.role_id
                   WHERE rp.permission_id = p.id AND ur.user_id = #{userId}))
        ORDER BY p.code
        """;

    @Select("SELECT p.code " + EFFECTIVE_PERMISSIONS)
    List<String> findUserPermissions(long userId);

    @Select("SELECT p.id, p.code, p.name " + EFFECTIVE_PERMISSIONS)
    List<Permission> findUserPermissionDetails(long userId);

    @Select("SELECT EXISTS (SELECT 1 FROM app_protected_accounts WHERE user_id = #{userId})")
    boolean isProtectedAccount(long userId);

    @Select("SELECT id FROM app_protected_roles")
    List<Long> findProtectedRoleIds();

    @Select("""
        SELECT DISTINCT d.assignable_role_id FROM app_role_delegations d
        JOIN app_user_roles ur ON ur.role_id = d.administrator_role_id
        JOIN app_role_permissions rp ON rp.role_id = ur.role_id
        JOIN app_permissions p ON p.id = rp.permission_id AND p.code = 'users:manage'
        WHERE ur.user_id = #{userId}
          AND NOT EXISTS (SELECT 1 FROM app_protected_roles r WHERE r.id = d.assignable_role_id)
        ORDER BY d.assignable_role_id
        """)
    List<Long> findAssignableRoleIds(long userId);

    @Select("SELECT assignable_role_id FROM app_role_delegations WHERE administrator_role_id = #{roleId} ORDER BY assignable_role_id")
    List<Long> findRoleDelegations(long roleId);

    @Select("SELECT administrator_role_id FROM app_role_delegations WHERE assignable_role_id = #{roleId} ORDER BY administrator_role_id")
    List<Long> findDelegatingRoleIds(long roleId);

    @Delete("DELETE FROM app_role_delegations WHERE administrator_role_id = #{roleId}")
    void clearRoleDelegations(long roleId);

    @Delete("DELETE FROM app_role_delegations WHERE assignable_role_id = #{roleId}")
    void removeDelegatedRole(long roleId);

    @Insert("INSERT INTO app_role_delegations (administrator_role_id, assignable_role_id) VALUES (#{administratorRoleId}, #{assignableRoleId})")
    void allowRoleAssignment(@Param("administratorRoleId") long administratorRoleId, @Param("assignableRoleId") long assignableRoleId);

    @Select("SELECT count(*) FROM app_user_roles WHERE role_id = #{roleId}")
    long countRoleMembers(long roleId);

    @Select("""
        SELECT count(*) FROM app_user_roles member
        WHERE member.role_id = #{roleId} AND NOT EXISTS (
            SELECT 1 FROM app_user_roles other JOIN app_protected_roles r ON r.id = other.role_id
            WHERE other.user_id = member.user_id AND other.role_id <> member.role_id
        )
        """)
    long countMembersWithoutOtherManagementRoles(long roleId);

    @Insert("INSERT INTO app_user_roles (user_id, role_id) VALUES (#{userId}, #{roleId})")
    void assignRole(@Param("userId") long userId, @Param("roleId") long roleId);

    @Delete("DELETE FROM app_user_roles WHERE user_id = #{userId}")
    void clearUserRoles(long userId);

    @Delete("DELETE FROM app_role_permissions WHERE role_id = #{roleId}")
    void clearRolePermissions(long roleId);

    @Insert("INSERT INTO app_role_permissions (role_id, permission_id) VALUES (#{roleId}, #{permissionId})")
    void grantPermission(@Param("roleId") long roleId, @Param("permissionId") long permissionId);

    // 串行处理账号维护与授权，确保身份检查和实际写入位于同一事务。
    @Select("SELECT id FROM app_roles WHERE code = 'SUPER_ADMIN' FOR UPDATE")
    long lockAccessChanges();
}
