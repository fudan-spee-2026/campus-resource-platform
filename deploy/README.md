# CI/CD 接入与验收

[查看 CI 运行记录](https://github.com/fudan-spee-2026/campus-resource-platform/actions/workflows/ci.yml) · [工作流入口](../.github/workflows/ci.yml) · [ADR-010](../docs/decisions/ADR-010-ci-delivery.md) · [开发流程](../AGENTS.md)

**当前交付边界**。仓库已公开，main 保护已生效。测试和生产开关默认关闭，服务器凭据另行配置。CI 通过表示临时环境验收完成。确认服务器已更新还需检查部署作业、运行镜像和版本文件。开发依赖仍使用 compose.local.yml。

## 触发与合并

| 事件 | GitHub 托管执行器 | 部署条件 |
|---|---|---|
| 普通分支 push 或手动运行 | 分支构建与测试 | 无 |
| 创建或更新 PR | 构建与测试，验证 PR 合入目标分支后的结果 | 无 |
| main push 或手动选择 main | 构建与测试 | 仅当仓库变量 `DEPLOY_TEST_ENABLED=true` 时调用 [测试部署](../.github/workflows/deploy-test.yml) |
| 推送 v 开头的标签或手动选择该标签 | 构建与测试 | 仅当 `DEPLOY_PROD_ENABLED=true` 时调用 [生产发布](../.github/workflows/deploy-prod.yml)，核验版本格式、主干归属、审批规则后等待审批 |

```mermaid
flowchart TD
    A[分支提交、PR、main、版本标签] --> B[ShellCheck、前端构建与浏览器测试、Maven verify]
    B --> C[构建三个 Java 17 应用镜像]
    C --> D[空库启动、预约验证、重建后查询]
    D --> E{目标及开关}
    E -->|普通分支、PR 或开关关闭| F[仅记录 CI 结果]
    E -->|main| G[核对最新主干]
    E -->|正式标签| H[核对标签及生产人工审批]
    G --> I[SSH 传输已验证制品]
    H --> I
    I --> J[复核摘要、Compose 更新、只读验收]
```

main 禁止直接推送、强推和删除。管理员同样受保护。PR 与主干同步且 GitHub Actions 的“构建与测试”通过后，即可按 PR 标题 Squash 合并。生产发布仍使用独立的环境审批。

## 验收范围与失败定位

| 阶段 | 实际检查 | 失败时先看 |
|---|---|---|
| 前端验证 | Node 24 安装锁定依赖、类型检查、生产构建和 Playwright 浏览器测试 | 查看失败用例与 [前端验收表](../frontend/README.md#验收表) |
| Java 验证 | Java 17 和 `./mvnw -B -ntp verify`，执行 Testcontainers MySQL 测试 | 失败模块的 Surefire 输出、Docker 和依赖下载 |
| [镜像及空库](bin/ci.sh) | 将三个已验证 JAR 封装为同一提交号的镜像。独立临时项目、空卷、随机密钥，检查两个环境的配置，短 JWT 和重复口令必须被拒 | [配置检查](bin/check-config.py)、[初始化脚本](mysql/init-server.sh)、Flyway 日志 |
| [网关业务验收](bin/smoke.sh) | 查询 HGX204 和带插座的 001 座位，预约次日时段，重复请求返回 40901，他人查询返回 404，取消后再次预约。重建应用后核对取消历史 | 查看失败的 HTTP 路径和响应码。仅 CI 在临时库写入和销毁数据 |
| [服务器验收](bin/stack.sh) | 核对提交号、M1 教室列表、管理入口 403、M2/M3 与登录路由 401。三个库均须有成功迁移，各账号只能看到自己的业务库 | 检查 nginx、容器状态及本库 Flyway 记录。401 只证明路由到达安全过滤器，登录和工单未贯通，接入鉴权时同步更新 |

任一必需步骤失败即停止后续交付。CI 单独保存前端静态制品，当前服务器发布包仍只交付后端。只在部署开启时上传三个应用镜像、版本文件和白名单配置。按本次运行的制品 ID 下载，在执行器及服务器分别验证 SHA-256。发布按环境串行，目标机再用文件锁互斥。各服务沿用本库命名数据卷。验收成功才更新 `/opt/campus/<环境>/current`。Compose 原地更新可能短暂中断，失败不会自动撤销已执行的迁移或已替换的容器。

## 首次接入服务器

| 项目 | 测试 | 生产 |
|---|---|---|
| GitHub Environment | test，仅允许 main 分支 | production，仅允许正式标签，设置 Required reviewers 并禁止绕过 |
| 目标机环境文件 | `/etc/campus/test.env` | `/etc/campus/prod.env` |
| 部署账号可写目录 | `/opt/campus/test` | `/opt/campus/prod` |
| SMTP | 内部 MailPit | 提供真实 SMTP 参数 |

1. 测试和生产分别使用独立 Linux x86_64 主机、部署账号和密钥。安装 Docker Engine、支持 `up --wait` 的 Compose、Bash、Python 3、jq、curl、flock、GNU coreutils 和 tar。部署账号需有 Docker 权限。目标机需能获取 MySQL、nginx 和测试用 MailPit 镜像，无需 Maven 或源码。
2. 在 GitHub **Settings → Environments** 限制允许部署的分支或标签，再分别配置环境级 Secrets。填写 `DEPLOY_HOST`（域名或 IPv4）、`DEPLOY_USER`、可选的 `DEPLOY_PORT`（默认 22）、`DEPLOY_SSH_KEY`（专用私钥）和 `DEPLOY_KNOWN_HOSTS`（通过可信渠道核对过的主机公钥行，非默认端口使用 `[主机]:端口`）。保证托管执行器能经 SSH 访问目标机。不要在公开仓库连接常驻部署执行器或把密钥放入仓库级 secrets。见 [GitHub 安全说明](https://docs.github.com/en/actions/reference/security/secure-use)。
3. 按 [空白模板](server.env.example) 在目标机仓库外创建环境文件，部署账号可读，权限 600 或 400。五个随机值各自单独执行一次 `openssl rand -hex 32`，保留原值供以后部署。禁止提交环境文件、展开后的 Compose 配置或真实凭据。初始化脚本仅在空卷执行。已有旧共享账号的卷需先备份并安排账号迁移，修改配置文件不会重设已有口令。
4. 在 **Settings → Secrets and variables → Actions → Variables** 只打开测试开关，在 CI 选择 main 执行 Run workflow 或等待合入。部署会拒绝过期的 main 构建。检查部署摘要、三个 Flyway 版本和网关，再部署一次确认历史保留。
5. 生产开关单独启用。确认管理员独占标签发布权限，在 main 历史中创建 `vX.Y.Z`，核对发布内容、备份和迁移兼容性，通过人工审批后部署。生产审批规则缺失或无法核验时阻止发布。记录版本号、提交、制品摘要及运行链接。

首轮仅 nginx 绑定到 127.0.0.1:80，保留 SSH 隧道访问，80 端口需空闲。M1 仍信任用户请求头，只能使用测试身份。对外开放前需完成 HTTPS、用户及服务身份鉴权。隧道命令为 `ssh -N -L 18080:127.0.0.1:80 <用户>@<测试机>`，通过浏览器访问 `http://127.0.0.1:18080/revision.txt` 和 `/api/m1/rooms`。

## 查版本与回退

在测试机上核对上次验收版本、实际镜像和网关，三者不一致时排查中断的发布。

```bash
cd /opt/campus/test/current
cat revision.txt
docker ps --filter label=com.docker.compose.project=campus-test --format '{{.Names}} {{.Image}} {{.Status}}'
curl -fsS http://127.0.0.1/revision.txt
curl -fsS http://127.0.0.1/api/m1/rooms | jq -e '.code == 0'
```

按部署窗口操作，或提前通报。确认旧程序兼容当前数据库后，在上一个成功标签的 CI 运行中重跑生产部署作业并重新审批。测试制品保留 2 天，生产 30 天，受仓库配额和保留策略限制。制品过期后重新触发旧标签会重新构建，需重新验收。迁移不兼容时停止写入并评审恢复或前向修复方案。禁止删除服务器数据卷来回退。
