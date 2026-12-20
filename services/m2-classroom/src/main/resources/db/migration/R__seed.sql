-- Human permissions only. No accounts, passwords or service scopes.
-- Catalog additions do not re-grant permissions to an existing role.
INSERT INTO sys_permission (code, name, module, created_at, updated_at)
VALUES
    ('room:manage', '管理教室', 'm1', UTC_TIMESTAMP(6) + INTERVAL 8 HOUR, UTC_TIMESTAMP(6) + INTERVAL 8 HOUR),
    ('seat:manage', '管理座位', 'm1', UTC_TIMESTAMP(6) + INTERVAL 8 HOUR, UTC_TIMESTAMP(6) + INTERVAL 8 HOUR),
    ('reservation:read:all', '查看预约统计', 'm1', UTC_TIMESTAMP(6) + INTERVAL 8 HOUR, UTC_TIMESTAMP(6) + INTERVAL 8 HOUR),
    ('config:manage', '配置预约规则', 'm1', UTC_TIMESTAMP(6) + INTERVAL 8 HOUR, UTC_TIMESTAMP(6) + INTERVAL 8 HOUR),
    ('maintenance:read:all', '查看全部工单', 'm3', UTC_TIMESTAMP(6) + INTERVAL 8 HOUR, UTC_TIMESTAMP(6) + INTERVAL 8 HOUR),
    ('maintenance:dispatch', '派单', 'm3', UTC_TIMESTAMP(6) + INTERVAL 8 HOUR, UTC_TIMESTAMP(6) + INTERVAL 8 HOUR),
    ('maintenance:report', '报修', 'm3', UTC_TIMESTAMP(6) + INTERVAL 8 HOUR, UTC_TIMESTAMP(6) + INTERVAL 8 HOUR),
    ('maintenance:read:self', '查看本人报修', 'm3', UTC_TIMESTAMP(6) + INTERVAL 8 HOUR, UTC_TIMESTAMP(6) + INTERVAL 8 HOUR),
    ('maintenance:accept', '验收', 'm3', UTC_TIMESTAMP(6) + INTERVAL 8 HOUR, UTC_TIMESTAMP(6) + INTERVAL 8 HOUR),
    ('maintenance:evaluate', '评价', 'm3', UTC_TIMESTAMP(6) + INTERVAL 8 HOUR, UTC_TIMESTAMP(6) + INTERVAL 8 HOUR),
    ('maintenance:work', '维修', 'm3', UTC_TIMESTAMP(6) + INTERVAL 8 HOUR, UTC_TIMESTAMP(6) + INTERVAL 8 HOUR),
    ('maintenance:read:assigned', '查看承接工单', 'm3', UTC_TIMESTAMP(6) + INTERVAL 8 HOUR, UTC_TIMESTAMP(6) + INTERVAL 8 HOUR),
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
INSERT INTO sys_role_permission(role_id,permission_id)
SELECT r.id,p.id FROM sys_role r CROSS JOIN sys_permission p
WHERE @m2_new_role AND r.code='STUDENT' AND p.code IN ('maintenance:report', 'maintenance:read:self', 'maintenance:accept', 'maintenance:evaluate');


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
INSERT INTO sys_role_permission(role_id,permission_id)
SELECT r.id,p.id FROM sys_role r CROSS JOIN sys_permission p
WHERE @m2_new_role AND r.code='ADMIN' AND p.code IN ('room:manage', 'seat:manage', 'reservation:read:all', 'config:manage', 'maintenance:read:all', 'maintenance:dispatch', 'maintenance:accept');

INSERT INTO sys_role_permission (role_id, permission_id)
SELECT r.id, p.id FROM sys_role r CROSS JOIN sys_permission p
WHERE @m2_new_role AND r.code = 'ADMIN'
  AND p.code IN ('user:manage', 'role:manage', 'permission:read',
                 'classroom:read:all', 'classroom:integration:retry');
SET @m2_new_role = NOT EXISTS (SELECT 1 FROM sys_role WHERE code = 'MAINTAINER');
INSERT INTO sys_role (code, name, status, created_at, updated_at)
SELECT 'MAINTAINER', '维修人员', 'ACTIVE', UTC_TIMESTAMP(6) + INTERVAL 8 HOUR, UTC_TIMESTAMP(6) + INTERVAL 8 HOUR
WHERE @m2_new_role;
INSERT INTO sys_role_permission(role_id,permission_id)
SELECT r.id,p.id FROM sys_role r CROSS JOIN sys_permission p
WHERE @m2_new_role AND r.code='MAINTAINER' AND p.code IN ('maintenance:work', 'maintenance:read:assigned');

SET @m2_new_role = NULL;

-- 仅首次导入且无旧数据时使用模板。
INSERT IGNORE INTO space_template(id,name,building,department,open_time,close_time,status) VALUES
(1,'HGX204','HGX','','08:00','22:00',1),
(2,'HGX206','HGX','','08:00','22:00',1),
(3,'文科图书馆302','文科图书馆','中文系','09:00','21:00',1);
