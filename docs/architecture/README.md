# 架构设计

## 总体架构

- 单仓库 Maven 多模块：`common`（公共库，不独立运行）+ 3 个可独立运行的 Spring Boot 应用
- 三服务各自独占数据库（campus_m1/m2/m3），跨模块仅 HTTP API 通信，禁止跨库直连
- 网关层：nginx 统一入口 `/api/m1 | /api/m2 | /api/m3`（前缀剥离），静态托管前端
- 目录结构正本见 [../structure.md](../structure.md)

```
                      ┌────────────┐
   Browser ──HTTP──▶  │   nginx    │──/──▶ frontend/dist（静态）
                      └─┬───┬───┬──┘
             /api/m1 ───┘   │   └─── /api/m3
             /api/m2 ───────┘
                ▼           ▼           ▼
           ┌────────┐  ┌────────┐  ┌────────┐
           │  M1    │◀─│  M2    │  │  M3    │──▶ MailPit/SMTP
           │ :8081  │◀─│ :8082  │──▶│ :8083  │
           └───┬────┘  └───┬────┘  └───┬────┘
               │           │           │
          campus_m1   campus_m2   campus_m3     (MySQL 8.4，Flyway 各自迁移)
```

## 跨模块链路（任务书考核点）

1. **M2 → M1**：审批通过 → `RoomBlockRequest(BLOCK)` → M1 锁定该教室时段全部座位；驳回/超时 → `RELEASE`（幂等键 refId）
2. **M3 → M1**：工单维修中 → `SeatOffShelfRequest(OFF_SHELF)` → 整间下架；验收通过 → `RESTORE`
3. **M1 座位状态溯源**：座位占用记录携带 `source` 字段（SELF / M2_APPROVAL / M3_REPAIR）
4. 写回失败补偿：调用方 outbox 表 + 定时重试（不引入 MQ）

## 关键机制

- 认证：M2 签发 JWT（jjwt HS256，共享密钥经环境变量下发），M1/M3 用 common `JwtVerifier` 无状态验签
- 冲突检测：应用层预检 + `seat_id + date + hour_slot` 唯一索引兜底（双层防超卖）
- 定时规则：各服务自带 `@Scheduled` 扫描（提醒/违约取消/审批超时/维修超时升级），单实例部署足够，预留 ShedLock
- 审计：common `@AuditLog` 注解 + `AuditWriter` 接口，各服务写各自库的 audit_log 表

决策记录见 [../decisions/](../decisions/)。
