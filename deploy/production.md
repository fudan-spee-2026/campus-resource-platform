# 课程生产发布和回退

## 边界

| 核对项 | 测试 | 课程生产 |
|---|---|---|
| 触发 | main 自动 | 管理员创建主干历史中的 vX.Y.Z，审批后签发 |
| Compose 项目 | campus-test | campus-prod |
| 主机回环 | 80 | 18090 |
| 容器网络 | campus-test_default | campus-prod_default |
| 数据卷 | campus-test_campus-test-mysql-data | campus-prod_campus-prod-mysql-data |
| 镜像前缀 | campus/ | campus/prod/ |
| 邮件 | mailpit | smtp-sandbox |
| 拉取服务 | campus-pull@test | campus-pull@prod |

按 [ADR-015](../docs/decisions/ADR-015-production-rollback.md) 共用主机和仓库只读下载授权。生产不向公网开放，不转发到测试隧道。两环境同时不可用时优先核查主机、Docker、磁盘和出站 HTTPS。邮件只进各自沙箱。

## 一次性设置

1. 在 GitHub 启用针对 v* 的标签创建、更新、删除限制，只有管理员能操作。production 只允许标签 v*，配备指定人工审批人，关闭管理员绕过。课程管理员可审批自己发起的发布。审批前检查待部署的真实提交、审批作业和两次版本间的迁移差异。
2. 按[拉取清单](pull/README.md)安装拉取程序与模板单元。核对生产独立的公钥指纹 `SHA256:TlQ0ieBm23hwRySJ+v5QGvLDhVjmbsE3jtyichQrHE4`，安装 [prod.signers](pull/prod.signers) 到 /etc/campus/prod.signers。仅在 production 配置 RELEASE_SIGNING_KEY。
3. 创建 /opt/campus/prod，归 campus-deploy 所有。独立生成 /etc/campus/prod.env 的五个随机值，文件权限 400。设置 COMPOSE_PROFILES=sandbox、MAIL_HOST=smtp-sandbox、MAIL_PORT=1025，不设置外部账号和口令。只读凭据由 systemd 的 campus-pull@prod.service.d/credentials.conf 引用。换令牌时同步确认两个环境均能读取仓库和制品。

```ini
[Service]
LoadCredential=
LoadCredential=github-token:/etc/campus/test.github-token
```

4. 执行 `sudo systemctl daemon-reload`、`sudo systemctl enable --now campus-pull@prod.timer`，检查定时器和 GitHub 配置。确认无待处理旧授权后开启 DEPLOY_PROD_ENABLED。审批只发生在 GitHub。服务器不持有签名私钥。
5. 首次空库部署后按[后端说明](../docs/backend.md)单独初始化管理员。令牌、生产口令、备份及展开后的 Compose 配置均不得贴入日志、PR 或聊天。

## 发布和现场核对

[回传服务](pull/feedback.md)使用独立的生产凭据向 production-runtime 记录实际验收，production 环境继续专用于审批和签发。每次回退的新签发尝试对应一条独立回执。

在主干 CI 通过后使用已核对的完整提交号。不得移动已发布标签。运行前设置 TAG 和 SHA，记录工单、变更范围和维护窗口。

```bash
git fetch origin main --tags
git merge-base --is-ancestor "$SHA" origin/main && git tag "$TAG" "$SHA" && git push origin "refs/tags/$TAG"
gh run list --workflow ci.yml --branch "$TAG" --limit 1
```

构建、空库联调和发布规则均通过后，审批人在该次 Actions 的 Review deployments 选择 production 并确认。等待服务器安装完成，以下命令在主机运行。若同一环境已在拉取，等待其结束，勿并行执行安装。

```bash
sudo systemctl status campus-pull@prod.timer --no-pager
sudo journalctl -u campus-pull@prod.service -n 20 --no-pager
sudo jq '{ref,sha,run,attempt,artifact,digest}' /var/lib/campus-pull-prod/last.json
sudo cat /opt/campus/prod/current/revision.txt
sudo docker ps --filter label=com.docker.compose.project=campus-prod --format '{{.Names}} {{.Image}} {{.Status}}'
curl -fsS http://127.0.0.1:18090/revision.txt
sudo python3 /opt/campus/prod/current/bin/check-web.py 18090
curl -fsS http://127.0.0.1:80/revision.txt
```

从授权电脑运行 `ssh -N -o ExitOnForwardFailure=yes -L 127.0.0.1:18090:127.0.0.1:18090 campus` 后访问 [课程生产首页](http://127.0.0.1:18090/)。重新登录并核对原有数据，测试站点保持独立。

## 回退与恢复

1. 在 /var/lib/campus-pull-prod/history 中找到目标版本的原运行号、提交、制品 ID 和摘要。确认该制品未过期，标签不变。比较目标和当前记录的 migrations，要求完全一致。审批人还要确认新旧业务数据语义兼容。
2. 仅重跑原运行的签发作业。命令在已登录的项目工作区运行，RUN 为目标版本的原 CI 运行号。核对 JOB 的名称后执行第二条命令。

```bash
gh run view "$RUN" --json jobs --jq '.jobs[] | select(.name=="签发服务器拉取清单") | [.databaseId,.name]'
gh run rerun "$RUN" --job "$JOB"
```

3. 重新人工审批，核对新 attempt 与原 artifact、digest。服务器即使命中本地缓存也要检查 GitHub 来源、有效期、ZIP、发布包摘要及新签名。重新运行整个构建会产生不同的制品，不可用于回退。
4. 用同样步骤再次审批新版原制品以恢复。回放历史只改变应用和镜像，不逆向修改数据库。若迁移不匹配，发布新标签做前向修复。
5. 每次替换前自动逐库导出到 /opt/campus/prod/backup.*，包含 revision.txt、三个压缩文件与 SHA256SUMS。逐库一致性不等于跨库同一时刻快照。真实恢复前应停写、保存现场，先在一次性数据库中运行 `sha256sum -c SHA256SUMS`、解压导入并核对 Flyway 记录和关键业务数据。不得直接导入在线库。
6. 发现 installing.json 时暂停 prod 定时器，保留现场，核对实际镜像、数据库和 current，再决定如何恢复。禁止清空卷、删 last.json 或绕过签名。制品保留 30 天，下载过期后改走前向修复。清理时保留当前版本、回退窗口内的备份和制品及全部发布记录。
