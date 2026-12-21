package edu.fudan.campus.classroom.auth;

import edu.fudan.campus.classroom.rbac.Role;
import edu.fudan.campus.classroom.user.UserAccount;
import org.apache.ibatis.annotations.*;

import java.util.List;

/** M2-local statements; never accesses another service's database. */
@Mapper
public interface IdentityMutationMapper {
    @Select("SELECT id FROM sys_permission WHERE code='user:manage' FOR UPDATE")
    Long lockManagementCatalog();

    @Select("""
            SELECT COUNT(*) FROM (
              SELECT u.id FROM sys_user u
              JOIN sys_user_role ur ON ur.user_id=u.id
              JOIN sys_role r ON r.id=ur.role_id AND r.status='ACTIVE'
              JOIN sys_role_permission rp ON rp.role_id=r.id
              JOIN sys_permission p ON p.id=rp.permission_id
              WHERE u.status='ACTIVE' AND p.code IN ('user:manage','role:manage')
              GROUP BY u.id HAVING COUNT(DISTINCT p.code)=2
            ) effective_admins
            """)
    long countAdministrators();

    @Select("SELECT role_id FROM sys_user_role WHERE user_id=#{id} ORDER BY role_id")
    List<Long> roleIds(long id);

    record UserRole(long userId, long roleId) {}

    @Select("""
            <script>
            SELECT user_id, role_id FROM sys_user_role WHERE user_id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            ORDER BY user_id, role_id
            </script>
            """)
    List<UserRole> userRoles(@Param("ids") List<Long> ids);

    @Select("SELECT permission_id FROM sys_role_permission WHERE role_id=#{id} ORDER BY permission_id")
    List<Long> permissionIds(long id);

    @Delete("DELETE FROM sys_user_role WHERE user_id=#{id}")
    int deleteUserRoles(long id);

    @Delete("DELETE FROM sys_role_permission WHERE role_id=#{id}")
    int deleteRolePermissions(long id);

    @Insert("INSERT INTO sys_user_role(user_id,role_id) VALUES(#{userId},#{roleId})")
    int insertUserRole(@Param("userId") long userId, @Param("roleId") long roleId);

    @Insert("INSERT INTO sys_role_permission(role_id,permission_id) VALUES(#{roleId},#{permissionId})")
    int insertRolePermission(@Param("roleId") long roleId, @Param("permissionId") long permissionId);

    @Select("""
            SELECT id, username, display_name, department_code, email, status, created_at, updated_at FROM sys_user
            WHERE (#{keyword} IS NULL OR INSTR(username,#{keyword})>0 OR INSTR(display_name,#{keyword})>0)
              AND (#{status} IS NULL OR status=#{status})
            ORDER BY created_at DESC,id DESC LIMIT #{size} OFFSET #{offset}
            """)
    List<UserAccount> pageUsers(@Param("keyword") String keyword, @Param("status") String status,
                                @Param("size") int size, @Param("offset") long offset);

    @Select("""
            SELECT COUNT(*) FROM sys_user
            WHERE (#{keyword} IS NULL OR INSTR(username,#{keyword})>0 OR INSTR(display_name,#{keyword})>0)
              AND (#{status} IS NULL OR status=#{status})
            """)
    long countUsers(@Param("keyword") String keyword, @Param("status") String status);

    @Select("""
            SELECT * FROM sys_role
            WHERE (#{keyword} IS NULL OR INSTR(code,#{keyword})>0 OR INSTR(name,#{keyword})>0)
            ORDER BY created_at DESC,id DESC LIMIT #{size} OFFSET #{offset}
            """)
    List<Role> pageRoles(@Param("keyword") String keyword, @Param("size") int size, @Param("offset") long offset);

    @Select("SELECT COUNT(*) FROM sys_role WHERE (#{keyword} IS NULL OR INSTR(code,#{keyword})>0 OR INSTR(name,#{keyword})>0)")
    long countRoles(String keyword);
}
