# 开发流程

## 1. 开始任务

- 阅读[目录结构](docs/structure.md)和[需求清单](docs/requirements/README.md)，明确需求 ID、改动范围和验收步骤。
- 从最新 `origin/main` 新建短期分支，命名为 `<type>/<scope>-<摘要>`。先检查工作区，保留其他任务的改动。

## 2. 实现

- 技术路线或版本变更先在 [docs/decisions/](docs/decisions/) 记录决策，同步[技术选型报告](docs/技术选型报告.md)和目录结构。
- 跨模块调用走 HTTP，禁止跨库访问。变更接口先更新 [OpenAPI 快照](docs/api/README.md)，再修改实现、调用方和测试。
- 数据库变更使用服务自己的 Flyway 迁移，验证空库重放和种子数据幂等。密钥、口令通过环境变量传入。
- 每次改动补充能验证真实行为的测试。前端演示数据与真实请求隔离。

## 3. 本地验证

- 后端使用 Java 17 和 Docker，在仓库根目录运行 `./mvnw -B -ntp verify`。集成测试使用 Testcontainers 和 MySQL 8.4。
- 前端使用 Node 24，在 `frontend/` 运行 `npm ci`、`npm run build` 和 `npm test`。浏览器依赖和联调方式见[前端说明](frontend/README.md)。
- 提交前核对差异和测试结果。不要提交构建产物、凭据或个人配置。

## 4. 提交和合并

- 按单一目的拆分提交。提交和 PR 标题使用 `type(scope): 摘要`。PR 描述写明需求 ID、改动原因和可执行的验证步骤。
- `main` 只通过 PR 合入，禁止直接推送、强推或删除。保持分支与最新主干同步，合并冲突由人处理。
- PR 的 GitHub Actions「构建与测试」通过后即可按 PR 标题 Squash 合并。检查失败时修复并重新运行。
- 按实际完成情况更新需求清单，注明未完成项。区分合并与部署，发布及回退按[交付说明](deploy/README.md)执行。

## ADR-013 公共层

教室归 D，模型和 HTTP 客户端位于 common，M2 独占目录，M1 仅同步只读副本并管理座位，M3 通过 HTTP 查询。禁止以请求头 X-User-Id 作为用户身份。

## 生产发布和回退（ADR-015）

课程生产入口仅为服务器回环 18090，测试仍为 80。发布与回退均须 production 人工批准。回退必须使用历史原制品且迁移集相同，禁止重建旧标签或删除数据卷。详见[生产手册](deploy/production.md)。
