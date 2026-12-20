# TASK-05A-I-E：outbox 单次执行与进程恢复

依据：[M2开发计划 v1.3](https://github.com/fudan-spee-2026/campus-resource-platform/blob/2965b4a536f8a05ab717e87a3809fc8ddacf1b04/M2开发计划.md) §12.3/14、TASK-05A-I，以及 [ADR-007](../decisions/ADR-007-m2-private-outbox.md)。用户于 2026-11-03 要求继续独立开发；沿用 feat/m2-outbox-core，从已验收提交 1ae3233 追加本批，不合并其他分支。用户已亲自复验并确认本批，授权在原功能分支提交/推送及更新 Draft PR #5；实际提交与远端 CI 结果以分支历史和 PR 最新 head 的 Checks 为准，不包含合并或部署。

## 局部计划细化 CR-005

原 TASK-05A-I 已验证存储、租约和新服务实例恢复。本批补充单次执行编排及真实子 JVM 异常退出后的恢复；业务规则、外部契约和迁移编号均不变。只修改 M2 integration 私有代码/测试、ADR-007、结构说明及本批文档；不修改 common、HTTP/安全接口或数据库结构。

- [x] 单次只领取一项，领取事务提交后才调用可信内部 Delivery；拒绝从已有事务调用，避免网络操作落在调用方事务内。
- [x] Delivery 返回经未来 adapter 解释的完成/重试结果，不在本批解释 HTTP 状态或 M1/M3 响应。无生产 Delivery、自动注册或定时发送。
- [x] 完成时在同一新事务先校验并完成租约，再执行本地结果回调；任一步失败全部回滚，随后以原命令重试。回调只允许本库事务操作，禁止 HTTP/外部副作用。
- [x] 异常仅转为 UNKNOWN 类别；租约失效、存储故障有有限返回值，不返回原异常/载荷/token；不捕获 Error，进程退出由持久租约恢复。
- [x] 真实 MySQL 验证失败退避、事务外发送、结果事务原子性、旧 worker 拒绝及并发；真实子 JVM 在 Delivery 内异常退出，再由父进程在租约到期后恢复同一命令。
- [x] 全仓 wrapper clean verify、关键保护验红并逐字节恢复。
- [x] 用户已人工验收，授权提交、推送并更新原 Draft PR #5；实际交付记录见分支历史及 PR，不合并 main。

## 验收边界

需求覆盖 RX-01 的可靠执行基础、R2-03/R2-04 的后续结果事务基础。SUCCEEDED 仍仅代表内部交付已确认，不能推导申请 APPROVED。重试可能再次调用 Delivery，未来真实接收方必须保证原 commandId 的幂等；本批不能证明远端恰好执行一次。

本批不创建申请 V3、业务状态 CAS、审批历史或 RELEASE；测试以 audit_log 隔离夹具代表本地事务结果，不能宣称实际审批接线。G01～G04、真实 HTTP、调度与完整 T-INT/T-E2E 继续待完成。V2→V3→V4 的人工集成门槛保持不变。

进程测试只启动由本测试创建的 Java 子进程，输入临时容器连接信息经标准输入传递，不写文件或命令行；子进程退出不会关闭父进程或用户应用。使用可控 Clock 推进租约，不以 sleep 模拟期限。

## 执行记录

- 2026-11-03T11:04:25+08:00：首轮在测试编译阶段失败，原因是 registerBean 对 ObjectMapper 构造方法引用的重载歧义；改为无参 lambda，未修改业务断言。
- 2026-11-03T11:05:19+08:00：第二轮编译通过，但 Testcontainers 找不到 Docker socket，属于环境错误，不能算测试通过。
- Docker Desktop 启动又报 Secrets Engine 的 engine.sock 无法改名。检查确认故障目录只有零字节 socket；正常停止失败后，仅结束已核实安装路径下的报错 Docker 进程，将该目录改名保留备份，未重置或清理镜像/容器/VHDX。重启后 Windows/Ubuntu 均确认 Engine 29.9.2，临时 MySQL 8.4 正常启动。
- 2026-11-03T11:11:29+08:00：本批 OutboxExecutorTest 18 项通过，失败/错误/跳过均为 0，包含真实子 JVM halt(24) 后的租约恢复；此时尚未将全仓验证和验红签为完成。
- 2026-11-03T11:13:22+08:00：临时去掉结果事务包装，仅运行 callbackFailureRollsBackItsWritesAndAcknowledgementThenRetries，恰好 1 项断言失败，错误/跳过为 0；不是编译或容器故障。finally 逐字节恢复源码，SHA256=58bc07eec6a9fe1993c3ad28fa80fc24a0f1c4d913923377cbc8064abb4d993e。恢复后的全仓 clean verify 另记。
- 原始日志：tmp/m2/verify-outbox-executor-first.log、tmp/m2/verify-outbox-executor-second.log、tmp/m2/verify-outbox-executor-third.log、tmp/m2/executor-atomicity-broken.log、tmp/m2/verify-outbox-executor-full.log；这些本地日志、验红脚本/备份及 target 不提交。

## 测试与验收映射

| 私有子项 | 真实验证 |
|---|---|
| 领取后事务外发送 | oneInvocationClaimsOnlyOneTaskAndSendsOutsideTransactions：发送期间独立连接看到已提交的 IN_FLIGHT；结果回调处于真实事务。outerTransactionsAndSynchronizationAreRejectedBeforeClaiming 覆盖普通/只读事务及仅同步上下文 |
| 本地结果原子性 | callbackFailureRollsBackItsWritesAndAcknowledgementThenRetries：先写本地夹具再抛异常，夹具及 SUCCEEDED 一起回滚；databaseFailureDuringLocalResultAlsoRollsBackTaskCompletion 使用真实 NOT NULL 错误；完成 SQL 的真实 CHECK 失败时回调不执行 |
| 失败与重试 | 原 commandId/id/payload/version 保留，新尝试使用新租约；最小重试间隔、未知异常脱敏、null/非法结果、线程中断保留；领取或重试写入失败不静默丢任务 |
| 旧 worker 与并发 | 精确到租约截止的迟到完成拒绝回调；新 worker 重领后，旧成功/失败均不能覆盖新租约；两线程同时进入 Delivery 并处理不同任务 |
| 进程异常恢复 | killedChildJvmKeepsCommittedLeaseAndParentRecoversSameCommand：启动独立 Java 子进程，在真实执行器 Delivery 内 halt(24)，无正常关闭钩子；父进程确认租约已提交，未到期不发送，到期后以同 id/command/version 及 attempt=2 完成；不宣称模拟了远端实际写入 |

## 用户复验

位置：C:/Users/chenkejun/.codex/worktrees/m2-application-rules/CampusResourceServicePlatform；分支 feat/m2-outbox-core。此目录名称沿用历史工作区，不代表当前是申请分支。Docker Desktop 须运行并已启用 Ubuntu-22.04 集成。

~~~powershell
wsl -d Ubuntu-22.04 --exec bash -lc "cd /mnt/c/Users/chenkejun/.codex/worktrees/m2-application-rules/CampusResourceServicePlatform && ./mvnw -B -ntp clean verify"
~~~

本次已验证 common 14 + M2 52 = 66 项，失败/错误/跳过均为 0；其中原 OutboxStoreTest 29、OutboxMigrationTest 3、OutboxConfigurationTest 2，以及本批 OutboxExecutorTest 18。测试数只统计本分支，不叠加其他分支。本地技术证据如下；远端验证必须查看包含本批增量的最新 head，不能引用旧 head 的 CI 代替。

用户人工验收已完成，授权边界见末段。实现入口：[OutboxExecutor](../../services/m2-classroom/src/main/java/edu/fudan/campus/classroom/integration/OutboxExecutor.java)，[测试](../../services/m2-classroom/src/test/java/edu/fudan/campus/classroom/integration/OutboxExecutorTest.java)。

## 最终本地验证（2026-11-03）

- 2026-11-03T11:18:08+08:00：恢复源码后，全仓 ./mvnw -B -ntp clean verify 为 BUILD SUCCESS，全部 5 个 Maven reactor 模块成功。
- 2026-11-03T11:24:21+08:00：用户在本批 C 盘工作区亲自执行同一完整 clean verify，BUILD SUCCESS；common 14 + M2 52 = 66 项，失败/错误/跳过均为 0。OutboxExecutorTest 18、OutboxMigrationTest 3、OutboxStoreTest 29、OutboxConfigurationTest 2 全部通过；与当前 Surefire XML 汇总一致，执行器源码哈希仍与验红前一致。本条记录技术复验通过，不代签本批范围/规则人工验收、提交授权或外部契约评审。
- Surefire XML 汇总为 66 项、失败 0、错误 0、跳过 0；common 14、M2 52，其中 OutboxExecutorTest 18。本分支 50 项用例使用真实 MySQL 8.4（执行器 18、存储 29、迁移 3），其余为现有公共/配置测试，无 H2 或 Docker 跳过。
- 全仓复跑后的子 JVM 恢复、结果回滚、并发及既有迁移/存储用例均通过；验红前后 OutboxExecutor.java 字节哈希一致。原 V1/V4 迁移、依赖版本、公共协议均未改动。
- 本批仅 5 个待审文件：新执行器、新测试、本记录，以及 ADR-007/structure 增量；格式检查通过。没有添加临时日志、备份、个人配置或构建产物。
- 用户已确认本批并授权原分支 commit/push、更新 Draft PR #5；实际提交与远端结果见分支历史和 PR Checks，无合并/部署。原已验收任务和各独立功能分支保持；本增量不替代完整 RX-01/T-INT/T-E2E 的真实联调验收。

## 人工验收与授权

2026-11-03：用户亲自复验后提供完整日志。助手核对 11:24:21 的 BUILD SUCCESS、66/0/0/0，并明确要求确认本批“任务执行、失败重试、事务回滚、进程恢复”的功能范围，说明确认后会在原 feat/m2-outbox-core 提交/推送、更新 PR #5，不合并 main；用户随后回复“继续”。据此记录本批已获人工验收和上述提交/推送/PR 更新授权，ADR-007 本次 M2 私有增量已接受。此记录不代替跨组契约、公共改动或 schema 评审，也不包含合并、处理合并冲突或部署。
