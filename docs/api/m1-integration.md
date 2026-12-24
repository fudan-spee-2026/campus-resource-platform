# 教室占用与维修下架 HTTP 对接说明

**提供方** M1 座位预约组　·　**调用方** M2 教室审批组、M3 物业报修组

**适用范围** [RX-01、RX-02、RX-03](../requirements/README.md)　·　**接口基线** [M1 OpenAPI 1.1.0](snapshots/m1-openapi.json)

M1 统一判断教室能否被占用。M2 按申请锁定指定日期的小时段，M3 按工单暂停整间教室的预约。两个调用方都应以 M1 的回执为准，不能根据前一次查座结果自行判定成功。

| 调用组 | 什么时候发 | M1 内部接口 | 成功后如何处理 |
|---|---|---|---|
| M2 | 二审通过，等待占用确认 | `POST /integration/rooms/block` · `BLOCK` | 收到 `BLOCKED`，复核版本和期限后通过申请 |
| M2 | 确认中到期，原锁定可能已生效 | 同上 · `RELEASE` | 解除本申请对应时段的占用 |
| M3 | 维修员申请开工 | `POST /integration/rooms/off-shelf` · `OFF_SHELF` | 收到下架回执后进入维修中 |
| M3 | 验收通过 | 同上 · `RESTORE` | 解除本工单的限制，其他工单仍有效 |

## 1. 三组接入前先核对

- **M1 组**提供服务内网地址，准备有启用座位的测试教室，给出开放时间和初始可约座位数。M1 管理座位和占用记录，按教室串行处理竞争请求。
- **M2 组**维护公共教室目录，给出约定的 `roomId`，负责申请编号、审批状态和超时补偿。M1 处理这些接口前会通过 HTTP 刷新目录，首次初始化也可能调用 M2 的目录引导接口。M3 与 M1 单独联调时也要保证目录可用，或在隔离测试中模拟目录。
- **M3 组**从公共目录选择教室，保证工单号唯一且始终对应同一间教室，负责开工和验收后的重试。三组均只读写自己的数据库。详见 [ADR-013](../decisions/ADR-013-shared-directory.md)。

### 地址与身份

| 项目 | 约定 |
|---|---|
| 服务地址 | Compose 网络内默认 `http://m1:8081`。本机直跑时可在调用方设置 `CAMPUS_M1_URL=http://127.0.0.1:8081` |
| 路由 | 直接拼接内部路径。浏览器网关拦截 `/api/m1/integration/**`，经网关调用会返回 403 |
| 请求头 | `Content-Type: application/json` 和 `Authorization: Bearer <服务 JWT>` |
| M2 身份 | `iss=m2`，`sub=svc-m2`，目标仅为 `m1`，可调用整室接口及占用核查 |
| M3 身份 | `iss=m3`，`sub=svc-m3`，目标仅为 `m1`，可调用维修接口 |
| 超时 | 公共客户端连接超时 2 秒、读取超时 5 秒。超时后 M1 可能已提交，重试要沿用原业务标识和请求体 |

项目内使用 `CampusHttp.call("m1", HttpMethod.POST, path, body)`。客户端自动签发有效期 60 秒的服务令牌，检查响应 `code == 0` 且 `data` 非空，直接返回 **data**。重试时重新签发令牌。密钥通过环境变量注入，禁止传递用户登录令牌或用 `X-User-Id` 代替服务身份。

以下示例使用教室 `206`、申请 `71` 和工单 `901`。联调时替换为隔离环境中的实际 ID 和可用日期。两个组分开测试，先解除整室占用再试维修，避免互相干扰。

## 2. M2 → M1　整教室锁定与释放

**POST** `/integration/rooms/block`　·　请求模型 [RoomBlockRequest](../../common/src/main/java/edu/fudan/campus/common/contract/RoomBlockRequest.java)

申请初审、待审批时驳回或撤销均不占座。二审通过后，M2 将申请置为 `CONFIRMING`，把锁定命令写入本地待发送表，再由后台任务请求 M1。

| 必填字段 | JSON 类型 | 传值规则 |
|---|---|---|
| `roomId` | integer/int64 | 公共目录的教室 ID，不传房间名称或座位 ID |
| `date` | string | 上海时间的使用日期，格式 `YYYY-MM-DD` |
| `hourSlots` | integer[] | 非空，按升序发送不重复的起始小时，取值 0–23。每个值代表一小时，左闭右开 |
| `action` | string | `BLOCK` 锁定，`RELEASE` 释放 |
| `refId` | string | 非空，最多 64 字符。格式为 `m2:<申请ID>:<动作>:<变更后申请版本>`，每条命令唯一 |

### 2.1 锁定 10:00–12:00

`[10,11]` 表示 10:00–11:00 和 11:00–12:00。把 12 放进数组会多锁一小时。

```json
{"roomId":206,"date":"2027-03-15","hourSlots":[10,11],"action":"BLOCK","refId":"m2:71:BLOCK:2"}
```

首次成功返回 HTTP 200，`data` 是对象。

```json
{
  "code": 0,
  "message": "ok",
  "data": {
    "refId": "m2:71:BLOCK:2",
    "result": "APPLIED",
    "effectiveVersion": 1,
    "occupancyStatus": "BLOCKED"
  }
}
```

- M1 检查教室启用状态、启用座位、开放时间、个人预约、其他申请和维修限制。任一小时冲突，整笔拒绝，其他小时也不锁定。
- `result` 表示本次命令是否首次执行，`occupancyStatus` 表示当前占用状态。重放成功命令可返回 `ALREADY_APPLIED`。**只有 `BLOCKED` 才能确认占用**，不能仅看 HTTP 200。
- `effectiveVersion` 是 M1 的占用版本，和 `refId` 最后的 M2 申请版本分开使用。M2 仅在申请仍为 `CONFIRMING`、版本匹配且未到期时推进到 `APPROVED`。此时若收到 404、409 或非 `BLOCKED` 回执，进入 `CONFLICT`。

### 2.2 确认中到期，补发释放

已通过的预约也能由申请人取消或提前结束。开始前释放全部小时格。使用中按北京时间冻结命令中的剩余小时格，例如 08–12 时的预约在 10:30 提前结束，发送 `hourSlots=[10,11]`，保留 08、09 两格历史。重试沿用原命令。部分释放后按申请汇总的历史状态仍可能为 BLOCKED，确认本次释放要核对命令的 refId 及 APPLIED 或 ALREADY_APPLIED 结果。

若二审后到期时仍未确认，M2 将申请置为 `EXPIRED` 并发送 `RELEASE`。沿用同一申请的教室、日期和全部小时，使用新的命令号。

```json
{"roomId":206,"date":"2027-03-15","hourSlots":[10,11],"action":"RELEASE","refId":"m2:71:RELEASE:3"}
```

```json
{"code":0,"message":"ok","data":{"refId":"m2:71:RELEASE:3","result":"APPLIED","effectiveVersion":2,"occupancyStatus":"RELEASED"}}
```

M1 用前两段 `m2:71` 识别同一申请，只释放属于它的时段。若释放先到，M1 仍记录命令，迟到的锁定返回 `ALREADY_APPLIED` 和 `RELEASED`，不会重新占座。若原锁定响应丢失，重发时用原 `refId` 和完全相同的参数，包括小时顺序。已记录的拒绝会复现原冲突，不能改参数沿用旧号。

### 2.3 M2 排查用的只读查询

**GET** `/integration/rooms/allocations/m2:71`，使用 M2 服务身份，无请求体。路径传申请归属 `m2:71`，不要传完整命令号。该接口已在 M1 实现，尚未列入上述 OpenAPI 快照，当前 M2 主流程不依赖它。

```json
{"code":0,"message":"ok","data":{"refId":"m2:71","result":"STALE","effectiveVersion":1,"occupancyStatus":"BLOCKED"}}
```

查询固定返回 `result=STALE`。看 `occupancyStatus` 判断状态。常见组合为 `BLOCKED/1`、`RELEASED/2`、`NONE/0`。查询依据是现存的时段记录。若只收到过释放、尚未写入过占用，查询可返回 `NONE`，迟到的锁定仍会被阻止。

## 3. M3 → M1　维修下架与恢复

**POST** `/integration/rooms/off-shelf`　·　请求模型 [SeatOffShelfRequest](../../common/src/main/java/edu/fudan/campus/common/contract/SeatOffShelfRequest.java)

仅上报和派单不影响选座。开工前，M3 先记录待下架动作，再请求 M1。维修限制作用于整间教室，不传日期、小时或座位列表。

| 必填字段 | JSON 类型 | 传值规则 |
|---|---|---|
| `roomId` | integer/int64 | 工单关联的公共教室 ID |
| `workOrderId` | string | 非空，最多 64 字符。M3 将数字工单 ID 转为字符串，下架和恢复使用同一个值 |
| `action` | string | `OFF_SHELF` 下架，`RESTORE` 恢复 |

### 3.1 维修员开工

```json
{"roomId":206,"workOrderId":"901","action":"OFF_SHELF"}
```

首次成功返回 HTTP 200。这里的 **data 是字符串**，不要按 M2 的对象结构读取。

```json
{"code":0,"message":"ok","data":"APPLIED"}
```

M3 只接受 `APPLIED` 或 `ALREADY_APPLIED`。确认下架后，工单从 `ASSIGNED` 进入 `IN_PROGRESS`。如果存在尚未结束的个人预约或整室占用，包括未来时段，M1 拒绝下架并保留原占用。

```json
{"code":40901,"message":"该教室存在已确认占用，请人工协调"}
```

收到 HTTP 409 时，M3 清除本次待下架动作，保持已派单，协调后重新开工。网络超时则保留待处理动作，确认期间不可改派。

### 3.2 验收通过

提交完工后仍保持下架。验收驳回时回到 `IN_PROGRESS`，无需再次下架。验收通过后，M3 先记录 `ACCEPTED` 和待恢复动作，再请求 M1。

```json
{"roomId":206,"workOrderId":"901","action":"RESTORE"}
```

```json
{"code":0,"message":"ok","data":"APPLIED"}
```

恢复只解除工单 `901`。若同一教室还有工单 `902` 未恢复，教室仍不可约。重复恢复或恢复先到时返回 `ALREADY_APPLIED`，该工单迟到的下架不会再次生效。新故障须使用新工单号。**工单验收通过和座位恢复可约要分开核验。**

## 4. 失败处理与联调排查

调用方按 HTTP 状态与业务码排查，错误响应可能省略 `data`，不要解析中文提示来判断分支。下表按 M1 内部接口列出，网关直接拦截时不保证返回相同 JSON。

| HTTP | 业务码 | 触发条件 | 优先排查 |
|---|---|---|---|
| 400 | `40000` | 缺字段、动作非法、小时为空或越界 | 调用组检查 JSON 类型、枚举拼写和时段转换 |
| 401 | `40100` | 服务令牌缺失、失效或目标错误 | 调用组检查目标 `m1`、时钟和环境配置，重新签发 |
| 403 | `40300` | 身份无权调用该路径 | 调用组检查是否混用了 M2、M3 或用户身份 |
| 404 | `40400` | 教室不存在，或新锁定时教室未启用 | M2 核对目录，M1 核对同步结果 |
| 409 | `40900` | 如同一工单号对应不同教室 | M3 核对工单号与教室绑定 |
| 409 | `40901` | 目标资源已有冲突占用 | M1 核对来源，M2 改期或 M3 协调后重新开工 |
| 409 | `40902` | 已记录的 `refId` 对应不同请求 | M2 对比首次发送的完整参数，检查小时顺序 |
| 409 | `40905`、`40906` | 无启用座位、超出开放时间 | M1 核对座位，M2 核对开放时段 |
| 503 | `50000` | 依赖服务暂不可用 | 先检查 M1 到 M2 的目录请求，再核对原任务重试结果 |

**应答丢失时，由发起组负责重试。** M2 默认每 2 秒扫描待发任务，失败后按退避策略重试，最长间隔 300 秒。锁定的 404、409 按业务冲突处理，释放失败仍保留任务。M3 在开工或接受验收后立即尝试同步，失败时每 10 秒扫描到期动作，同一动作领取后约 30 秒才再次到期。开工遇 409 按第 3 节处理。持续的 400、401、403 需要修正配置或报文，不能靠重复发送解决。

## 5. 联调与验收

### 5.1 独立调试

在隔离环境准备一间空闲、启用且至少有两个可约座位的教室。将第 2 或 3 节的**请求体**另存为对应的 JSON 文件，替换文件中的示例 ID 和日期。每次执行一条命令，核对回执后再继续。

- 两组均设置 `CAMPUS_M1_URL`，末尾不带斜杠。只在本组环境注入本组的短期令牌，正常应用调用使用公共客户端。
- M2 组准备 `block.json` 和 `release.json`，设置 `M2_TOKEN` 和 `APPLICATION_ID`。申请 ID 与两个文件中 `refId` 的第二段相同，示例为 `71`。
- M3 组准备 `off-shelf.json` 和 `restore.json`，设置 `M3_TOKEN`。

```bash
# M2 组先锁定，再查状态，最后释放。确认第三步完成后交给 M3 组。
curl -i -H "Authorization: Bearer ${M2_TOKEN:?}" -H 'Content-Type: application/json' \
  --data-binary @block.json "${CAMPUS_M1_URL:?}/integration/rooms/block"
curl -i -H "Authorization: Bearer ${M2_TOKEN:?}" \
  "${CAMPUS_M1_URL:?}/integration/rooms/allocations/m2:${APPLICATION_ID:?}"
curl -i -H "Authorization: Bearer ${M2_TOKEN:?}" -H 'Content-Type: application/json' \
  --data-binary @release.json "${CAMPUS_M1_URL:?}/integration/rooms/block"

# M3 组下架后核对可约座位，再恢复。
curl -i -H "Authorization: Bearer ${M3_TOKEN:?}" -H 'Content-Type: application/json' \
  --data-binary @off-shelf.json "${CAMPUS_M1_URL:?}/integration/rooms/off-shelf"
curl -i -H "Authorization: Bearer ${M3_TOKEN:?}" -H 'Content-Type: application/json' \
  --data-binary @restore.json "${CAMPUS_M1_URL:?}/integration/rooms/off-shelf"
```

直调只验证 M1 行为，不会创建 M2 申请或 M3 工单。联合验收从各组自己的业务入口发起，使用独立的申请号和工单号。核对座位时，用有权预约该教室的学生身份访问网关 `GET /api/m1/rooms/{roomId}/seats?date=2027-03-15&startHour=10&endHour=11`，日期与申请保持一致。默认结果用于统计可约数量。选座页额外传 `includeUnavailable=true`，被占用的座位保留原编号、置灰并禁止点击。下表数量均指可约座位数。

### 5.2 三组联合验收清单

| 编号 | 主验组 | 操作 | 通过条件 |
|---|---|---|---|
| 01 | M2、M1 | 二审通过 10:00–12:00 的申请 | 先确认中，再通过。10:00–11:00 无可约座位，12:00–13:00 不受影响 |
| 02 | M1、M2 | 学生先约 10:00–11:00，再申请整室 10:00–12:00 | 锁定返回 40901，个人预约保留，11:00–12:00 没有部分锁定 |
| 03 | M2、M1 | 同一锁定原样重发，再修改时段复用命令号 | 原样重发返回 ALREADY_APPLIED，改参数返回 40902 |
| 04 | M2、M1 | 模拟确认超时，让释放先于锁定到达 | 申请过期，迟到锁定回执为 RELEASED，仍可选座 |
| 05 | M3、M1 | 选一间有两个可约座位的空教室，依次开工、完工后驳回、返工后验收通过 | 可约座位数依次为 2 → 0 → 0 → 2 |
| 06 | M3、M1 | 同室两张工单开工，先恢复一张，再恢复另一张 | 第一次恢复后仍下架，最后一张恢复后才可约 |
| 07 | 三组 | 整室已锁定时申请开工，再换空教室先开工后锁定 | 两种顺序都保护先前占用，后到请求返回 40901 |
| 08 | 三组 | M2 调用维修接口，M3 调用整室锁定接口 | M1 返回 403，座位状态不变 |

联调记录保留环境、提交号、时间、教室 ID、申请命令号或工单号、HTTP 状态、业务码、回执和前后座位数。失败时附复现步骤，不附令牌、密钥和个人信息。

### 5.3 可复验的自动化测试

在仓库根目录使用 Java 17 和 Docker 运行以下命令。M1 接口测试使用真实 HTTP 和临时 MySQL，模拟教室目录。M2、M3 测试分别覆盖过期补偿和维修重试。

```bash
./mvnw -B -ntp test \
  -Dtest=IntegrationApiTest,BookingLifecycleTest,IdentityDatabaseTest,WorkOrderDispatchMySqlTest \
  -Dsurefire.failIfNoSpecifiedTests=false
```

三服务实际联调由 [CI 整栈脚本](../../deploy/bin/ci.sh) 在临时空库中执行 [backend_flow.py](../../services/tests/backend_flow.py)。脚本会创建账号和业务数据，不要指向共享站点。

| 维护方 | 代码入口 |
|---|---|
| M1 组 | [接口入口](../../services/m1-reservation/src/main/java/edu/fudan/campus/reservation/controller/IntegrationController.java) · [占用与幂等判断](../../services/m1-reservation/src/main/java/edu/fudan/campus/reservation/service/IntegrationService.java) |
| M2 组 | [申请状态与命令发送](../../services/m2-classroom/src/main/java/edu/fudan/campus/classroom/application/ApplicationApi.java) |
| M3 组 | [工单状态与下架重试](../../services/m3-maintenance/src/main/java/edu/fudan/campus/maintenance/repair/ResolutionService.java) |
| 公共组件 | [HTTP 客户端](../../common/src/main/java/edu/fudan/campus/common/security/CampusHttp.java) · [接口权限](../../common/src/main/java/edu/fudan/campus/common/security/CampusConfig.java) |
