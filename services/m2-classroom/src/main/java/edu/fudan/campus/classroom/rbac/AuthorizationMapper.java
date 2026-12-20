package edu.fudan.campus.classroom.rbac;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** Current M2-local grants. Disabled users/roles contribute no permissions. */
@Mapper
public interface AuthorizationMapper {
    @Select("""
            SELECT DISTINCT p.code
            FROM sys_user u
            JOIN sys_user_role ur ON ur.user_id = u.id
            JOIN sys_role r ON r.id = ur.role_id
            JOIN sys_role_permission rp ON rp.role_id = r.id
            JOIN sys_permission p ON p.id = rp.permission_id
            WHERE u.id = #{userId} AND u.status = 'ACTIVE' AND r.status = 'ACTIVE'
            ORDER BY p.code
            """)
    List<String> findEffectivePermissionCodes(@Param("userId") Long userId);

    @Select("""
            SELECT DISTINCT r.code
            FROM sys_user u
            JOIN sys_user_role ur ON ur.user_id = u.id
            JOIN sys_role r ON r.id = ur.role_id
            WHERE u.id = #{userId} AND u.status = 'ACTIVE' AND r.status = 'ACTIVE'
            ORDER BY r.code
            """)
    List<String> findActiveRoleCodes(@Param("userId") Long userId);
}
