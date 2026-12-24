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
│   │       │   │   ├── service/    # 教室目录投影、座位与预约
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
│   │       │   │   ├── space/      # D 公共目录存储与接口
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
├── frontend/                       # Vue 3 + TypeScript + Vite，见 ADR-011
│   ├── package.json
│   ├── package-lock.json
│   ├── vite.config.ts              # 开发代理
│   ├── tests/                      # Playwright 浏览器与 nginx 整栈验收
│   └── src/
│       ├── main.ts                 # 入口及路由
│       ├── App.vue                 # 导航、登录与身份切换
│       ├── model.ts                # 页面模型及时间规则
│       ├── style.css
│       ├── api/                    # 网关适配器与开发演示数据
│       ├── components/             # 共用组件与管理面板
│       └── pages/                  # 选座、预约、申请、工单、管理
│
├── deploy/                         # 部署相关
│   ├── compose.local.yml           # 本地 MySQL 等依赖
│   ├── README.md                   # CI/CD 接入与回退
│   ├── pull/                       # 拉取、回传、验签公钥、systemd 单元与运维清单
│   ├── bin/                        # 打包、静态资源与网关验收、安装
│   ├── Dockerfile.runtime          # 封装已验证的 JAR
│   ├── server.env.example          # 服务器空白配置
│   ├── compose.services.yml        # 测试与生产共用服务定义
│   ├── compose.test.yml            # 测试环境
│   ├── compose.prod.yml            # 生产环境
│   ├── mysql/                      # init/ 用于本地，init-server.sh 用于服务器
│   └── nginx/
│       └── nginx.conf
│
├── docs/                           # 软件工程文档
│   ├── evidence/                  # 仓库保护等验收记录
│   ├── requirements/               # 需求分析
│   ├── architecture/               # 架构设计
│   ├── api/                        # 跨模块接口契约
│   └── decisions/                  # ADR 架构决策
│
└── .github/
    └── workflows/
        ├── ci.yml                  # 前后端验证、整栈验收、测试与生产签发
        ├── cd.yml                  # 独立验签、部署登记与服务器回执
        └── deploy-prod.yml         # 生产标签和审批规则检查
```


## 公共目录与身份（ADR-013）

公共层 D 的教室模型与服务间调用位于 common，目录由 M2 独占写入。M1 维护只读投影、座位与占用，M3 读取目录。M2 持有账号、授权和整室申请，M3 承接通知和维修。详见 [ADR-013](decisions/ADR-013-shared-directory.md)。

## 生产发布和回退（ADR-015）

`deploy/production.md` 记录课程生产操作。CI 从三个 JAR 提取 `deploy/migrations.json`。拉取程序在主机上保留授权记录和回退缓存，运行数据不入库。
