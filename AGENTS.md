# AGENTS.md —— 开发规范（人与 AI 助手共同遵守）

> 任务书"规则供给"要求的首个机器可读规则文件。版本矩阵出处：`docs/技术选型报告.md` §2 与 ADR-001。

## 1. 项目概览与模块结构

- 单仓库 Maven 多模块：`common`（公共库，不独立运行）+ `services/` 下 3 个独立 Spring Boot 应用（m1-reservation / m2-classroom / m3-maintenance）。
- 三服务各自独占数据库（campus_m1/m2/m3），**跨模块只允许 HTTP API 通信，禁止跨库直连**。
- 网关：nginx 统一入口 `/api/m1 | /api/m2 | /api/m3`（前缀剥离）+ `/api/auth`（M2 登录契约）。
- 目录结构正本：`docs/structure.md`；需求追踪：`docs/requirements/README.md`。
- **前端：待定（ADR-002）**，`frontend/` 目录暂不创建，CI 中的前端构建步骤已移除，选型落定后补 ADR 并恢复。

## 2. 版本矩阵（锁定）

| 组件 | 版本 | 说明 |
|---|---|---|
| Java | 17（LTS） | 全组统一 |
| Spring Boot | **3.5.16** | 3.5.x 最终 OSS 版（ADR-001） |
| MyBatis-Plus | 3.5.16 | `mybatis-plus-spring-boot3-starter`，勿重复引 mybatis/mybatis-spring |
| MySQL | 8.4 LTS | 驱动 `mysql-connector-j`，随 SB BOM |
| Maven | 3.9.16 | 经 wrapper 锁定 |
| springdoc-openapi | 2.8.16 | 2.8.x 线配 Boot 3.x |
| jjwt | 0.12.6 | M2 签发，M1/M3 common `JwtVerifier` 验签 |
| Flyway / Security / Validation / Mail / Test | 随 SB BOM | 不写死版本 |
| Testcontainers | 1.21.x | 集成测试真实 MySQL |

**任何版本升级（含未来迁 SB 4.x）必须先出 ADR（`docs/decisions/`）并同步本矩阵。**

## 3. 构建与运行

- 构建一律 `./mvnw`（CI 与本地一致，防成员 Maven 版本漂移）；常用：`./mvnw -B -ntp verify`。
- 端口固定：M1=8081、M2=8082、M3=8083，nginx=80。
- 本地依赖：`docker compose -f deploy/compose.local.yml up -d`（MySQL+MailPit）。
- 密钥/口令只经环境变量（`JWT_SHARED_SECRET` 等），**禁止硬编码入库**；JWT 密钥 ≥32 字节。
- schema 变更只走各服务 `src/main/resources/db/migration` 的 Flyway 版本化脚本，可从空库一次性重放，**禁止手工改库**。
- 种子数据走幂等脚本（`R__seed.sql` 或 afterMigrate 回调），与业务数据分离，随结构变更同步更新。

## 4. 跨模块接口契约治理

- 契约快照入库：`docs/api/snapshots/{m1,m2,m3}-openapi.json`。
- **跨模块 API 变更流程：先改契约快照 → 组内评审 → 再改实现。**
- 首批已定契约（`common/contract`）：`RoomBlockRequest`（M2→M1，幂等键 refId）、`SeatOffShelfRequest`（M3→M1，幂等键 workOrderId）。
- 服务可运行后导出快照：`curl -s localhost:808x/v3/api-docs > docs/api/snapshots/mX-openapi.json`。
- 写回失败补偿：调用方 outbox 表 + `@Scheduled` 重试，不引入 MQ。
- M2 私有 outbox 按 ADR-007：入队加入已有业务写事务；领取短事务提交后才做网络调用；完成/重试须匹配未过期租约与令牌。TASK-05A-I 当前仅存储基础，无 HTTP worker；V4 合入部署前须落实 V2→V3→V4 顺序，不能用 outOfOrder 或空占位迁移规避。用户验收私有实现不替代跨模块契约、公共改动及 schema 评审。

## 5. Git 工作流与需求追踪

### 5.1 分支模型

- `main`：唯一长期分支，随时可部署（测试环境随 main 自动部署）。**只接受 PR 合入，禁止直接 push 与 force push**。
- 功能分支从 `main` 拉出，命名 `<type>/<scope>-<摘要>`，如 `feat/m1-booking-conflict`、`fix/m2-jwt-expiry`、`docs/adr-003-frontend`。
- 分支生命周期尽量短（建议 ≤3 天），完成后尽快提 PR；废弃分支及时删除。

### 5.2 提交（commit）

- 格式：`type(scope): 摘要`，type ∈ feat / fix / refactor / test / docs / chore / ci；scope 用模块名（m1/m2/m3/common/deploy/ci/docs）。
- 小步提交：一个提交只做一件事，禁止混合多模块改动的巨型提交。
- **AI 生成的变更须经人工验收后才提交**（任务书要求：避免无法审查的大批量变更）。
- 任何提交不得包含：密钥/口令、构建产物（`target/`、`node_modules/`、`dist/`）、本地个人配置。

### 5.3 PR 与评审

PR 标题同提交格式，描述必须包含三项：

1. **覆盖的需求 ID**（`R1-xx` / `RD-xx` / `RX-xx`，见 `docs/requirements/README.md`）；
2. 变更说明（改了什么、为什么）；
3. 验证方式（测试用例或演示步骤，必须可执行）。

合并前置条件（缺一不可）：

- CI 绿（构建 + 测试，branch protection 强制，见 §6）；
- 至少 1 名评审通过；**涉及 `common/`、`deploy/`、`AGENTS.md`、根 `pom.xml` 的公共改动，评审人中至少 1 名来自其他组**（第一组=m1、第二组=m2、第三组=m3）；
- 跨模块 API 改动已按 §4 完成契约评审；
- 含 `db/migration/` 的 schema 变更，评审人须确认迁移脚本可从空库一次性重放、种子数据幂等（任务书质量门禁明文）。

**合并冲突由人处理，不得交由 AI 自行合并**（任务书明文）。

合并方式：**Squash and merge**（一 PR 一提交，squash 标题沿用 PR 标题），保持 `main` 历史可回溯。

合并后动作：按 PR 覆盖的需求 ID 更新 `docs/requirements/README.md` 状态列。需求状态只允许：**已实现 / 进行中 / 未开始 / 明确放弃（附原因）**——未完成项记录在案，不得从清单消失。

### 5.4 发布与回滚

- 测试环境：合入 `main` 即自动部署（`.github/workflows/deploy-test.yml`）。
- 生产环境：在 `main` 上打 tag `vX.Y.Z`（语义化：X=破坏性变更 / Y=新功能 / Z=修复）→ 人工审批后部署（`.github/workflows/deploy-prod.yml`）。
- 回滚：Actions 中重跑上一个 tag 的 deploy-prod workflow。
- **部署窗口**：组内约定集中部署/联调窗口（默认每晚 22:00 后，或群内提前通报），避免某模块正在部署时其他模块的集成测试误报失败（任务书要求）。

### 5.5 仓库保护（管理员一次性配置，配置后截图存档到 docs/）

- `main`：Require a pull request before merging + Require status checks (CI) + Block force pushes；
- tag `v*` 与 Releases 仅管理员可创建/推送。

## 6. 测试规范

- 测试必须验证**真实行为**：优先 Testcontainers 真实 MySQL（Docker 不可用时的 H2 过渡须在 ADR/PR 标注"已知妥协"）。
- 禁止假测试：断言常量、mock 掉被测逻辑、空跑通过，均在禁止之列。
- 评审抽查规则：故意破坏实现，对应测试必须变红，否则测试无效。
- 质量门禁：CI 测试不过禁止合并（branch protection）。

## 7. 决策记录（ADR）

- 技术路线、版本、架构决策一律先写 ADR（`docs/decisions/ADR-xxx-*.md`），状态标注 已接受/待决策/被覆盖。
- 决策落定或推翻后，同步更新本文件相关章节与 `docs/structure.md`。
