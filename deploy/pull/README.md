# 运维交接清单 · 服务器主动拉取

适用 Ubuntu 24.04 x86_64。测试用 `test`，生产用 `prod`，同一课程主机，环境独立，只有仓库只读下载凭据共用。定时器约每两分钟查询一次，下载和安装期间不会再启动同一服务。

[运维增量升级与回执验收](feedback.md)使用独立定时器和独立凭据。

## 1. 准备与分工

- [ ] 运维保留现有 SSH 白名单、nginx 的 `127.0.0.1:80` 和数据库卷。不新增公网入站规则，不安装 GitHub Runner，不依赖个人电脑或组网服务。
- [ ] 确认服务器有 DNS、校时和出站 HTTPS。允许 `api.github.com` 和 GitHub Actions 制品下载重定向的存储域名（包括 `*.blob.core.windows.net`）。不要固定下载 IP 或禁用 TLS 验证。测试下载约 510 MiB，预留至少 10 GiB 空闲空间，监控流量、磁盘和 Docker 镜像占用。
- [ ] 运维检查 Docker、Compose v2、systemd、python3、openssh-client、bash、curl、jq、flock。沿用 `campus-deploy` 的 Docker 权限和 `/opt/campus/test`，禁止普通用户修改拉取程序或公钥。Docker 权限等价于主机高权限。确认 `/etc/campus/test.env` 可由该账号读取，权限为 400 或 600。保留原密钥，按[服务器准备](../README.md#首次接入服务器)备份三库并演练恢复。
- [ ] GitHub 组织管理员提供仅限 `fudan-spee-2026/campus-resource-platform` 的专用只读凭据。可用组织管理的服务账号细粒度令牌，授予 [Actions 读取](https://docs.github.com/en/rest/actions/artifacts) 和 [Contents 读取](https://docs.github.com/en/rest/commits/commits)，保留默认 Metadata 读取。记录到期日和轮换责任人。如用 GitHub App 安装令牌，需由运维在到期前自动刷新文件。无需写权限、个人开发令牌或仓库 SSH 私钥。
- [ ] CI 维护者为 test 环境设置 `RELEASE_SIGNING_KEY`，仅允许 main 签发。运维从可信渠道核对本仓库 [test.signers](test.signers) 中的公钥指纹 `SHA256:I2+wgErQzckclb+qc+HG23iJ16icI0LxVEeXDL2x46w`。禁止从待部署制品自动更新信任公钥。若主机仅为旧 GitHub 推送流程配置了注释为 `github-actions-campus-test` 的公钥，核实后移除该单条授权，保留个人运维登录。

## 2. 安装测试端

由运维在已校验的 main 版本仓库根目录执行。只需把本目录中的程序、签名公钥和两个 unit 交付给主机。无需将整个仓库或 GitHub CLI 安装到服务器。

```bash
set -e
sudo install -d -m 0755 /usr/local/lib/campus
sudo install -o root -g root -m 0755 deploy/pull/pull.py /usr/local/lib/campus/
sudo install -o root -g root -m 0644 deploy/pull/test.signers /etc/campus/
awk '{print $2, $3}' /etc/campus/test.signers | ssh-keygen -lf -
sudo install -o root -g root -m 0644 deploy/pull/campus-pull@.{service,timer} /etc/systemd/system/
sudo systemd-analyze --man=no verify /etc/systemd/system/campus-pull@.{service,timer}
sudo systemctl daemon-reload
```

将令牌通过密钥管理工具放在 `/etc/campus/test.github-token`，属主 root，权限 0400，文件只含令牌一行。也可在服务器交互式终端运行以下命令，按提示输入。不要发到聊天、代码、日志或命令行参数。

```bash
sudo bash -ec 'umask 077; read -rsp "GitHub read token: " token; echo; test -n "$token"; printf "%s\n" "$token" > /etc/campus/test.github-token; chmod 400 /etc/campus/test.github-token'
```

确认签发作业已成功，先执行一次真实部署。查看日志确认目标版本已验收或已部署，然后启用定时器。若没有可用清单，不要把空跑当作验收。

```bash
sudo systemctl start campus-pull@test.service
sudo journalctl -u campus-pull@test.service -n 60 --no-pager
sudo cat /var/lib/campus-pull-test/last.json
curl -fsS http://127.0.0.1/revision.txt
sudo python3 /opt/campus/test/current/bin/check-web.py
sudo docker ps --filter label=com.docker.compose.project=campus-test --format '{{.Names}} {{.Image}} {{.Status}}'
sudo systemctl enable --now campus-pull@test.timer
systemctl list-timers campus-pull@test.timer
```

**回传结果**只需提供签发运行链接、last.json 中的提交号、网关提交号、六个容器状态、三个 Flyway 版本、页面检查结果和定时器下次触发时间。不要附带令牌、签名私钥、环境文件、完整 Compose 配置或数据库备份。初始管理员按[身份说明](../../docs/backend.md)单独配置。

## 3. 值守与恢复

- 由运维监控 systemd 服务失败和 last.json 与目标提交长期不一致。拉取器只记录本地状态，由独立回传服务写入 GitHub Deployments。每次拉取前检查 CI 成功、仓库和来源，验证签名清单、两个 ZIP 的 GitHub SHA-256、签名覆盖的 campus.tgz 摘要和提交号。安装前再次核对发布状态。同一清单只安装一次。
- 需要暂停时执行 `sudo systemctl stop campus-pull@test.timer`，等待正在运行的服务完成。关闭仓库签发开关只会停止新清单，已有清单仍可拉取。更新程序、单元或公钥后执行 daemon-reload 和一次手动验收，再恢复定时器。
- 下载失败时检查出站代理、令牌有效期、限流与制品保留时间。测试发布包和清单保留两天，过期后在 main 重新运行 CI。若签名失败，核对信任公钥与环境，禁止跳过校验。
- 若存在 `/var/lib/campus-pull-test/installing.json`，说明上次安装未确认。先停定时器、查日志、实际镜像、current、网关及三库迁移状态。修复或恢复到兼容状态后，由运维将该文件改名留档，再手动启动服务复验。不要清空数据卷或删除 last.json 来降级。测试回退通过 revert PR 产生新的 main 版本。
- 每次成功保留版本目录及本地镜像。按容量清理不再使用且已超出回滚窗口的历史版本，不能清理正在运行的挂载、待回滚镜像或数据库卷。

## 4. 生产独立启用与回滚

生产是独立授权事项。先配置受保护正式标签、production 环境人工审批和独立签名密钥，公钥文件为 `/etc/campus/prod.signers`，每行格式为 `campus-prod ssh-ed25519 <公钥内容>`。课程主机按[生产手册](../production.md)单独配置 prod 实例、prod.env、只读凭据引用、邮件沙箱、数据库备份及监控。不得复制 test 私钥、公钥或数据。按[生产流程](../README.md#查版本与回退)执行发布或回滚。
