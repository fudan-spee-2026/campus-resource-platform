# M1 模块结构（分层包）

> M1 组维护。`docs/structure.md` 是全仓库顶层结构正本（M1 在其中按功能包示意，历史保留）；
> **M1 实际代码自 2026-11-03 起采用本文件所述的分层包结构**，两者不一致时以本文件为准。
> M2/M3 的包结构仍见 `docs/structure.md`，各组自决。

## 目录树

```
services/m1-reservation/src/main/java/edu/fudan/campus/reservation/
│
├── ReservationApplication.java
│
├── controller/                  # REST 层（7 个）
│   ├── RoomController           #   教室列表/登记（R1-01 / RD-01）
│   ├── SeatController           #   座位查询+插座筛选（R1-01 / RD-02）
│   ├── ReservationController    #   预约创建/历史/取消/再次预约（R1-02 / R1-06）
│   ├── CheckinController        #   大屏取码、学生录码签到（R1-03）
│   ├── AdminController          #   教室/座位维护、系统参数（RD-01 / RD-02）
│   ├── StatsController          #   预约与利用统计（R1-07）
│   └── IntegrationController    #   M2 BLOCK / M3 下架 / A09 核查（RX-01 / RX-02）
│
├── service/                     # 业务层（8 个）
│   ├── ReservationService       #   双层冲突检测、取消清退联动（R1-02/05/06）
│   ├── CheckinService           #   签到码轮换（惰性生成）+ 录码签到（R1-03）
│   ├── RoomService / SeatService#   主数据管理与停用清退（RD-01 / RD-02）
│   ├── ConfigService            #   可调参数读写（任务书"参数可调"）
│   ├── IntegrationService       #   整教室占用裁决（A03 教室级权威）、维修下架
│   ├── AllocationCommandLogger  #   占用命令流水（REQUIRES_NEW，拒绝记录不随事务回滚）
│   └── NotificationOutboxService#   提醒/取消通知入队（UNIQUE 幂等，R1-04 出站）
│
├── mapper/                      # MyBatis-Plus Mapper（12 个，@Mapper 逐个标注）
├── entity/                      # 表实体（14 个）：Room/Seat/Booking/SeatOccupation/
│                                #   Violation/CheckinCode/NotificationOutbox/SystemConfig/
│                                #   RoomAllocationFact/RoomAllocationCommand/
│                                #   RoomBlockSeatSnapshot/RepairOffShelf
├── dto/                         # 请求/响应 record（14 个）
├── error/                       # M1ErrorCode：A08 业务错误码表（40901-40906 等）
└── config/                      # SecurityConfig（permitAll 过渡，TODO C11 收紧）、
                                 # GlobalExceptionHandler（BusinessException→ApiResponse）
```

## 分层规则

- `controller` 只做参数校验与编排，不含业务规则；统一返回 `ApiResponse`。
- `service` 持有全部业务逻辑与事务边界（`@Transactional`）；跨服务方法自调用不生效事务，
  事务注解只放在外部入口方法上。
- `mapper` 仅 BaseMapper CRUD；复杂 SQL 走 `resources/mapper/` XML（如需）。
- `entity` 与数据库表一一对应；对内交互用 `dto`，禁止 entity 直接出控制器
  （`from()` 静态工厂负责转换）。
- 包内互相引用统一显式 import（跨层用通配 import：`entity.* / mapper.* / dto.* / service.*`）。

## 与迁移脚本的对应

`src/main/resources/db/migration/`：V1 audit_log → V2 room/seat → V3 预约核心六表 →
V4 integration 四表（教室级占用权威 + 幂等流水 + 快照 + 维修）。种子数据 `R__seed.sql`（幂等）。
