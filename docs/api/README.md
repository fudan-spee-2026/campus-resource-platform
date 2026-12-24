# 跨模块接口契约

> 按[开发流程](../../AGENTS.md)先更新跨模块 API 的契约快照，再同步实现、调用方和契约测试。

## 待评审材料

- [M3 对 M2 外部协作清单的逐项回复草案](m3-collaboration-reply.md)：C01～C12、B01～B08，附权限、服务身份、通知、审计与联调建议；尚未确认，不是已实现接口或正式契约。
- [M2 外部协作确认清单 v1（输入归档）](review-inputs/M2外部协作确认清单-v1.md)：保留原文；其中引用的 M2 私有文档不保证存在于当前仓库。

## 快照存放

`snapshots/m1-openapi.json`、`snapshots/m2-openapi.json`、`snapshots/m3-openapi.json`

快照覆盖登录、跨服务调用、M1 座位查询与提前离开及 M2 整室申请取消。服务内部路径不带网关前缀。完整业务接口与授权边界见[后端接入说明](../backend.md)。变更前先改快照，之后用 [CI 联调](../../services/tests/backend_flow.py)验证实际请求和响应。

## M1 座位图查询（R1-01、RX-01、RX-02）

`GET /api/m1/rooms/{roomId}/seats` 默认只列可约座位。前端选座图同时传入 `date`、`startHour`、`endHour` 和 `includeUnavailable=true`，按编号显示所有匹配的启用座位。不可选座位带有 `unavailableReason`，取值为 `RESERVED`（已预约）、`ROOM_BLOCKED`（整室占用）或 `MAINTENANCE`（维修下架）。可选座位省略该字段。座位图不返回占用人、申请号或工单号。

## 学生提前离开（R1-08）

本人调用 `POST /api/m1/reservations/{id}/checkout`，无需请求体。成功返回原预约时段、签到和离开时间及已完成状态。详见[提前离开规则](../backend.md#学生提前离开r1-0869)。

## 首批已定契约（common/contract 中的 DTO）

### M1 暴露给 M2/M3

三组联调请先读 [M2、M3 调用 M1 的 HTTP 对接说明](m1-integration.md)，其中给出了服务身份、请求与回执示例、冲突处理及联合验收步骤。

| 端点（M1） | 方向 | 请求体 | 语义 |
|---|---|---|---|
| `POST /integration/rooms/block` | M2→M1 | `RoomBlockRequest` | 整教室时段锁定（BLOCK）/解除（RELEASE），幂等键 refId |
| `POST /integration/rooms/off-shelf` | M3→M1 | `SeatOffShelfRequest` | 整间座位下架（OFF_SHELF）/恢复（RESTORE），幂等键 workOrderId |

### M2 暴露给全员

| 端点（M2） | 说明 |
|---|---|
| `POST /api/auth/login` | 登录，返回 JWT（M2 实现） |
| `POST /applications/{id}/cancel` | 申请人撤销待审申请、取消已通过预约或提前结束，携带 expectedVersion |
| `/users`、`/roles`、`/permissions` | 用户、角色与权限管理 |
| `/internal/spaces`、`/internal/spaces/bootstrap` | M1 引导迁移和代理写入，M1/M3 读取 |
| `/internal/workers`、`/internal/users/{id}/email` | M3 维修资格与邮件收件地址 |

### M3 暴露给全员

| 端点（M3） | 说明 |
|---|---|
| `POST /internal/notifications` | M1/M2 发送通知，按来源、事件和收件人去重 |
