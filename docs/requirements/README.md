# 需求基线与追踪矩阵

[期末现场验收](../course/期末验收.md)覆盖空库部署、提交触发、结构升级、生产回退和跨模块写回。

> 任务书要求："每条需求能指出对应的实现与验证方式；未完成的部分明确记录，而不是从清单中消失。缺少验收标准的需求不算完整的需求。"

[CD 回执](../../deploy/pull/feedback.md)覆盖 RD-04、R1-01 对应的网关交付验证。工作流与回传程序已实现，各环境是否完成运维接入以实际部署记录为准。

## 使用规则

- 每条需求一行，需求 ID 规则：`R<模块>-<序号>`（公共层 `RD-<序号>`，跨模块 `RX-<序号>`）
- **状态**只允许：`已实现 / 进行中 / 未开始 / 明确放弃（附原因）`
- PR/MR 描述必须引用其覆盖的需求 ID；验收方式必须可执行（测试用例 / 演示步骤）

M3 细化方案见 [M3 开发计划](../m3/M3开发计划.md) 与 [M3 验收清单](../m3/M3验收清单.md)，实际执行结果见 [M3 首轮实现记录](../m3/M3首轮实现记录.md) 与 [派单改派实现记录](../m3/M3派单改派实现记录.md)。设计候选仍待评审，用例设计和局部测试不代表整项需求已实现。

前端实现位置、可执行验收步骤和未联调边界见[前端验收表](../../frontend/README.md#验收表)。[整栈验收](../../frontend/tests/nginx.mjs)验证生产登录页加载、子路由与同源教室查询（RD-04、R1-01）。演示数据、候选接口和页面可达性不计作真实登录或后端业务交付。

#32–#42 的联调验收分两类。[真实浏览器](../../frontend/tests/live.mjs) 经网关覆盖管理、统计、预约与审批和报修结果。[邮件验收](../../services/tests/mail_flow.py) 覆盖三模块通知及动态码签到。审批到期、未签到违约和维修超时的时间边界由下表数据库测试验证。

本表记录后端实现。执行 `./mvnw -B -ntp verify` 验证模块。表中的[跨服务验收](../../services/tests/backend_flow.py)由 CI 在隔离空库调用三个实际服务。服务器接入条件和剩余验证项见[后端说明](../backend.md)。

## 追踪矩阵

| 需求 ID | 描述 | 来源 | 实现位置 | 验证方式 | 状态 |
|---|---|---|---|---|---|
| R1-01 | 自习室及座位查询、条件筛选，已预约、整室占用和维修中的座位置灰不可选 | 任务书附件1 | M1 RoomService、SeatService、前端 Seats.vue | RoomSeatApiTest、BookingLifecycleTest、gateway.spec.ts、campus.spec.ts、live.mjs | 已实现 |
| R1-02 | 整点预约，单次默认最多 4 小时可调。同一用户在重叠时段只能占一个座位，跨教室同样生效 | 任务书附件1、#52 | M1 ReservationService、教室行锁、座位与用户小时唯一约束 | ReservationApiTest、BookingLifecycleTest、UserOccupationMigrationTest、前端 live.mjs | 已实现 |
| R1-03 | 动态签到码生成与学生签到 | 任务书附件1 | M1 CheckinService 动态码与签到窗口 | CheckinApiTest | 已实现 |
| R1-04 | 预约前 15 分钟 / 开始后 10 分钟提醒 | 任务书附件1 | M1 BookingJobs 到期扫描，M3 MailQueue | BookingLifecycleTest、WorkOrderDispatchMySqlTest | 已实现 |
| R1-05 | 开始后 15 分钟未签到自动取消、记录违约 | 任务书附件1 | M1 BookingJobs 超时清退、违约与通知同事务 | BookingLifecycleTest | 已实现 |
| R1-06 | 历史预约查询、再次预约时按目标日期复核本人时段冲突 | 任务书附件1、#52 | M1 ReservationController、ReservationService.repeat | ReservationApiTest、campus.spec.ts、CI 重建后查历史 | 已实现 |
| R1-07 | 预约与座位利用统计 | 任务书附件1 | M1 StatsController，按当前启用座位和开放时间折算容量 | StatsApiTest、BookingLifecycleTest | 已实现 |
| R1-08 | 学生签到后可提前离开，保留签到及离开时间，释放剩余占用，计为已完成 | #69 | M1 ReservationService.checkout、V7、前端 Bookings | EarlyCheckoutTest、campus.spec.ts、live.mjs | 已实现 |
| RD-01 | 教室管理（登记/停用/开放时间/院系） | 分工方案 | D Space、M2 SpaceDirectory、M1 RoomProjection | IdentityDatabaseTest、RoomSeatApiTest、跨服务验收 | 已实现 |
| RD-02 | 座位管理（登记/停用/插座标记） | 分工方案 | M1 SeatService、AdminController | RoomSeatApiTest、跨服务验收 | 已实现 |
| R2-01 | 整教室预约申请（教室/时间/用途） | 任务书 | M2 ApplicationApi、ApplicationRules | ApplicationRulesTest、跨服务验收 | 已实现 |
| R2-02 | 申请权限校验 | 任务书 | M2 IdentityAccess 复核当前授权与院系 | IdentityManagementTest、跨服务验收 | 已实现 |
| R2-03 | 两级审批（通过/驳回） | 任务书 | M2 ApprovalRules、ApplicationApi、ApplicationHistoryRules | ApprovalRulesTest、IdentityDatabaseTest.reviewedSeparatesPersonalDecisionsFromCurrentStatus、前端已办与时间线测试、跨服务验收 | 已实现 |
| R2-04 | 超时自动撤销 | 任务书 | M2 ApplicationApi.expire 到期扫描与释放补偿 | IdentityDatabaseTest、ApprovalRulesTest | 已实现 |
| R2-05 | 申请人取消已通过的整室预约或提前结束使用，结束后拒绝操作 | #66 | M2 ApprovalRules、ApplicationApi、ApplicationHistoryRules，前端 Applications | ApprovalRulesTest、ReservationCancellationTest、前端时间边界与真实浏览器复约 | 已实现 |
| RD-03 | 用户管理 | 分工方案 | M2 IdentityApi、UserManagementService | IdentityManagementTest、跨服务验收 | 已实现 |
| RD-04 | 登录与 JWT 认证 | 分工方案 | M2 IdentityApi、common/security | BookingLifecycleTest、跨服务验收 | 已实现 |
| RD-05 | RBAC 角色权限 | 分工方案 | M2 RoleManagementService、AuthorizationMapper | IdentityManagementTest、IdentityMigrationTest | 已实现 |
| R3-01 | 故障上报、查询与历史跟踪 | 任务书/分工方案 | M3 WorkOrderApi、WorkOrderService | WorkOrderMySqlTest、跨服务验收 | 已实现 |
| R3-02 | 派单与维修状态更新 | 任务书 | M3 WorkOrderDispatchService、ResolutionService | WorkOrderDispatchMySqlTest、跨服务验收 | 已实现 |
| R3-03 | 维修超时自动升级 | 任务书 | M3 ResolutionService.escalate，升级给派单人及维修员 | WorkOrderDispatchMySqlTest | 已实现 |
| R3-04 | 完工验收（通过/驳回）与评价 | 任务书 | M3 ResolutionService，返工、报修人或管理员验收和报修人单次评价 | 跨服务验收 | 已实现 |
| RD-06 | 统一邮件通知服务 | 分工方案 | M3 MailQueue，入队去重与 SMTP 失败退避 | WorkOrderDispatchMySqlTest、Mailpit 邮件验收 | 已实现 |
| RD-07 | 操作审计公共组件 | 分工方案 | common CampusConfig 写请求审计，各服务独立 audit_log | BookingLifecycleTest、AuditAspectTest | 已实现 |
| RX-01 | M2 审批通过 → M1 锁定教室时段；驳回/超时回滚，取消或提前结束按申请释放 | 任务书 | M2 OutboxExecutor、M1 IntegrationService.block | 跨服务验收、IntegrationApiTest、IdentityDatabaseTest | 已实现 |
| RX-02 | M3 维修中 → M1 座位下架；验收通过恢复 | 任务书 | M3 ResolutionService.sync、M1 IntegrationService.offShelf | 跨服务验收、BookingLifecycleTest、WorkOrderDispatchMySqlTest | 已实现 |
| RX-03 | M1 座位状态记录写入来源（M1/M2/M3） | 任务书 | M1 seat_occupation、room_allocation_command、repair_off_shelf | IntegrationApiTest、BookingLifecycleTest | 已实现 |
