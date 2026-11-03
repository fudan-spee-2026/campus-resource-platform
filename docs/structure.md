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
│   ├── m1-reservation/             # M1：座位预约服务（分层包结构，2026-11-03 调整；M2/M3 维持按功能分包）
│   │   ├── pom.xml
│   │   ├── Dockerfile
│   │   └── src/
│   │       ├── main/
│   │       │   ├── java/edu/fudan/campus/reservation/
│   │       │   │   ├── ReservationApplication.java
│   │       │   │   ├── controller/  # REST 层：预约/签到/教室座位/管理/统计/integration
│   │       │   │   ├── service/     # 业务层：预约冲突裁决、签到、占用裁决、发件箱、参数
│   │       │   │   ├── mapper/      # MyBatis-Plus Mapper（@Mapper 逐个标注）
│   │       │   │   ├── entity/      # 表实体（booking/占用/签到码/发件箱/占用事实等）
│   │       │   │   ├── dto/         # 请求/响应 record
│   │       │   │   ├── error/       # M1 业务错误码（A08 码表）
│   │       │   │   └── config/      # SecurityConfig、全局异常处理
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

