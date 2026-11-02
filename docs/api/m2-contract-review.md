# M2 S1 跨模块契约评审包

> 状态：草案，G01～G04 未评审。日期：2026-11-01。
> 本文件和快照是具体评审材料；没有修改现有 Java DTO 或服务端实现。
> 主计划：[M2开发计划.md](../../M2开发计划.md)；执行记录：[M2验收清单.md](../../M2验收清单.md)。

## 1. 快照范围及使用方法

| 文件 | 范围 | 使用边界 |
|---|---|---|
| snapshots/m2-openapi.json | M2 用户/RBAC/申请/审批/补偿任务 API 草案 | 实施前评审基线；不是运行中服务导出结果 |
| snapshots/m1-openapi.json | M2 依赖的教室详情、占用/释放、占用核查子集 | 不是 M1 全模块 OpenAPI，不删除或取代 M1 其他业务 |
| snapshots/m3-openapi.json | M2 依赖的邮件通知接收子集 | 不是 M3 工单服务全量 API |

草案的 info/x-review-status 和 x-contract-scope 明确其未评审状态。未来服务导出时必须先比对，不得用导出覆盖未实现或未评审的语义。其他组已有快照时应在其完整快照中合并变更，不能覆盖为子集。

## 2. M2 通用约定

- OpenAPI 3.0.3，服务器路径以内部 M2 :8082 为准；经 nginx 普通业务前缀 /api/m2，认证推荐入口 /api/auth。
- 统一 ApiResponse 的 code/message/data；成功 code=0；错误响应 data 可省略。
- 用户/角色/申请/outbox 的 BIGINT 对外用十进制字符串；M1 roomId 沿用现有 Long JSON 数值，暂不在本轮擅自改变 M1 类型。
- 时间输入 date 为 YYYY-MM-DD、startHour/endHour 为整数；输出时间为带时区偏移的 ISO 8601，规则时区 Asia/Shanghai。
- page 从 1、size 默认 20/上限 100；返回 records/total/page/size；稳定倒序 createdAt,id。
- 变更请求拒绝未知字段或明确只接收 DTO 白名单；applicantId、状态和院系快照由后端生成。
- 申请提交 Idempotency-Key 必填，1～128 字符；哈希基于规范化载荷；同 key 不同载荷为 HTTP 409。
- approve/reject/cancel 传 expectedVersion；旧版本 409。本人重复撤销 CANCELLED 返回原结果；重复审批不重复写记录。
- 用途及审批意见使用计划规定长度；密码 BCrypt 至少 12 字符、UTF-8 至多 72 字节，不能仅按字符数校验。
- 数据库/网络错误不返回堆栈。401/403/404/409/503 使用真实 HTTP 状态；错误码由实现时的 M2 错误码表一次登记并查重。
- 写操作可见权限不替代对象/院系范围校验；不可见对象统一 404。

## 3. G01：M1 占用协议

### 3.1 对现有 RoomBlockRequest 的拟议扩展

原字段 roomId/date/hourSlots/action/refId 保留；以下新增字段必须先经 M1 组评审，当前不能直接改 common/contract：

| 字段 | 约定 | 目的 |
|---|---|---|
| allocationRef | 稳定字符串，如 m2:1001；BLOCK/RELEASE 相同 | 只操作该份申请的占用 |
| refId | 命令唯一键，如 m2:1001:BLOCK:1 | 同命令去重，重试保持不变 |
| desiredVersion | BLOCK=1，RELEASE=2；同归属单调递增 | 乱序和迟到请求不复活占用 |
| validBefore | BLOCK 必填，等于 expiresAt；RELEASE 不要求 | M1 不接受已过期的新锁定 |

RELEASE 携带与原申请相同的教室/时段/归属，M1 还需校验归属已绑定的资源；不能用同归属换教室或扩大时段。保留释放版本/tombstone，不以“删除记录”代替取消状态。

### 3.2 响应与幂等

- 成功返回 result=APPLIED/ALREADY_APPLIED/STALE、allocationRef、refId、effectiveVersion、occupancyStatus=BLOCKED/RELEASED/NONE。
- 明确资源冲突返回 HTTP 409；无部分占用。HTTP 5xx/超时为未知或可重试，不能直接当作业务冲突。
- 重试同命令同载荷没有二次副作用；同 key 不同载荷为 409。
- 资源版本已前进时，返回当前权威状态与 effectiveVersion，不能机械回放历史 BLOCKED 让调用方误认为仍占用。
- 上一条是对现有注释“相同结果”的必要细化，属于需 M1 认可的协议演进，不冒充原 DTO 已保证。
- M2 只在本地仍 CONFIRMING、未到期且响应与当前版本匹配时进入 APPROVED。
- GET /integration/rooms/allocations/{allocationRef} 提供有权限的状态核查；未见归属返回 NONE/version=0，不与网络错误混淆。

### 3.3 必须由 M1 实现的原子性

同一教室/时段所有座位一次占用或全不占用；与个人预约、M3 维修下架使用同一最终冲突约束。释放只解除该申请的 M2_APPROVAL 来源，不恢复维修或其他预约。

M2 worker 即使本地停止旧任务，也无法阻止已在网络中的 BLOCK；最终乱序防线必须在 M1。

## 4. G03：教室详情与院系

- 拟新增 GET /rooms/{id}：保留现有 id/name/building/department/openTime/closeTime/status，增加明确 departmentCode。
- department 为展示文本；departmentCode 为双方约定的稳定院系代码；null 表示全校教室，不能把名称和代码混作同一字段。
- status=1 为可申请；其他状态拒绝；是否维修和实时占用仍以最终 BLOCK 原子检查为准。
- openTime/closeTime 使用本地 24 小时时分秒；closeTime=00:00 表示当日结束边界 24:00。不能用 Java LocalTime 的简单大小比较误判该边界。
- 其他非午夜的倒置开放区间首版不支持；整点预约必须完整包含在开放区间中。
- 院系代码、全校标识及是否允许跨院系申请须明确确认；当前 B06 是待评审默认策略。
- 提交阶段做教室有效性/开放时间预检，不要求为首版额外建立能“保证可占用”的查询；最终成功仍只能由 BLOCK 决定。

## 5. G02：身份与权限

具体 claims、生命周期和兼容方案见 [ADR-005](../decisions/ADR-005-m2-identity-contract.md)。

必须确认：用户/服务两种 kind、按 kind 校验受众、15 分钟失效窗口、部门代码、公共权限编码、common 调用方更新策略。

M2 自身权限初始目录：

| 权限 | 用途 |
|---|---|
| user:manage | 账号创建、资料、启停和重置密码 |
| role:manage | 角色及用户角色、角色权限分配 |
| permission:read | 查询已经实现的权限目录 |
| classroom:apply | 创建整教室申请 |
| classroom:read:all | 管理查询；不隐含审批权 |
| classroom:approve:l1 | 一级审批，叠加院系和自审约束 |
| classroom:approve:l2 | 二级审批，叠加自审和不同审批人约束 |
| classroom:integration:retry | 异常任务查询和重试 |

服务权限 integration:rooms:block 和 integration:notifications:send 不属于人类角色可分配目录；M1/M3 的业务权限需由所属组补全，不由 M2 猜测。

## 6. G04：通知与审计

通知草案 POST /integration/notifications：

- eventId 作为全局去重键；同 key 不同载荷冲突。
- applicationId、templateCode、occurredAt、recipients[{userId,email}]、parameters。
- M2 根据自己用户库解析可信收件人，不将用户提交的任意 email 当作可通知目标；M3 不跨库访问 M2。
- 模板：申请提交/下一审批、成功、驳回、超时、撤销、最终冲突。parameters 只含预定文本字段，不直接发送任意 HTML。
- M3 接收并持久化后才返回 ACCEPTED/ALREADY_ACCEPTED；响应丢失重试不重复发送。不能先返回成功再只保存在内存中。
- 邮件投递状态由 M3 管理；M2 的 HTTP 投递成功不等同于收件人已读。
- 通知为独立 outbox 事件，失败不回滚预约结果；重试复用 eventId。
- 在服务身份方案中，M2→M3 的 aud=campus-m3、scope=integration:notifications:send；不得复用 M1 的受众令牌。

审计复用 common 的框架；M2 提供 AuditWriter。当前切面序列化所有入参，登录/改密方法不能直接打注解。脱敏需要由 M3 组确认安全摘要接入，不擅自更改公共审计行为。

## 7. 评审必须逐项给出的结论

| 门禁 | 评审问题 | 确认人/日期/结论 |
|---|---|---|
| G01 | 新字段、响应、原子性、同 key 不同载荷、释放隔离、版本/tombstone、截止、核查接口 | 待记录 |
| G02 | claims/受众、权限目录、服务身份、失效窗口、兼容/发布顺序 | 待记录 |
| G03 | 详情字段、院系代码/全校标识、开放边界、跨院系政策 | 待记录 |
| G04 | 通知去重/持久化/模板/收件人、服务身份、审计脱敏 | 待记录 |

拒绝项记录原因与替代方案，先更新 CR/计划/快照，后写实现。没有反馈不等于同意；M2 用户的单人开发授权不替代其他组确认。
