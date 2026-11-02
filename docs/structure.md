```
campus-resource-platform/
│
├── pom.xml                         # Maven 根父项目
├── mvnw                            # Maven Wrapper
├── mvnw.cmd
├── .mvn/
├── .gitignore
├── README.md
├── AGENTS.md                       # AI 开发规范
│
├── common/                         # 公共库（不独立运行）
│   ├── pom.xml
│   └── src/
│       └── main/java/edu/fudan/campus/common/
│           ├── response/          # 统一响应结构
│           ├── exception/         # 统一异常与错误码
│           ├── security/          # JWT 验证公共组件
│           ├── contract/          # 跨服务 API DTO
│           └── audit/             # 审计公共组件
│
├── services/
│   │
│   ├── m1-reservation/             # M1：座位预约服务
│   │   ├── pom.xml
│   │   ├── Dockerfile
│   │   └── src/
│   │       ├── main/
│   │       │   ├── java/edu/fudan/campus/reservation/
│   │       │   │   ├── ReservationApplication.java
│   │       │   │   ├── room/       # 教室管理（D）
│   │       │   │   ├── seat/       # 座位管理（D）
│   │       │   │   ├── booking/    # 座位预约
│   │       │   │   ├── checkin/    # 签到与违约
│   │       │   │   ├── integration/# M2/M3 状态写回接口
│   │       │   │   └── config/     # 配置类
│   │       │   └── resources/
│   │       │       ├── application.yml
│   │       │       ├── mapper/     # MyBatis XML（如需）
│   │       │       └── db/migration/
│   │       └── test/java/
│   │
│   ├── m2-classroom/               # M2：整教室审批服务
│   │   ├── pom.xml
│   │   ├── Dockerfile
│   │   └── src/
│   │       ├── main/
│   │       │   ├── java/edu/fudan/campus/classroom/
│   │       │   │   ├── ClassroomApplication.java
│   │       │   │   ├── auth/       # 登录与身份认证（D）
│   │       │   │   ├── user/       # 用户管理（D）
│   │       │   │   ├── rbac/       # 角色权限（D）
│   │       │   │   ├── application/# 教室申请
│   │       │   │   ├── approval/   # 审批业务
│   │       │   │   ├── integration/# 调用 M1
│   │       │   │   └── config/
│   │       │   └── resources/
│   │       │       ├── application.yml
│   │       │       ├── mapper/
│   │       │       └── db/migration/
│   │       └── test/java/
│   │
│   └── m3-maintenance/             # M3：物业报修服务
│       ├── pom.xml
│       ├── Dockerfile
│       └── src/
│           ├── main/
│           │   ├── java/edu/fudan/campus/maintenance/
│           │   │   ├── MaintenanceApplication.java
│           │   │   ├── repair/     # 报修工单
│           │   │   ├── dispatch/   # 派单与维修
│           │   │   ├── acceptance/ # 验收评价
│           │   │   ├── notification/# 通知服务（D）
│           │   │   ├── integration/# 调用 M1
│           │   │   └── config/
│           │   └── resources/
│           │       ├── application.yml
│           │       ├── mapper/
│           │       └── db/migration/
│           └── test/java/
│
├── frontend/                       # React 前端
│   ├── package.json
│   └── src/
│       ├── api/
│       ├── components/
│       ├── pages/
│       └── router/
│
├── deploy/                         # 部署相关
│   ├── compose.local.yml           # 本地 MySQL 等依赖
│   ├── compose.test.yml            # 测试环境
│   ├── compose.prod.yml            # 生产环境
│   ├── mysql/init/                 # 初始化数据库
│   └── nginx/
│       └── nginx.conf
│
├── docs/                           # 软件工程文档
│   ├── requirements/               # 需求分析
│   ├── architecture/               # 架构设计
│   ├── api/                        # 跨模块接口契约
│   └── decisions/                  # ADR 架构决策
│
└── .github/
    └── workflows/
        ├── ci.yml                  # 构建与测试
        ├── deploy-test.yml         # 测试环境部署
        └── deploy-prod.yml         # 生产环境发布
```


## TASK-02C 私有实现说明（2026-11-02，本批用户已验收）

M2 的 user/UserManagementService 与 rbac/RoleManagementService 为数据库事务服务；auth/IdentityAccess、IdentityInput、IdentityMutationMapper 提供当前权限检查、输入校验、写入锁及本地查询。无新增 Controller、JWT 或跨模块调用。并发方案与限制见 [ADR-006](decisions/ADR-006-m2-rbac-admin-invariant.md)，验证见 [本批记录](verification/m2-task-02c-2026-11-02.md)。

这些类复用现有 V2__identity_rbac.sql 与 R__seed.sql，不新增或改写迁移。此说明不改变前端仍待 ADR-002 决策的状态；上方目录示意中的 frontend 不能视为已创建或已选型。
