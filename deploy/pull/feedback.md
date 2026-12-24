# 运维交接清单 · CD 部署结果回传

[CD 工作流](https://github.com/fudan-spee-2026/campus-resource-platform/actions/workflows/cd.yml) · [测试安装记录](https://github.com/fudan-spee-2026/campus-resource-platform/deployments/activity_log?environments_filter=test-runtime) · [生产安装记录](https://github.com/fudan-spee-2026/campus-resource-platform/deployments/activity_log?environments_filter=production-runtime)

## 记录怎么看

| 位置 | 记录含义 |
|---|---|
| CI 的 test、production | 制品经过测试并签发。生产仍须人工批准 |
| CD 的 test-runtime、production-runtime | 同一 SHA、CI 运行号、尝试次数和签名清单 ID 对应的实际部署进度 |
| queued / in_progress | 待拉取 / 验签、下载、复核、安装或验收中 |
| success / failure / inactive | 安装验收成功 / 对应阶段失败 / 下载期间被新发布替代 |
| CD 等待超时 | 50 分钟未收到确认，不能据此断定应用是否已更新 |

CD 只在默认分支的可信代码上运行。它读取已成功签发的 CI 清单，独立验签、核对原制品，然后登记任务并等回执。它不会连接主机、触发安装、访问审批密钥或授予回退权限。只读下载、生产标签、审批和回退继续遵循[拉取说明](README.md)与[生产手册](../production.md)。

## 1. 凭据和网络

- [ ] 保留现有 timer、下载令牌、SSH 白名单和端口。只需允许服务器出站 HTTPS 访问 api.github.com。测试网关仍是回环 80，课程生产仍是回环 18090。
- [ ] 由组织管理员为服务账号配置仅限本仓库的细粒度令牌。只授予 [Deployments 读写](https://docs.github.com/en/rest/deployments/statuses#create-a-deployment-status) 和默认的 Metadata 读取。无需 Contents 写、Actions 写或管理权限。原有 github-token 保持只读。
- [ ] 先接入 test。将回传令牌存入 `/etc/campus/test.deployments-token`，仅一行，root 所有、0400。生产另配 `/etc/campus/prod.deployments-token`。令牌不写进仓库、业务环境文件或聊天。按到期日轮换。两个凭据均有仓库级部署写权限，GitHub 不按环境隔离这项权限。若用 GitHub App，运维需负责刷新安装令牌。
- [ ] 首次创建文件时优先用已有密钥管理工具，或在主机交互终端输入下列命令。每次回传进程启动时由 systemd 重新加载凭据。

```bash
sudo bash -ec 'umask 077; read -rsp "Deployments token: " token; echo; test -n "$token"; printf "%s\n" "$token" > /etc/campus/test.deployments-token; chmod 400 /etc/campus/test.deployments-token'
```

## 2. 从已核对的 main 更新

以下命令从仓库根目录执行。现有拉取服务继续使用原有独立下载令牌。两个环境共用拉取程序，先确认两边无安装进行中。升级时只替换文件，不重启应用，不删除数据，不更改生产签名授权。若服务器只分发文件，取 `deploy/pull/` 下这四个文件即可。

```bash
set -e
sudo systemctl show campus-pull@{test,prod}.service -p Id -p ActiveState
for file in pull.py report.py; do
  sudo install -o root -g root -m 0755 "deploy/pull/$file" "/usr/local/lib/campus/$file.new"
  sudo mv -f "/usr/local/lib/campus/$file.new" "/usr/local/lib/campus/$file"
done
sudo install -o root -g root -m 0644 deploy/pull/campus-report@.{service,timer} /etc/systemd/system/
sudo systemd-analyze --man=no verify /etc/systemd/system/campus-report@.{service,timer}
sudo systemctl daemon-reload
sudo systemctl enable --now campus-report@test.timer
systemctl list-timers campus-report@test.timer
```

测试通过后，在生产维护窗口配置独立令牌并启用 `campus-report@prod.timer`。不得把新令牌写到原有 `campus-pull@prod.service.d/credentials.conf`。未启用回传时，拉取与安装照常进行，回执保留在对应环境的 outbox。

## 3. 首次验收或补报

先确认 CD 已登记对应 CI 运行。若新发布已被旧版程序安装，在拉取服务空闲时执行以下命令。补报只认当前已安装版本，检查 last.json、网关、六个容器、镜像、端口及卷，生产还核对迁移与历史。遇到安装中、未确认或版本不一致时先排查现场。

```bash
sudo -u campus-deploy python3 -I /usr/local/lib/campus/pull.py test --backfill
sudo systemctl start campus-report@test.service
sudo journalctl -u campus-report@test.service -n 20 --no-pager
sudo jq '{run,attempt,sha,stamp}' /var/lib/campus-pull-test/last.json
curl -fsS http://127.0.0.1/revision.txt
```

对照 CD 摘要、test-runtime、last.json 和网关提交号。回传给项目组时只需运行链接、提交号、回传结果、下次触发时间。如本次发布已经使用新版拉取器，无需手动补报。生产核验时使用 prod 和回环 18090。

## 4. 值守和故障处理

- 回传服务约每 30 秒处理本地 outbox。每份清单只保留最新阶段，短暂阶段可能合并。发送成功后在 `/var/lib/campus-report-test/` 保存对应状态，投递失败留待重试。上报内容仅有固定状态文字、必要标识与 CI 链接。
- 401/403 时检查独立令牌的仓库、权限、组织授权和有效期。找不到匹配记录时检查 CD 是否启动、环境和运行号是否一致。回传先于登记到达时，下次自动重试。需要暂停回传时只停 `campus-report@test.timer`。
- CD 超时或早先报告失败后收到新的验收结果，Deployments 会更新，原 Actions 结论不追改。若签名清单和制品仍有效，可在 Actions → CD → Run workflow 选择 main 并输入原 CI 的运行号，重新查询回执。只重跑 CD 不会重装。
- 若下载期间主干变化，等待新清单。若存在 installing.json，按[故障恢复](README.md#3-值守与恢复)处理。不得用补报代替验收，禁止删除数据卷。回滚必须重新审批历史原包并满足迁移集相同。
