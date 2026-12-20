# CI/CD 接入与验收

[查看 CI 运行记录](https://github.com/fudan-spee-2026/campus-resource-platform/actions/workflows/ci.yml) · [工作流入口](../.github/workflows/ci.yml) · [镜像交付](../docs/decisions/ADR-010-ci-delivery.md) · [前后端同版交付](../docs/decisions/ADR-012-web-delivery.md) · [开发流程](../AGENTS.md)

**当前交付边界**。仓库已公开，main 保护已生效。测试和生产由独立的仓库变量控制，未设置时跳过部署。CI 通过表示临时环境验收完成。确认服务器已更新还需检查部署作业、运行镜像和版本文件。开发依赖仍使用 compose.local.yml。

## 触发与合并

| 事件 | GitHub 托管执行器 | 部署条件 |
|---|---|---|
| 普通分支 push 或手动运行 | 分支构建与测试 | 无 |
| 创建或更新 PR | 构建与测试，验证 PR 合入目标分支后的结果 | 无 |
| main push 或手动选择 main | 构建与测试 | `PACKAGE_TEST_ENABLED=true` 生成测试发布包。仅当 `DEPLOY_TEST_ENABLED=true` 时打包并运行[测试 SSH 作业](../.github/workflows/ci.yml) |
| 推送 v 开头的标签或手动选择该标签 | 构建与测试 | 仅当 `DEPLOY_PROD_ENABLED=true` 时调用 [生产发布](../.github/workflows/deploy-prod.yml)，核验版本格式、主干归属、审批规则后等待审批 |

```mermaid
flowchart TD
    A[分支提交、PR、main、版本标签] --> B[ShellCheck、前端构建与浏览器测试、Maven verify]
    B --> C[准备前端静态文件和三个 Java 17 应用镜像]
    C --> D[空库启动、预约验证、重建后查询]
    D --> E{目标及开关}
    E -->|普通分支、PR 或开关关闭| F[仅记录 CI 结果]
    E -->|main| G[Mac 或托管执行器核对最新主干]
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
| [前端交付](bin/check-web.py) | 对比首页、深链接和所有 JS、CSS、图标与本次发布包的内容。缺失资源和未知 API 须返回 404。CI 用 [Chromium](../frontend/tests/nginx.mjs) 验证真实登录页与同源 M1 查询 | 检查只读挂载、文件权限和 nginx 配置 |
| [网关业务验收](bin/smoke.sh) | 查询 HGX204 和带插座的 001 座位，预约次日时段，重复请求返回 40901，他人查询返回 404，取消后再次预约。重建应用后核对取消历史 | 查看失败的 HTTP 路径和响应码。仅 CI 在临时库写入和销毁数据 |
| [服务器验收](bin/stack.sh) | 核对提交号、M1 教室列表、管理入口 403、M2/M3 与登录路由 401。三个库均须有成功迁移，各账号只能看到自己的业务库 | 检查 nginx、容器状态及本库 Flyway 记录。401 只验证未授权请求，登录和工单另由 CI 隔离验证 |

任一必需步骤失败即停止后续交付。CI 额外保留可单独下载的前端制品。开启部署后，完整发布包包含 `deploy/web/`、版本文件、白名单配置和 `images.tar`，覆盖三个应用镜像与 CI 已验收的 MySQL、nginx 和测试专用 MailPit。按本次运行的制品 ID 下载，自动部署验证内部发布包摘要，Mac 部署按 GitHub 制品摘要在服务器校验整个 ZIP 的 SHA-256。发布按环境串行，目标机再用文件锁互斥。各服务沿用本库命名数据卷。验收成功才更新 `/opt/campus/<环境>/current`。Compose 原地更新可能短暂中断，失败不会自动撤销已执行的迁移或已替换的容器。

## 首次接入服务器

| 项目 | 测试 | 生产 |
|---|---|---|
| GitHub Environment | test，仅允许 main 分支 | production，仅允许正式标签，设置 Required reviewers 并禁止绕过 |
| 目标机环境文件 | `/etc/campus/test.env` | `/etc/campus/prod.env` |
| 部署账号可写目录 | `/opt/campus/test` | `/opt/campus/prod` |
| SMTP | 内部 MailPit | 提供真实 SMTP 参数 |

1. 测试和生产分别使用独立 Linux x86_64 主机、部署账号和密钥。安装 Docker Engine、支持 `up --wait` 的 Compose、Bash、Python 3、jq、curl、flock、GNU coreutils 和 tar。部署账号需有 Docker 权限。目标机从包内加载镜像，Compose 使用 `--pull never`。无需访问 Docker Hub 或安装 Maven、Node。
2. 在 GitHub **Settings → Environments** 限制允许部署的分支或标签，再分别配置环境级 Secrets。填写 `DEPLOY_HOST`（域名或 IPv4）、`DEPLOY_USER`、可选的 `DEPLOY_PORT`（默认 22）、`DEPLOY_SSH_KEY`（专用私钥）和 `DEPLOY_KNOWN_HOSTS`（通过可信渠道核对过的主机公钥行，非默认端口使用 `[主机]:端口`）。保证托管执行器能经 SSH 访问目标机。不要在公开仓库连接常驻部署执行器或把密钥放入仓库级 secrets。见 [GitHub 安全说明](https://docs.github.com/en/actions/reference/security/secure-use)。
3. 按 [空白模板](server.env.example) 在目标机仓库外创建环境文件，部署账号可读，权限 600 或 400。五个随机值各自单独执行一次 `openssl rand -hex 32`，保留原值供以后部署。禁止提交环境文件、展开后的 Compose 配置或真实凭据。初始化脚本仅在空卷执行。已有旧共享账号的卷需先备份并安排账号迁移，修改配置文件不会重设已有口令。
4. 在 **Settings → Secrets and variables → Actions → Variables** 只打开测试开关，在 CI 选择 main 执行 Run workflow 或等待合入。部署会拒绝过期的 main 构建。检查部署摘要、三个 Flyway 版本和网关，再部署一次确认历史保留。
5. 生产开关单独启用。确认管理员独占标签发布权限，在 main 历史中创建 `vX.Y.Z`，核对发布内容、备份和迁移兼容性，通过人工审批后部署。生产审批规则缺失或无法核验时阻止发布。记录版本号、提交、制品摘要及运行链接。

## 从白名单 Mac 部署测试环境

[ADR-014](../docs/decisions/ADR-014-test-ssh.md) 记录当前网络选择。仓库变量设 `PACKAGE_TEST_ENABLED=true` 和 `DEPLOY_TEST_ENABLED=false`，保留 test 的 main 分支限制与专用密钥。确认服务器端已有三库备份，避免和其他人的部署重叠。

在白名单 Mac 上使用已登录的 GitHub CLI、jq 和已核对主机公钥的 SSH 别名 `campus`。现有别名需有权限用 `runuser` 切换到 `campus-deploy`，远端登录 shell 为 Bash。服务器还需 unzip 及出站访问 GitHub 公共 API。仓库根目录执行以下命令。

```sh
bash deploy/bin/deploy-test-mac.sh --check
bash deploy/bin/deploy-test-mac.sh --apply
```

第一条只核对 main、构建结果、制品元数据和部署账号权限。第二条将最新 main 成功构建的 ZIP 经 SSH 传入。仅接受测试作业已跳过或失败的运行。服务器以部署账号核对摘要、再次检查 main、执行同包安装脚本并核对网关提交号。失败后检查实际运行版本再重试。GitHub 令牌留在 Mac，部署不需要登录镜像仓库。

运维保持公网 SSH 白名单及 nginx 回环监听，保留部署账号、主机公钥、环境文件、发布目录和 MySQL 数据卷。恢复自动部署前，运维需提供执行器可达的受限 SSH 目标、端口及主机公钥指纹，说明执行器如何进入该网络。CI 维护者核对并更新 test 环境连接参数，确认连通后开启 `DEPLOY_TEST_ENABLED`，以 main 运行及实际网关版本验收。无需更改生产配置。

## 访问测试环境

nginx 只监听服务器回环地址。使用已授权的个人 SSH 账号建立隧道，部署专用密钥不用于端口转发。已配置本机别名 `campus` 时运行以下命令，否则将别名替换为自己的 SSH 目标。

```sh
ssh -N -o ExitOnForwardFailure=yes -L 127.0.0.1:18080:127.0.0.1:80 campus
```

在浏览器打开 [首页](http://127.0.0.1:18080/)，直接刷新 [我的预约](http://127.0.0.1:18080/bookings) 应加载同一版本页面。核对 [提交号](http://127.0.0.1:18080/revision.txt) 和 [M1 教室列表](http://127.0.0.1:18080/api/m1/rooms)。首次测试管理员按[后端接入说明](../docs/backend.md)单独初始化。仅使用测试账号。网关仍限制 M1 管理入口，未开放公网。

## 查版本与回退

在测试机上核对上次验收版本、实际镜像和网关，三者不一致时排查中断的发布。

```bash
cd /opt/campus/test/current
cat revision.txt
python3 bin/check-web.py
docker ps --filter label=com.docker.compose.project=campus-test --format '{{.Names}} {{.Image}} {{.Status}}'
curl -fsS http://127.0.0.1/revision.txt
curl -fsS http://127.0.0.1/api/m1/rooms | jq -e '.code == 0'
```

按部署窗口操作，或提前通报。确认旧程序兼容当前数据库后，在上一个成功标签的 CI 运行中重跑生产部署作业并重新审批。测试制品保留 2 天，生产 30 天，受仓库配额和保留策略限制。制品过期后重新触发旧标签会重新构建，需重新验收。迁移不兼容时停止写入并评审恢复或前向修复方案。禁止删除服务器数据卷来回退。
