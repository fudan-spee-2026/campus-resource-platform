# 校园资源服务平台

[期末现场验收](docs/course/期末验收.md)覆盖空库部署、提交触发、结构升级、生产回退和跨模块写回。

软件过程管理与工程伦理课程 PJ：Maven 多模块 + 三独立服务的校园资源管理平台。

| 模块 | 职责 | 端口 | 数据库 |
|---|---|---:|---|
| `common` | 公共库：统一响应 / 异常错误码 / JWT 验签 / 跨服务契约 DTO / 审计组件（不独立运行） | — | — |
| `services/m1-reservation` | M1 自习预约、座位主数据、占用裁决与只读教室投影 | 8081 | campus_m1 |
| `services/m2-classroom` | M2 整教室审批、用户与 RBAC，托管 D 公共教室目录 | 8082 | campus_m2 |
| `services/m3-maintenance` | M3 物业报修工单 + 邮件通知/审计（第三组） | 8083 | campus_m3 |

技术栈（锁定，[ADR-001](docs/decisions/ADR-001-spring-boot-3.5.16.md)）：Java 17 · Spring Boot 3.5.16 · MyBatis-Plus 3.5.16 · MySQL 8.4 LTS · Flyway · Spring Security + jjwt · springdoc 2.8.16。详见[技术选型报告](docs/技术选型报告.md)和[开发流程](AGENTS.md)。

[前端](frontend/README.md)采用 Vue 3、TypeScript 和 Vite（[ADR-011](docs/decisions/ADR-011-frontend.md)）。使用 Node 24 在 `frontend/` 中执行 `npm ci` 和 `npm run dev` 即可体验本地演示。仅联调 M1 使用 `npm run dev:m1`，三服务联调使用 `npm run dev:api`。生产构建输出到 `frontend/dist`，与三个后端一起交付。测试机通过 [SSH 隧道](deploy/README.md#访问测试环境)访问，`/` 打开登录页，`/revision.txt` 显示部署版本。

## 快速开始

[后端接入与验收](docs/backend.md)说明了共享目录、首次管理员、鉴权、通知与跨服务检查。三个进程需要同一份 `JWT_SHARED_SECRET`，通过环境变量传入。

```bash
# 1. 本地依赖（MySQL 8.4 + MailPit；需 Docker）
docker compose -f deploy/compose.local.yml up -d

# 2. 构建（统一走 Maven wrapper，版本 3.9.16）
./mvnw -B -ntp verify

# 3. 本机联调时为各终端设置服务地址，再分别运行三个 JAR
export CAMPUS_M1_URL=http://localhost:8081 CAMPUS_M2_URL=http://localhost:8082 CAMPUS_M3_URL=http://localhost:8083
java -jar services/m1-reservation/target/m1-reservation-*.jar
```

- API 文档需登录凭证，地址为 `http://localhost:808x/swagger-ui.html`（M1=8081 / M2=8082 / M3=8083）
- MailPit 收件箱：`http://localhost:8025`
- 测试与生产使用 CI 验收后的发布包，配置及启用步骤见 [交付说明](deploy/README.md)

## 目录导览

```
frontend/          Web 客户端、开发代理和浏览器测试
common/            公共库（响应/异常/JWT/契约/审计）
services/          m1-reservation · m2-classroom · m3-maintenance
deploy/            compose 编排 · MySQL 初始化 · nginx 配置
docs/              需求 · 架构 · API 契约 · ADR · 课程材料
.github/workflows  CI（构建测试）· 测试环境部署 · 生产发布（人工审批）
```

结构正本见 [docs/structure.md](docs/structure.md)；需求追踪矩阵见 [docs/requirements/README.md](docs/requirements/README.md)。

## CI/CD

[CD 运行与服务器验收](https://github.com/fudan-spee-2026/campus-resource-platform/actions/workflows/cd.yml) · [运维回传配置](deploy/pull/feedback.md)

- 按[开发流程](AGENTS.md)从最新主干创建分支。PR 的「构建与测试」通过后即可 Squash 合入 main。
- [CI](.github/workflows/ci.yml) 在分支提交、PR、版本标签及手动触发时执行前端构建和浏览器测试、Maven 验证、镜像构建、临时 MySQL 初始化及网关业务验收。
- **测试环境** 由服务器主动拉取 main 通过 CI 后签发的制品。**生产环境** 由主干历史中的 `vX.Y.Z` 标签发起，经人工审批后部署。回退优先重新审批并签发旧标签原制品。
- 测试和生产由各自的仓库变量控制。[服务器接入](deploy/pull/README.md)、签名交付、密钥模板、验收和回退见 [CI/CD 接入说明](deploy/README.md)。
- [main 分支保护设置](https://github.com/fudan-spee-2026/campus-resource-platform/settings/branches)要求通过 PR 和最新 CI 检查，管理员同样受限。

## 文档

- M3：[开发计划](docs/m3/M3开发计划.md) · [验收清单](docs/m3/M3验收清单.md) · [首轮实现记录](docs/m3/M3首轮实现记录.md) · [派单改派实现记录](docs/m3/M3派单改派实现记录.md) · [跨组协作回复草案](docs/api/m3-collaboration-reply.md)
- [技术选型报告](docs/技术选型报告.md) · [技术栈可行性报告](docs/技术栈可行性报告.md)
- [架构设计](docs/architecture/README.md) · [跨模块接口契约](docs/api/README.md)
- [决策记录 ADR](docs/decisions/) · [分工方案](docs/course/分工方案.md)
- 开发规范（人与 AI 助手共同遵守）：[AGENTS.md](AGENTS.md)
