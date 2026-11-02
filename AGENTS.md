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

## 8. M2 计划驱动开发（本地基线，2026-11-01）

- 开始任何 M2 业务、认证公共组件或相关联调变更前，必须阅读根目录 [M2开发计划.md](M2开发计划.md) 和 [M2验收清单.md](M2验收清单.md)，按当前版本执行。
- 用户独立负责 M2；其他组的公共库、跨模块契约、schema 及部署评审要求仍然适用。
- 实现前选定 TASK-ID，确认需求 ID、允许修改范围、前置 G 门禁和验收 T-ID；不实现计划外功能，不把未评审契约当作已定接口。
- 遵循计划中的阶段依赖；先持久化 outbox 基础，再接最终审批。审批、超时、占用确认与补偿不能用临时同步成功路径替代。
- 规则/接口/状态/schema/技术路线改变时，先记录 CR 并更新计划，完成所需用户确认、ADR 或契约评审后再实现；不悄悄改需求或删除失败验收项。
- 每批完成更新验收结果和可复现证据，未执行、跳过或仅用测试替身验证的事项不得标为真实集成通过。
- M2 本地完成、真实跨模块完成、课程交付完成分别验收；前端待定及部署任务未启用不得被忽略。
- 本地计划及其入口不代表已获组内架构/契约审批，也不代表获准提交、推送、合并或部署。2026-11-01 用户已授权按计划开展本地任务开发；后续行动以用户最新授权及仓库规则为准。
- 计划 CR-001 将 S2 分为 M2 私有基础 S2a 与公共接入 S2b：未评审的共享身份/跨服务接口仍不得实施，但不阻塞不修改 common/M1/M3 的私有模型、迁移与密码规则。数据库未实际验证不得标为通过。
- 2026-11-02 用户在亲自复跑 54 项测试并审阅验收范围后要求“好的，按照流程要求继续吧”，已验收本批 S1 本地准备/S2a 并授权拆分提交、推送功能分支和发起 PR；不包含合并 main 或部署。后续各批仍须先人工验收。
- 计划 CR-002/CR-003 细分私有核心与公共接入：同一模块可在既有功能分支逐批追加已验收的提交，无须先合 main；新功能分支仍从 main 建立，不擅自叠加其他分支。G01～G04 继续阻塞相关共享接口实现，用户未授权合并或部署。
- TASK-02C 身份写入按 ADR-006：READ_COMMITTED 非只读事务先锁定既有 user:manage 权限目录行，再查当前账号/权限并变更；最后有效管理员按有效账号的有效角色权限并集判断。后续身份写入入口必须复用同一锁协议。2026-11-02 用户亲自复验 25 项并确认本批，授权原身份分支追加提交/推送及更新 PR #2；不包含合并、公共契约审批或部署。
