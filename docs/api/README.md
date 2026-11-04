# 跨模块接口契约

> 治理规则见 AGENTS.md §4。跨模块 API 变更流程：**先改契约快照 → 组内评审 → 再改实现**。

## 待评审材料

- [M3 对 M2 外部协作清单的逐项回复草案](m3-collaboration-reply.md)：C01～C12、B01～B08，附权限、服务身份、通知、审计与联调建议；尚未确认，不是已实现接口或正式契约。
- [M2 外部协作确认清单 v1（输入归档）](review-inputs/M2外部协作确认清单-v1.md)：保留原文；其中引用的 M2 私有文档不保证存在于当前仓库。

## 快照存放

`snapshots/m1-openapi.json`、`snapshots/m2-openapi.json`、`snapshots/m3-openapi.json`

更新方式（服务跑起来后导出）：

```bash
curl -s localhost:8081/v3/api-docs > snapshots/m1-openapi.json
curl -s localhost:8082/v3/api-docs > snapshots/m2-openapi.json
curl -s localhost:8083/v3/api-docs > snapshots/m3-openapi.json
```

## 首批已定契约（common/contract 中的 DTO）

### M1 暴露给 M2/M3

| 端点（M1） | 方向 | 请求体 | 语义 |
|---|---|---|---|
| `POST /integration/rooms/block` | M2→M1 | `RoomBlockRequest` | 整教室时段锁定（BLOCK）/解除（RELEASE），幂等键 refId |
| `POST /integration/rooms/off-shelf` | M3→M1 | `SeatOffShelfRequest` | 整间座位下架（OFF_SHELF）/恢复（RESTORE），幂等键 workOrderId |

### M2 暴露给全员

| 端点（M2） | 说明 |
|---|---|
| `POST /api/auth/login` | 登录，返回 JWT（M2 实现） |
| 用户/角色/权限管理接口 | 待 M2 组细化需求后补充快照 |

### M3 暴露给全员

| 端点（M3） | 说明 |
|---|---|
| 通知发送接口（供 M1 预约提醒调用） | 待 M3 组细化需求后补充快照 |
