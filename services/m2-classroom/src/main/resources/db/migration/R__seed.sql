-- Only M2-local human permissions. No accounts, passwords or service scopes.
-- Catalog additions do not re-grant permissions to an existing role.
INSERT INTO sys_permission (code, name, module, created_at, updated_at)
VALUES
    ('user:manage', '管理用户', 'm2', UTC_TIMESTAMP(6) + INTERVAL 8 HOUR, UTC_TIMESTAMP(6) + INTERVAL 8 HOUR),
    ('role:manage', '管理角色及授权', 'm2', UTC_TIMESTAMP(6) + INTERVAL 8 HOUR, UTC_TIMESTAMP(6) + INTERVAL 8 HOUR),
    ('permission:read', '查看权限目录', 'm2', UTC_TIMESTAMP(6) + INTERVAL 8 HOUR, UTC_TIMESTAMP(6) + INTERVAL 8 HOUR),
    ('classroom:apply', '提交教室申请', 'm2', UTC_TIMESTAMP(6) + INTERVAL 8 HOUR, UTC_TIMESTAMP(6) + INTERVAL 8 HOUR),
    ('classroom:read:all', '管理查询申请', 'm2', UTC_TIMESTAMP(6) + INTERVAL 8 HOUR, UTC_TIMESTAMP(6) + INTERVAL 8 HOUR),
    ('classroom:approve:l1', '院系一级审批', 'm2', UTC_TIMESTAMP(6) + INTERVAL 8 HOUR, UTC_TIMESTAMP(6) + INTERVAL 8 HOUR),
    ('classroom:approve:l2', '校级二级审批', 'm2', UTC_TIMESTAMP(6) + INTERVAL 8 HOUR, UTC_TIMESTAMP(6) + INTERVAL 8 HOUR),
    ('classroom:integration:retry', '查询重试异常任务', 'm2', UTC_TIMESTAMP(6) + INTERVAL 8 HOUR, UTC_TIMESTAMP(6) + INTERVAL 8 HOUR)
ON DUPLICATE KEY UPDATE code = sys_permission.code;

-- Test for existence before INSERT. Do not infer newness from JDBC affected-row
-- counts on an upsert: CLIENT_FOUND_ROWS could otherwise reset existing grants.
SET @m2_new_role = NOT EXISTS (SELECT 1 FROM sys_role WHERE code = 'STUDENT');
INSERT INTO sys_role (code, name, status, created_at, updated_at)
SELECT 'STUDENT', '普通学生', 'ACTIVE', UTC_TIMESTAMP(6) + INTERVAL 8 HOUR, UTC_TIMESTAMP(6) + INTERVAL 8 HOUR
WHERE @m2_new_role;

SET @m2_new_role = NOT EXISTS (SELECT 1 FROM sys_role WHERE code = 'APPLICANT');
INSERT INTO sys_role (code, name, status, created_at, updated_at)
SELECT 'APPLICANT', '教室申请人', 'ACTIVE', UTC_TIMESTAMP(6) + INTERVAL 8 HOUR, UTC_TIMESTAMP(6) + INTERVAL 8 HOUR
WHERE @m2_new_role;
INSERT INTO sys_role_permission (role_id, permission_id)
SELECT r.id, p.id FROM sys_role r CROSS JOIN sys_permission p
WHERE @m2_new_role AND r.code = 'APPLICANT' AND p.code = 'classroom:apply';

SET @m2_new_role = NOT EXISTS (SELECT 1 FROM sys_role WHERE code = 'DEPT_APPROVER');
INSERT INTO sys_role (code, name, status, created_at, updated_at)
SELECT 'DEPT_APPROVER', '院系审批人', 'ACTIVE', UTC_TIMESTAMP(6) + INTERVAL 8 HOUR, UTC_TIMESTAMP(6) + INTERVAL 8 HOUR
WHERE @m2_new_role;
INSERT INTO sys_role_permission (role_id, permission_id)
SELECT r.id, p.id FROM sys_role r CROSS JOIN sys_permission p
WHERE @m2_new_role AND r.code = 'DEPT_APPROVER' AND p.code = 'classroom:approve:l1';

SET @m2_new_role = NOT EXISTS (SELECT 1 FROM sys_role WHERE code = 'CAMPUS_APPROVER');
INSERT INTO sys_role (code, name, status, created_at, updated_at)
SELECT 'CAMPUS_APPROVER', '校级审批人', 'ACTIVE', UTC_TIMESTAMP(6) + INTERVAL 8 HOUR, UTC_TIMESTAMP(6) + INTERVAL 8 HOUR
WHERE @m2_new_role;
INSERT INTO sys_role_permission (role_id, permission_id)
SELECT r.id, p.id FROM sys_role r CROSS JOIN sys_permission p
WHERE @m2_new_role AND r.code = 'CAMPUS_APPROVER' AND p.code = 'classroom:approve:l2';

SET @m2_new_role = NOT EXISTS (SELECT 1 FROM sys_role WHERE code = 'ADMIN');
INSERT INTO sys_role (code, name, status, created_at, updated_at)
SELECT 'ADMIN', '系统管理员', 'ACTIVE', UTC_TIMESTAMP(6) + INTERVAL 8 HOUR, UTC_TIMESTAMP(6) + INTERVAL 8 HOUR
WHERE @m2_new_role;
INSERT INTO sys_role_permission (role_id, permission_id)
SELECT r.id, p.id FROM sys_role r CROSS JOIN sys_permission p
WHERE @m2_new_role AND r.code = 'ADMIN'
  AND p.code IN ('user:manage', 'role:manage', 'permission:read',
                 'classroom:read:all', 'classroom:integration:retry');
SET @m2_new_role = NULL;
