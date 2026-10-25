package com.wallace.whocool.mapper;

import java.util.List;
import com.wallace.whocool.entity.Permission;
import com.wallace.whocool.entity.Role;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface AccessMapper {
    @Select("SELECT id, code, name FROM app_roles ORDER BY id")
    List<Role> findRoles();

    @Select("SELECT id, code, name FROM app_roles WHERE id = #{id}")
    Role findRole(long id);

    @Select("SELECT id, code, name FROM app_roles WHERE code = #{code}")
    Role findRoleByCode(String code);

    @Select("""
        SELECT r.id, r.code, r.name FROM app_roles r
        JOIN app_user_roles ur ON ur.role_id = r.id
        WHERE ur.user_id = #{userId} ORDER BY r.id
        """)
    List<Role> findUserRoles(long userId);

    @Select("SELECT id, code, name FROM app_permissions ORDER BY id")
    List<Permission> findPermissions();

    @Select("""
        SELECT p.id, p.code, p.name FROM app_permissions p
        JOIN app_role_permissions rp ON rp.permission_id = p.id
        WHERE rp.role_id = #{roleId} ORDER BY p.id
        """)
    List<Permission> findRolePermissions(long roleId);

    @Select("""
        SELECT DISTINCT p.code FROM app_permissions p
        JOIN app_role_permissions rp ON rp.permission_id = p.id
        JOIN app_user_roles ur ON ur.role_id = rp.role_id
        WHERE ur.user_id = #{userId} ORDER BY p.code
        """)
    List<String> findUserPermissions(long userId);

    @Insert("INSERT INTO app_user_roles (user_id, role_id) VALUES (#{userId}, #{roleId})")
    void assignRole(@Param("userId") long userId, @Param("roleId") long roleId);

    @Delete("DELETE FROM app_user_roles WHERE user_id = #{userId}")
    void clearUserRoles(long userId);

    @Delete("DELETE FROM app_role_permissions WHERE role_id = #{roleId}")
    void clearRolePermissions(long roleId);

    @Insert("INSERT INTO app_role_permissions (role_id, permission_id) VALUES (#{roleId}, #{permissionId})")
    void grantPermission(@Param("roleId") long roleId, @Param("permissionId") long permissionId);

    // Serialize access changes to prevent concurrent removal of every enabled administrator.
    @Select("SELECT id FROM app_roles WHERE code = 'ADMIN' FOR UPDATE")
    long lockAdminRole();
}
