# 跨模块接口契约

> 治理规则见 AGENTS.md §4。跨模块 API 变更流程：**先改契约快照 → 组内评审 → 再改实现**。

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

## M2 S1 评审候选（2026-11-01）

- [评审包](m2-contract-review.md) 汇总 G01～G04 的具体字段、原子性、身份、院系、通知和脱敏问题。
- snapshots/m2-openapi.json 是 M2 的完整候选 API 面；m1/m3 快照仅包含 M2 所依赖的协作子集。
- 三份文件均为 DRAFT_UNREVIEWED，不是运行导出或已接受契约；不表示 M1/M3 已同意或已有实现。
- 仅供评审，不直接修改 common 的 DTO/验签行为；后续按既有流程评审后实施。
- M2 的 ContractSnapshotTest 校验引用、版本、幂等、归属与服务身份约定；这些文件检查不等于接口安全和真实集成测试。
