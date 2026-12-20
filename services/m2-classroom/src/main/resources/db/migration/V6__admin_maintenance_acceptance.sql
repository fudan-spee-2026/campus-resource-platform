-- 仅升级已有派单和全局查看权限的内置管理员，后续撤销授权不会因种子重放而恢复。
INSERT INTO sys_role_permission(role_id, permission_id)
SELECT r.id, p.id
FROM sys_role r JOIN sys_permission p ON p.code = 'maintenance:accept'
WHERE r.code = 'ADMIN'
  AND (SELECT COUNT(*) FROM sys_role_permission rp
       JOIN sys_permission existing ON existing.id = rp.permission_id
       WHERE rp.role_id = r.id AND existing.code IN ('maintenance:dispatch', 'maintenance:read:all')) = 2
  AND NOT EXISTS (SELECT 1 FROM sys_role_permission rp WHERE rp.role_id = r.id AND rp.permission_id = p.id);
