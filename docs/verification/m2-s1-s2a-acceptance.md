# M2 第一批人工验收单：计划、环境与私有身份基础

> 日期：2026-11-02。范围：TASK-01 已完成的本地准备 + TASK-02A（S2a）；不是整个 M2 的最终验收。
> 分支：feat/m2-contract-baseline；2026-11-02 用户已验收本批，授权按约定拆分提交/推送功能分支及发起 PR；提交标识以分支历史为准。
> 本单提供核查路径和预期结果，不能代替用户的验收结论。

## 1. 本批具体交付什么

| 验收项 | 应有行为/边界 | 证据 |
|---|---|---|
| 私有用户/RBAC 存储 | M2 内建立用户、角色、权限及关系表；用户名唯一，关联有唯一键和外键，状态仅 ACTIVE/DISABLED | [V2 迁移](../../services/m2-classroom/src/main/resources/db/migration/V2__identity_rbac.sql)、IdentityDatabaseTest.mysqlRejectsDuplicateUsernameAssociationsAndMissingForeignKeys |
| 密码处理 | 新密码至少 12 个 Unicode 字符、UTF-8 最多 72 字节；BCrypt 带随机盐；正确密码匹配，错误密码失败；密码空白不被悄悄 trim | PasswordPolicyTest、PasswordServiceTest、IdentityDatabaseTest.userRoundTripHashesPasswordAndFillsServerTimestamps |
| 权限计算 | 多个有效角色的权限取并集、去重；角色停用/撤权后查询减少；用户停用后无角色和权限 | [AuthorizationMapper](../../services/m2-classroom/src/main/java/edu/fudan/campus/classroom/rbac/AuthorizationMapper.java)、IdentityDatabaseTest 的权限测试 |
| 时间与输出保护 | 插入/更新使用服务端 Asia/Shanghai Clock；更新不重写创建时间；用户 JSON 不输出 passwordHash | IdentityDatabaseTest、IdentityPersistenceTest；后者是序列化测试，不是 HTTP 响应验收 |
| 迁移/种子 | 空库建表；V1 升级保留审计数据；二次迁移无重复；强制改变种子校验和重放两次，不恢复撤权、不覆盖停用/名称/密码 | [IdentityMigrationTest](../../services/m2-classroom/src/test/java/edu/fudan/campus/classroom/user/IdentityMigrationTest.java) 的 3 个测试 |
| 默认最小授权 | 初始 5 个角色、8 个 M2 权限；无内置用户或密码。STUDENT 无申请权；ADMIN 默认不包含申请或审批权限；服务权限不在可分配人类目录 | R__seed.sql、IdentityMigrationTest.emptyDatabaseReplaysAllMigrationsAndSeedsOnlyIntendedGrants |
| 环境配套 | Docker 程序与主要 VHDX 在 D:/software/DockerDesktop；Ubuntu 可访问引擎；预检检查 Java17、wrapper LF、Docker 和 Compose 配置 | [执行记录](m2-s1-s2a-2026-11-02.md)；Compose 实际长期服务启动/健康检查尚未验收 |
| 计划与契约材料 | 业务规则、需求/任务/验收关系可找到；契约/ADR 明确待评审；M1/M3 快照明确为协作子集 | [开发计划](../../M2开发计划.md)、[验收清单](../../M2验收清单.md)、[外部确认清单](../../M2外部协作确认清单.md)；ContractSnapshotTest |

## 2. 本批没有交付什么

- 没有登录/JWT 新签发、公共过滤链接入、用户/角色管理 HTTP 接口。
- 没有可操作的登录/管理页面；没有申请、审批、超时、outbox、通知等完整业务流程。
- 没有真实 M1/M3 联调、前端交付或部署上线证据。
- 没有将 G01～G04 的草案当作已经评审通过；本批验收不批准它们实施。

后续不能因本批通过就将上述未完成项标为“已实现”。本批为后端基础，主要用真实行为测试验收；页面和 HTTP 演示随对应阶段提供。

## 3. 用户怎样复验

### 第一步：检查交付范围是否符合你的要求

阅读上面两表，以及开发计划的业务规则。重点确认：普通学生默认无申请权、ADMIN 默认不自动获得审批权、无内置可登录账号。若不同意其中任何规则，先记录并修改计划，再调整实现和测试；不要为了提交而先认可。

### 第二步：亲自执行一次全仓验证

打开 Docker Desktop，确认引擎已启动。在 PowerShell 执行：

~~~powershell
wsl -d Ubuntu-22.04 --exec bash -lc "cd /mnt/d/2026fall/CampusResourceServicePlatform && ./mvnw -B -ntp verify"
~~~

预期：

- 最终 BUILD SUCCESS；common 14 项、M2 40 项，共 54 项。
- 每个测试类 Failures=0、Errors=0、Skipped=0。
- M2 测试数：PasswordPolicyTest=14，PasswordServiceTest=6，ContractSnapshotTest=8，IdentityPersistenceTest=4，IdentityDatabaseTest=5，IdentityMigrationTest=3。
- 日志包含 Testcontainers 连接 Docker、启动 mysql:8.4，以及 Flyway 执行迁移；不是用 H2 替代。
- 测试使用隔离临时数据库，完成后由 Testcontainers 自动清理；不需要你启动长期 campus-mysql 容器，不要手工删业务库或数据卷。

全仓成功还不证明页面或跨模块业务已完成，要与第 2 节的边界一起判断。

### 第三步：抽查两段关键行为

打开 [IdentityDatabaseTest](../../services/m2-classroom/src/test/java/edu/fudan/campus/classroom/user/IdentityDatabaseTest.java)：

1. effectivePermissionsAreDistinctUnionAndReflectRevocationAndDisabledRoles：先给两个角色重叠权限，检查去重；停用角色后权限减少；再撤权后结果继续减少。
2. disabledUserAndUnassignedUserReceiveNoAuthority：先验证有效用户确实能获得权限，再停用同一个用户，检查角色和权限都为空。

再查看 IdentityMigrationTest.changedRepeatableSeedDoesNotRestoreRevokedGrantsOrOverwriteConfiguration：先人为撤权、停用和修改资料，再改变种子文件校验和，验证实际重放后仍保留这些修改。

这些测试调用真实 Mapper/数据库或 Flyway，没有把被测权限逻辑 mock 成固定返回值。若你不能判断断言是否合理，可以请组员复核上述少量关键方法和 V2/R__seed；不必从几千行契约 JSON 开始逐行检查。

## 4. 已有结果及局限

- 2026-11-02 14:17:57 +08:00：完整 verify，54 项全部通过，失败/错误/跳过均 0。
- 已抽查测试有效性：临时去掉 SQL 的用户 ACTIVE 条件，停用用户测试恰好失败 1 项；逐字节恢复源码后，14:23:16 定向测试通过。
- 2026-11-02 15:29:46 +08:00：用户亲自全仓复跑成功，common 14 + M2 40 = 54 项，失败/错误/跳过均 0；当前 9 份 Surefire XML 已核对一致。此前被定向抽查覆盖的 IdentityDatabaseTest XML 已恢复为 5 项。技术复验通过尚不代替用户对范围/规则的人工验收结论。
- 首次数据库测试有 3 处失败，已修正测试夹具缓存处理和 CHECK 错误码断言；失败过程保留在执行记录，没有删掉失败用例。
- Flyway 11.7.2 对 MySQL 8.4 输出支持版本提示，真实迁移已通过；没有擅自升级锁定依赖。提示不等于测试失败，也不代表所有未来迁移已获保证。
- Compose 只验过配置解析和环境预检，尚未验收长期服务运行；契约检查只验证文件声明，不能证明服务端已实现鉴权。

本地证据（构建/临时目录不提交）：

- tmp/m2/verify-mysql-2026-11-02.log：完整构建和逐类结果。
- tmp/m2/identity-guard-broken.log、identity-guard-restored.log：验红/恢复结果。
- services/m2-classroom/target/surefire-reports 与 common/target/surefire-reports：实际测试报告。

需要长期保留的范围、命令、结果和局限在 [执行记录](m2-s1-s2a-2026-11-02.md)；本地日志不能代替后续 PR 的 CI 结果。

## 5. 验收结论怎么写

验收可分三种，不要求为了保存进度一次认可全部功能：

- **通过本批基础验收**：范围、规则和证据符合预期；允许按此前拆分提交并推送功能分支，跨组评审和合入条件另行满足。
- **有条件通过**：写明哪些项接受、哪些仍须修改；只提交你明确接受且可独立验证的部分。
- **暂不通过**：指出不认可的具体规则、行为或证据，我先修正，不提交。

如果你复验后认可，可以回复：

> 我通过本批 S1/S2a 基础验收，允许按约定拆分提交并推送功能分支；跨模块契约与未完成业务继续待验收。

以上是可选回复示例，不是预先替你签收，也不等于允许合并 main 或部署。

## 6. 当前批次的实际结论

2026-11-02 用户亲自复跑 54 项测试通过，审阅范围/规则及推送不修改 main 的说明后，回复“好的，按照流程要求继续吧”。据此记录本批 S1 本地准备/S2a 人工验收通过，按已说明流程拆分提交、推送当前功能分支及发起 PR。外部契约、真实联调、后续批次以及 main 合并/部署不在本次验收授权内。
