# 后端接入与验收

首轮实现对应 #13 至 #27，联调修复对应 #32 至 #42。按 [ADR-013](decisions/ADR-013-shared-directory.md) 调整教室归属。M2 身份、申请、审批、发件箱、历史分别沿用并适配 chenkejun 在 #2、#3、#4、#5、#6 中的实现。以本次入库的 [HTTP 契约](api/README.md) 为准。

## 初始化与登录

- 三服务读取相同的 `JWT_SHARED_SECRET`，至少 32 字节。按服务单独设置 MySQL 账号，应用仅连接自己的数据库。容器网络默认访问 `http://m1:8081`、`http://m2:8082` 和 `http://m3:8083`，可用 `CAMPUS_M1_URL`、`CAMPUS_M2_URL`、`CAMPUS_M3_URL` 覆盖。
- 首个账号由 M2 在空用户表上初始化。通过环境变量注入一次性 `CAMPUS_ADMIN_PASSWORD`，至少 12 个字符且 UTF-8 不超过 72 字节。无默认密码。账号名为 `admin`。初始化后移除变量，重新运行不会重设密码。已有栈可在相同应用网络和 M2 配置下启动一次 M2，附加 `--spring.main.web-application-type=none --campus.jobs=false`，该进程初始化后退出。CI 只在隔离项目中执行该步骤。
- `POST /api/auth/login` 接收 username 与 password。后续使用 `Authorization: Bearer <accessToken>`。登录有效期 15 分钟。M2 关键操作复核当前权限，M1/M3 已签发令牌的授权变更在重登或到期后生效。服务间令牌有效期 60 秒，按接收服务和调用方验权。不得将服务令牌发给浏览器。
- M2 的 `/users` 支持分页、创建、修改，`/users/{id}/status` 与 `/users/{id}/roles` 管理状态和角色。修改本人密码使用 `PUT /auth/password`，管理员重置使用 `PUT /users/{id}/password`。授权目录在 `/roles`、`/permissions` 和 `/roles/{id}/permissions`。系统拒绝停用最后一个有效管理员。
- 系统不预建学生或审批人员。为报修人分配 STUDENT，为申请人追加 APPLICANT 并填写院系。一级审批人配置同院系和 DEPT_APPROVER，二级审批人配置 CAMPUS_APPROVER。维修人员使用 MAINTAINER。为收件人维护有效邮箱。

## 数据归属与业务边界

1. 首次通过 M1 请求 `GET /rooms` 会把旧库所有教室按原 ID 导入公共目录，包括停用记录。仅空库使用公共模板和演示座位。迁移前备份三库，避免旧版应用同时写入。M2 目录版本单调递增。M1 的 room 只保存投影，新建和修改转交 D。目录暂时不可用时新占用失败，历史与个人取消仍可用。
2. M1 路径使用网关前缀 `/api/m1`。教室查询支持 building、department，座位查询支持 hasPower 和成组传入的 date、startHour、endHour。区间左闭右开，以北京时间为准。个人预约默认最多 4 小时。系统按教室串行裁决个人、整室和维修请求。个人来源在 seat_occupation，整室来源在 room_allocation_command 和 room_allocation_fact，维修来源在 repair_off_shelf。大屏取码需要 room:manage。签到、违约和清退在本库按行加锁。利用率为所选日期内当前启用座位的个人占用小时数除以当前开放容量，未保留过去的开放时间快照。
3. M2 `GET /approvals/reviewed` 只查询本人已处理的申请。初审限当前有初审权限且申请院系与本人相同，复审限当前有复审权限且存在初审通过记录。可选 `date`（上海时间处理日，YYYY-MM-DD）、`room`（教室名包含）、`decision`（本人 APPROVE 或 REJECT）、`page`（从 1 开始）、`size`（默认 10，最大 100）。按处理时间、申请 ID 倒序返回 total、records。每项包含 application、level、decision、comment 和 reviewedAt。申请当前状态与本人决定独立，时间线复用原历史查询及权限边界。

   M2 `POST /applications` 使用 Idempotency-Key。默认整室上限 8 小时，审批截至提交后 24 小时或预约开始时间中较早者。一级按院系，二级按校级授权，同一人不可兼任本单两级或自审。二审后先进入 CONFIRMING，M1 确认后进入 APPROVED，冲突进入 CONFLICT。待审批被驳回或撤销时尚无占用。确认中到期会排入 RELEASE，M1 先收到 RELEASE 也会拦截迟到的 BLOCK。
4. M3 `/work-orders` 支持报修、查本人、查承接单与管理查询。派单后默认 24 小时超时，可通过 `CAMPUS_MAINTENANCE_SLA` 设置，改派不重置期限。超时只升级一次，通知最近派单人和当前维修员。开工须先确认下架，已有占用时返回冲突。网络异常保留待处理动作自动重试，待确认期间不可改派。驳回继续维修，验收通过仅恢复当前工单，全部工单解除后座位才可约。报修人及拥有全局查看与验收权限的管理员可以验收。维修人不能自行验收，仅报修人可评价一次。M2 V6 为已有派单和全局查看权限的内置 ADMIN 补充验收授权，需重新登录获取新权限。
5. 三库各自记录写请求审计，省略请求体、令牌和口令。M1 预约提醒和清退、M2 审批结果、M3 派单和工单进度使用持久任务。M3 使用 `MAIL_HOST`、`MAIL_PORT`、`MAIL_USERNAME`、`MAIL_PASSWORD` 和 `MAIL_FROM` 发送。SMTP 接收后进程意外退出可能导致重复投递。缺少收件地址或发送失败时保留记录并退避重试。

## 整教室预约取消与提前结束（R2-05、RX-01，#66）

申请人调用 `POST /api/m2/applications/{id}/cancel`，请求体中的 `expectedVersion` 取自「我的申请」返回的 `version`。只有本人可操作。其他人收到 404，旧版本或状态不允许时返回 409。重复取消返回当前进度，不再发出第二条释放命令。

| 北京时间和申请状态 | 处理结果 | 对座位的影响 |
|---|---|---|
| 待初审或待复审且未过审批截止时间 | CANCELLED | 尚无占用 |
| 已通过，开始前 | CANCELLING → CANCELLED | 释放原预约全部小时格 |
| 已通过，开始时刻起至结束前 | ENDING_EARLY → ENDED_EARLY | 释放当前及后续小时格，保留过去的整小时记录 |
| 已到结束时刻或仍在确认占用 | 拒绝操作 | 无变化 |

申请状态、操作者、历史与释放命令同事务提交。M2 通过原有 outbox 发送 RELEASE，仅在收到匹配的成功回执后完成状态变更。网络失败会以相同命令号和时段重试。前端在「我的申请」自动刷新处理中的记录。已过去的开始时间仍受个人预约规则限制。

## 学生提前离开（R1-08，#69）

本人签到后、预约结束前调用 `POST /api/m1/reservations/{id}/checkout`，无需请求体。M1 按北京时间在锁定预约后判断时间，包含提前签到和跨日签到。成功后状态为已完成（2），保留原时段和 `checkinTime`，记录 `checkoutTime`。V7 新增该可空列，正常到期或旧记录为空。提前离开不计违约。非本人返回 404，未签到、已取消或自然到期返回 409。重复提交提前离开的预约返回原结果。

同一事务只删除本单当前及以后小时格，已过去的整小时仍计入利用率。开始前提前离开会释放整段。新预约仍须从未来整点开始，整室和维修限制照常生效。

## 个人预约冲突（R1-02、R1-06，#52）

创建和再次预约时，M1 检查本人在目标日期的待签到、已签到预约。已约 10–12 时就不能再约任意教室的 11–13 时，可以约 12–13 时。重叠请求返回 HTTP 409，业务码为 `40901`。取消或未签到清退后释放相应时段。

V6 为 `seat_occupation` 增加 `(user_id, date, hour_slot)` 唯一约束。新预约按小时写入用户 ID，跨教室并发冲突会回滚整笔预约。升级前的占用保留空的 `user_id`，已有重叠记录原样保留。服务从 `booking` 检查有效预约，覆盖升级前的数据。

## 验收与交接

- Java 17 和 Docker 下运行 `./mvnw -B -ntp clean verify`。包括 MySQL 8.4 空库与升级、旧房间 ID、幂等种子、审批超时补偿、并发抢占、违约边界、派单超时、下架重试和邮件重试。
- CI 通过 [backend_flow.py](../services/tests/backend_flow.py) 对三个实际服务执行登录、授权、两级审批、时段查询、维修返工和评价，再执行原预约冲突、归属、释放和重建后持久化断言。测试账号和口令仅存在于一次性测试环境。
- nginx 将管理请求交给 M1 验权。匿名管理访问返回 401，权限不足返回 403，外网禁止调用 M1 的 integration 接口。教室新增、修改和大屏取码需要 `room:manage`，座位维护及含停用座位的 `GET /api/m1/admin/rooms/{id}/seats` 需要 `seat:manage`，系统参数需要 `config:manage`。
- 已登录用户以 `GET /api/m1/reservations/policy` 获取 maxHours。M1 预约及 M2 申请拒绝小数小时。大屏查询管理教室列表后仅显示启用教室。运营统计使用 `GET /api/m1/stats/rooms`，需要 `reservation:read:all`，可回查停用教室的历史记录。学生可预约目录仍受院系限制。
- [邮件验收](../services/tests/mail_flow.py) 在 CI 隔离数据中调整提前提醒和签到窗口，检查 Mailpit 的收件人、正文、重复投递及真实动态码签到。默认时间边界由 BookingLifecycleTest 验证。测试不发送到校外邮箱。[浏览器回归](../frontend/tests/live.mjs) 使用同一套网关与数据库。生产 SMTP 不在本次验证范围内。
