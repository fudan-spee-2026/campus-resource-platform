# 需求基线与追踪矩阵

> 任务书要求："每条需求能指出对应的实现与验证方式；未完成的部分明确记录，而不是从清单中消失。缺少验收标准的需求不算完整的需求。"

## 使用规则

- 每条需求一行，需求 ID 规则：`R<模块>-<序号>`（公共层 `RD-<序号>`，跨模块 `RX-<序号>`）
- **状态**只允许：`已实现 / 进行中 / 未开始 / 明确放弃（附原因）`
- PR/MR 描述必须引用其覆盖的需求 ID；验收方式必须可执行（测试用例 / 演示步骤）

M3 细化方案见 [M3 开发计划](../m3/M3开发计划.md) 与 [M3 验收清单](../m3/M3验收清单.md)，实际执行结果见 [M3 首轮实现记录](../m3/M3首轮实现记录.md) 与 [派单改派实现记录](../m3/M3派单改派实现记录.md)。设计候选仍待评审，用例设计和局部测试不代表整项需求已实现。

前端实现位置、可执行验收步骤和未联调边界见[前端验收表](../../frontend/README.md#验收表)。[整栈验收](../../frontend/tests/nginx.mjs)验证生产登录页加载、子路由与同源教室查询（RD-04、R1-01）。演示数据、候选接口和页面可达性不计作真实登录或后端业务交付。

## 追踪矩阵

| 需求 ID | 描述 | 来源 | 实现位置 | 验证方式 | 状态 |
|---|---|---|---|---|---|
| R1-01 | 自习室及座位查询、条件筛选 | 任务书附件1 | m1 RoomController/SeatController（GET /rooms、/rooms/{id}/seats?hasPower=） | RoomSeatApiTest、[插座筛选与预约验收](../../deploy/bin/smoke.sh) | 进行中 |
| R1-02 | 座位预约与冲突检测（整点、单次≤4h、参数可调） | 任务书附件1 | m1 ReservationService（双层防超卖：预检+UNIQUE 兜底） | ReservationApiTest、[重复抢座与取消释放](../../deploy/bin/smoke.sh) | 进行中 |
| R1-03 | 动态签到码生成与学生签到 | 任务书附件1 | m1 CheckinService（码轮换+录码签到） | 待补充（接口测试） | 进行中 |
| R1-04 | 预约前 15 分钟 / 开始后 10 分钟提醒 | 任务书附件1 | m1 调度 + M3 通知组件 | 待补充 | 未开始 |
| R1-05 | 开始后 15 分钟未签到自动取消、记录违约 | 任务书附件1 | m1 调度 | 待补充 | 未开始 |
| R1-06 | 历史预约查询、再次预约 | 任务书附件1 | m1 ReservationController（GET /reservations、POST /{id}/repeat） | ReservationApiTest、[重建后历史查询](../../deploy/bin/ci.sh) | 进行中 |
| R1-07 | 预约与座位利用统计 | 任务书附件1 | m1 StatsController（粗口径，精确口径 TODO V7） | 待补充 | 进行中 |
| RD-01 | 教室管理（登记/停用/开放时间/院系） | 分工方案 | m1 RoomService、AdminController | RoomSeatApiTest、CI 空库种子查询 | 进行中 |
| RD-02 | 座位管理（登记/停用/插座标记） | 分工方案 | m1 SeatService、AdminController | RoomSeatApiTest、CI 空库座位查询 | 进行中 |
| R2-01 | 整教室预约申请（教室/时间/用途） | 任务书 | m2 application | 待补充 | 未开始 |
| R2-02 | 申请权限校验 | 任务书 | m2 rbac | 待补充 | 未开始 |
| R2-03 | 两级审批（通过/驳回） | 任务书 | m2 approval | 待补充 | 未开始 |
| R2-04 | 超时自动撤销 | 任务书 | m2 调度 | 待补充 | 未开始 |
| RD-03 | 用户管理 | 分工方案 | m2 user | 待补充 | 未开始 |
| RD-04 | 登录与 JWT 认证 | 分工方案 | m2 auth + common/security | 待补充 | 未开始 |
| RD-05 | RBAC 角色权限 | 分工方案 | m2 rbac | 待补充 | 未开始 |
| R3-01 | 故障上报、查询与历史跟踪 | 任务书/分工方案 | m3 repair WorkOrderService + MyBatisWorkOrderStore；HTTP/身份/教室真实接入待补 | WorkOrderServiceTest、WorkOrderMySqlTest；范围见 M3 首轮实现记录 | 进行中 |
| R3-02 | 派单与维修状态更新 | 任务书 | m3 dispatch WorkOrderDispatchService + MyBatisWorkOrderStore.assign；开工/完工与 HTTP/真实 M2 接入待补 | WorkOrderDispatchServiceTest 本地通过；MySQL 测试与 PR #8 CI 结果见派单改派实现记录 | 进行中 |
| R3-03 | 维修超时自动升级 | 任务书 | m3 调度 | 待补充 | 未开始 |
| R3-04 | 完工验收（通过/驳回）与评价 | 任务书 | m3 acceptance | 待补充 | 未开始 |
| RD-06 | 统一邮件通知服务 | 分工方案 | m3 notification + MailPit | 待补充 | 未开始 |
| RD-07 | 操作审计公共组件 | 分工方案 | common/audit + 各服务 | 待补充 | 未开始 |
| RX-01 | M2 审批通过 → M1 锁定教室时段；驳回/超时回滚 | 任务书 | m1 IntegrationService.block + room_allocation_fact（教室级权威，A03）；扩展字段 TODO(A04) | 待补充（联调 E05/E06） | 进行中 |
| RX-02 | M3 维修中 → M1 座位下架；验收通过恢复 | 任务书 | m1 IntegrationService.offShelf + repair_off_shelf；覆盖政策 TODO(A05) | 待补充（联调 E05） | 进行中 |
| RX-03 | M1 座位状态记录写入来源（M1/M2/M3） | 任务书 | m1 seat_occupation.source + room_allocation_fact + booking.cancel_reason | 待补充 | 进行中 |
