# M3 对 M2 外部协作清单的逐项回复草案

> 编写日期：2026-11-03；版本：v1；状态：**M3 回复建议，待本人及相关组评审**。
> 本文准备 C01～C12、B01～B08 的可讨论回复，不代表用户已经同意各项设计，也不代表三组已经确认或接口已实现。
> 需求关联：R3-01～R3-04、RD-04～RD-07、RX-02，并涉及 R1-04、RX-01、RX-03 的协作边界。

## 1. 依据与当前仓库事实

- 输入：[M2 外部协作确认清单 v1](review-inputs/M2外部协作确认清单-v1.md)，原文日期 2026-11-02；归档副本保留原文，其指向 M2 私有计划的相对链接不表示本仓库存在那些文件。
- 分工依据：[分工方案](../course/分工方案.md)、[ADR-003](../decisions/ADR-003-public-layer-split.md)。ADR-003 当前仍为“提议”；用户已说明本人负责 M3，但没有确认组员人数或其他组人员安排。
- 开发规则：[AGENTS.md](../../AGENTS.md)；接口基线：[跨模块接口契约](README.md)；状态基线：[需求矩阵](../requirements/README.md)。
- M3 本地需求与后续工作：[开发计划](../m3/M3开发计划.md)、[验收清单](../m3/M3验收清单.md)；其中新增业务默认值仍待 M3 审阅，不能反向视为三组已确认的契约。
- 检查基线：本地提交 `cce13da`。M3 当前仅有启动类、包占位、配置与 `audit_log` 初始迁移，未发现工单/通知 Controller、投递任务表或 M3 测试。
- `common/security` 当前只承载单个 `role` 等基础字段，尚未实现本清单提出的 `roles`、`permissions`、`kind`、`iss/aud` 完整校验。
- `common/audit/AuditAspect` 当前序列化全部方法入参，并静默忽略写入异常，不满足本文的安全摘要及可观察失败建议。
- 当前仓库未见输入中提到的 ADR-004/005、M2 契约评审包或三服务 OpenAPI JSON；M2 私有实现/测试进度属于对方说明，本文未验证。

文中的新增路径、字段、错误码、权限、参数及默认值都是**评审候选**。现有 Java DTO、OpenAPI 快照、数据库及共享组件不因本文自动改变。评审通过后先形成 ADR/快照，再按仓库流程实现；设计评审与真实联调分别记录。

## 2. 逐项回复表

“建议同意/修改”表示本次拟回复的立场，仍待用户审阅。职责按模块分配，真实姓名由本人/各组补填；所有日期保持待排期，不以编写日期代替确认日期。

| 编号 | M3 建议结论 | 具体约定或替代方案 | 建议实现/评审职责 | 预计可联调日期 | 确认人及日期 |
|---|---|---|---|---|---|
| C01 | 建议同意职责；人员安排待确认 | M3 承担工单、统一邮件通知和 `common/audit`；M2 承担用户/登录/RBAC/`common/security`；M1 承担资源与占用裁决。各服务只写自己的数据库。M2 单人负责、M3 组员和公共评审人员由项目组确认并补入 ADR-003，不代替其他成员同意。 | 三组负责人；M3 回复由本人审阅 | 待三组排期 | 待各方填写 |
| C02 | 建议同意 | 内部 `POST /auth/login`、网关 `POST /api/auth/login`；接受 `accessToken/tokenType/expiresIn/identity`。M3 不另建用户库或登录入口。`identity` 展示信息不能代替服务端授权。 | M2 实现；M3 接入/测试 | 待身份契约评审及 M2 接口就绪 | 待各方填写 |
| C03 | 建议同意并补充迁移方式 | M2 提供公共验签/身份/过滤接入组件；M3 配置过滤链、权限和工单归属校验。从已验签上下文取得操作人，不接受请求体伪造身份。建议三组同步迁移到新身份契约，不承诺旧 `JwtPrincipal` 源码兼容；变更须通知所有调用者、在同一兼容版本集合内验证，不能缺字段时退回旧角色授权。 | M2 改 common；三组接入/交叉评审 | 待公共组件评审与同步升级 | 待各方填写 |
| C04 | 建议同意并细化 | 使用 §3 的字段、类型与必填约束。无院系用户允许登录；M3 首版报修不按院系阻止上报，工单权限按本人/被派单人/管理权限区分。此报修范围策略仍待组内确认。 | M2 签发；M3 校验业务范围 | 与 C03 同步 | 待各方填写 |
| C05 | 建议同意失效窗口 | 用户 token 15 分钟、无 refresh token。M3 本地验签按快照授权；撤权最长存在剩余有效期，加 §3 的 30 秒容差，不宣称全平台即时吊销。派单候选资格在提交派单时另做在线复核，复核失败不落派单。高风险操作若要求即时撤权，另行评审在线校验。 | M2 当前资格查询；M3 复核/测试 | 待身份及目录接口就绪 | 待各方填写 |
| C06 | 建议同意并补充配置责任 | `JWT_SHARED_SECRET` 环境注入、至少 32 字节；仅 HS256，校验签名、iss/kind/aud/时间/必要字段；无效凭据 401，有效身份无权限 403。测试/生产禁止使用现有开发回退密钥。由项目组指定部署负责人安全注入；共享密钥持有者在同一信任域内。轮换方案见 §4。 | M2 公共校验；部署负责人待指定；三组接入 | 待环境及密钥注入安排 | 待各方填写 |
| C07 | 建议补充后同意 | 提交 §5 的 M3 权限目录及默认角色模板。维修资格依赖当前有效用户与 `maintenance:work`，不能只检查 `MAINTAINER` 名称。权限码变更由能力实现者与 M2 共同登记；对象归属不可被角色或管理权限绕过。 | M3 定义/实现；M2 登记/种子；跨组评审 | 待权限目录评审 | 待各方填写 |
| C08 | 建议同意；映射待确认 | 用户、工单及 M2 申请 ID 为正整数十进制字符串，不带前导零；M1 roomId 暂沿用 JSON 数值 Long。院系使用稳定 `departmentCode`，无院系为 null；不以显示名或空串自动推断。院系清单由 M2/项目组维护，M1 负责现有教室字段映射。 | M2/项目组维护代码；M1 映射；M3 存引用 | 待 M1/M2 映射规则确认 | 待各方填写 |
| C09 | 需要受限用户目录；通知入口不需要再查邮箱 | 需要维修候选列表、派单时实时资格复核、维修管理待办收件人及 M3 自身通知的批量联系快照，字段和候选路径见 §6。M2→M3 通知已携带可信收件快照，M3 不重新查邮箱改写该请求；普通姓名展示使用业务快照，首版不另要通用批量姓名接口。 | M2 提供受限 API；M3 调用；M2/M3 评审 | 待新增目录契约获确认 | 待各方填写 |
| C10 | 建议同意并补齐方向 | 接受 SERVICE token 5 分钟、按 subject/aud/权限校验；人类 ADMIN 不获得集成权限。M1→M3 通知、M3→M1 下架/恢复、M3→M2 目录及 M2→M1 查询方向见 §4；不把一张全权限服务 token 通用于所有接收方。 | M2 颁发；M1/M3 接收校验 | 待调用矩阵及 token 获取方案确认 | 待各方填写 |
| C11 | 建议修改：补 M2 统一服务取 token 能力 | 建议采用 §4 的内网客户端凭据入口，由 M2 固定映射 clientId→subject→aud→权限。M1/M3 不自行签发、不复用 M2 subject、不转发用户 token 充当后台身份。这会增加 M2 开发职责，需 M2 明确接受；若选其他方案，须在 ADR 中替换，不能默认此入口已存在。 | M2 签发/凭据注册；调用方缓存；部署负责人配置内网/轮换 | 待 M2 与部署侧评审排期 | 待各方填写 |
| C12 | 建议同意并补充发布顺序 | 保留 `{code,message,data}` 与真实 HTTP 状态；服务路径不带 `/api/mX`。内部地址/环境变量及发布顺序见 §10。旧 token 重新登录；三组新身份接入完成前不开放正式联调，不以 `permitAll` 验收。 | 三组接口负责人；部署负责人 | 待 §10 依赖就绪后排期 | 待各方填写 |
| B01 | 建议修改为统一通知信封 | 保留 `POST /integration/notifications`，将专用 `applicationId` 映射为 `businessType=APPLICATION`、`businessId`，统一覆盖 M1 预约及 M3 工单；字段、响应见 §7。M2 事件没有兼容别名自动转换，调用方随快照同步更新。 | M3 接口/持久化；M1/M2 客户端适配 | 待通知快照评审及实现就绪 | 待各方填写 |
| B02 | 建议同意并明确异常策略 | 采纳 §8 的收件规则：撤销首版只通知申请人；名单由 M2 按当前权限/院系产生。每批最多 100，超量按稳定批次拆分；空名单、非法/缺失邮箱在 M2 先隔离并记录，不改变审批状态。M3 对到达的非法请求整批拒绝，合法收件人按人投递。 | M2 名单/分批/异常记录；M3 校验/投递 | 待收件规则确认 | 待各方填写 |
| B03 | 建议同意并补齐参数表 | §8 逐模板列出必需参数，文本值白名单、固定标题/正文，不接收任意 HTML/URL/凭据。无前端地址时仅发送文本与业务编号；M3 维护模板，M2 确认业务措辞。 | M3 渲染；M2 业务评审；M1 补自己的模板 | 待模板参数共同确认 | 待各方填写 |
| B04 | 建议同意并限定幂等边界 | 以 `(已验签 callerSubject,eventId)` 唯一；通知及投递任务同事务落库后返回接受。相同 key 同规范化载荷仅返回已接受，不重建任务；不同载荷返回 409/40931。去重、保留、SMTP 不确定发送窗口见 §7。 | M3 持久化/唯一约束/恢复；M2 固定事件快照 | 待持久化及故障用例通过 | 待各方填写 |
| B05 | 建议同意并补充错误分类 | M2 重试 HTTP 交接，M3 接受后负责邮件重试；400/401/403/409/413/429/5xx 处理、部分失败、管理查询/重试见 §7。首版不增加业务回调或面向 M2 的结果查询依赖；不因邮件失败换 eventId。 | M2 outbox；M3 投递及管理界面/API | 待错误快照/重试实现就绪 | 待各方填写 |
| B06 | 建议修改公共切面，采用显式安全摘要 | 由 M3 改造公共组件，默认 detail 为空，禁止遍历序列化原始参数；只允许显式字段白名单摘要。身份、异常、事务回滚、写入失败可观察规则见 §9。M2 实现自己的 AuditWriter 和业务审批历史；公共变更须 M2 至少一人评审。 | M3 common/audit；各服务 Writer；M2 跨组评审 | 待安全设计及公共 PR 评审 | 待各方填写 |
| B07 | 需要；关联 C09/C11 | 使用 §6 的受限人员/联系快照服务及 §4 的独立 M3 subject。M3 管理员通过 M3 权限受控入口取派单候选，维修人员不获得 M2 `user:manage`、通用用户列表或服务凭据。 | M2 目录/token；M3 代理查询及对象授权 | 待 C09/C11 接口就绪 | 待各方填写 |
| B08 | 建议同意验收方式；日期待排期 | 本地 `MAIL_HOST=localhost, MAIL_PORT=1025`，MailPit 页面 8025；容器内使用 `mailpit:1025`。按 §11 验证重复接收、重启恢复、逐人重试及脱敏；业务结果不依赖 SMTP 成功。当前没有已实现的通知接口，不填写虚构可用日期。 | M3 实现/取证；M2 共验；部署负责人配置 | 待 §10 依赖及 §11 用例就绪 | 待各方填写 |

## 3. 身份字段与校验建议（C03～C06、C08）

| 字段 | USER | SERVICE |
|---|---|---|
| alg / iss | 固定 HS256 / `campus-m2` | 同左；alg 由服务端白名单约束 |
| kind | 固定 `USER` | 固定 `SERVICE` |
| sub | M2 用户 ID，正整数十进制字符串 | 注册服务标识：`m1-reservation`、`m2-classroom`、`m3-maintenance` |
| aud | `campus-api` | 对应单一接收方 `campus-m1` / `campus-m2` / `campus-m3` |
| iat / exp / jti | 必填，时间为整数 NumericDate，jti 非空且唯一；有效期最多 900 秒 | 同左，有效期最多 300 秒 |
| roles / permissions | 必填字符串数组，可为空；授权按 permissions 和对象规则 | permissions 必填；不携带/不使用人类 roles 授予服务能力 |
| departmentCode / name | 字段必须出现，值为字符串或 null；name 仅展示 | 不要求；不能充当代理用户身份 |

建议 aud 固定单个字符串而非多 audience 数组；若 M2 要支持数组，需同步快照和公共解析器。校验 `exp > iat`、有效期上限、`iat` 不晚于当前时间加 30 秒、`exp` 未早于当前时间减 30 秒；存在 `nbf` 时也校验。三服务同步时钟。用户禁用/撤权的快照失效窗口最多 15 分钟加 30 秒容差；服务凭据撤销后，已发出的服务 token 也可能继续有效至 5 分钟加容差。

无凭据、签名/必填 claim/iss/kind/aud 不合法、过期均为 401。有效 USER 访问仅 SERVICE 可用的通知入口为 403；合法 SERVICE subject 不在该入口允许调用者中或权限不足为 403。请求头里的 `X-User-Id` 等不能建立身份。

建议用户/工单/申请 ID 限制在正的有符号 BIGINT 范围内，以规范十进制字符串传输。院系代码为稳定代码，`name=null` 不阻止业务；通知中的展示姓名另由发送方业务快照提供。

## 4. 服务调用矩阵及取 token 方案（C10/C11）

### 4.1 调用矩阵

下列权限均为候选登记项，不能当作当前可用权限。M2 根据接收方只签发该行需要的权限，不把人类角色或用户 token 复制到服务 token。

| 调用方 → 接收方 | sub | aud | 候选权限及允许的能力 | 实现职责 |
|---|---|---|---|---|
| M2 → M1 | `m2-classroom` | `campus-m1` | `integration:rooms:read` 教室元数据；`integration:rooms:block` 占用/释放；`integration:rooms:allocations:read` 自己的申请占用核查 | M1 提供；M2 客户端 |
| M2 → M3 | `m2-classroom` | `campus-m3` | `integration:notifications:send`，仅 APPLICATION 模板 | M3 提供；M2 客户端 |
| M1 → M3 | `m1-reservation` | `campus-m3` | `integration:notifications:send`，仅 BOOKING 模板 | M3 提供；M1 客户端 |
| M3 → M1 | `m3-maintenance` | `campus-m1` | `integration:rooms:read` 元数据；`integration:rooms:off-shelf` 下架/恢复；`integration:rooms:maintenance:read` 自己的维修限制核查 | M1 提供；M3 客户端；核查路径需 M1 确认 |
| M3 → M2 | `m3-maintenance` | `campus-m2` | `integration:users:maintenance:read` 维修岗位目录；`integration:users:contacts:read` 批量联系快照 | M2 提供；M3 客户端 |
| M1 → M2（按需） | `m1-reservation` | `campus-m2` | 仅在 M1 确认需要时登记 `integration:users:contacts:read`，用于自身预约提醒收件快照 | 待 M1 声明需要；未确认前不授予 |

M3 自身工单通知调用本地通知应用服务，source 固定为 `m3-maintenance`，不伪造 HTTP 请求或用户 token；复用同一持久化/去重/投递规则，仅允许 WORK_ORDER 模板。

### 4.2 M3 推荐方案：仍由 M2 统一签发

1. 候选新增内网 `POST /auth/service-token`，请求为 `clientId`、`clientSecret`、`audience`；返回统一包装的 `accessToken/tokenType=Bearer/expiresIn=300`。M2 用已登记的服务客户端核验凭据并固定 subject，只从对应 audience 的权限白名单签发；不能自选 subject、roles、任意 permissions 或通配 audience。
2. M1/M3 经内网调用；M2 自己的后台客户端通过内部签发组件遵守同一登记表。M2 实现凭据校验、登记/轮换及签发；各调用方实现缓存与一次刷新。服务凭据不提供给浏览器或用户。
3. 调用方环境变量候选：`SERVICE_AUTH_CLIENT_ID`、`SERVICE_AUTH_CLIENT_SECRET`，取 token 地址由 `M2_BASE_URL` 拼接。M2 的注册凭据由部署侧通过环境/受保护配置注入；不写入仓库、业务响应、日志或审计明细。内网跨主机传输须保护客户端凭据，具体 TLS/网络配置由部署负责人落实。
4. 取 token 接口仅允许服务网络访问；现有 nginx 转发会让 `/api/auth/service-token` 和 `/api/m2/auth/service-token` 都可到达 M2，须同时阻断这两个外部路由及其等价转发，不能仅靠“不放前端按钮”。此变更属于未来部署评审，当前未修改 nginx。
5. 缓存按接收方隔离，到期前 30 秒刷新；401 只失效缓存并重新获取一次，再用相同业务命令 ID 重放；持续 401 或 403 暂停该任务并暴露告警，不无限刷 token。M2 不可用时，在期内缓存可继续使用；无可用 token 时任务留在 outbox，不绕过认证。
6. 服务客户端凭据由部署负责人创建并分别安全交给对应服务；M2 维护 clientId→subject→audience→权限映射。建议支持“当前/下一组”客户端凭据并短暂重叠（最长 10 分钟）完成滚动切换，确认调用方升级后撤销旧值。泄露时立即禁止旧凭据继续取 token；已签发 token 的失效窗口按 §3 说明。
7. JWT 共享签名密钥由三服务部署负责人协调轮换；首版可用统一维护窗口同步替换并要求用户重新登录，不假定具备双密钥/kid 热轮换能力。

**本方案须 M2 确认新增工作量。** 当前不申请实际凭据，也不创建上述接口。若项目组选各服务自行签发，必须明确修订“M2 统一签发”的职责并更新 ADR、验签白名单和测试，再替换本节，不能在实现中临时混用。

## 5. M3 人类权限目录（C07）

所有路径都是 M3 服务内候选路径；网关前缀为 `/api/m3`。默认角色仅是 M2 的种子模板建议，授权判断始终使用权限及对象范围。对其他人的不可见工单统一返回 404，避免泄露存在性。

| 权限编码 | 用途 / 候选接口 | 默认角色模板 | 对象与状态约束 |
|---|---|---|---|
| `maintenance:report` | `POST /work-orders` 故障上报 | STUDENT、APPLICANT、MAINTAINER、ADMIN | 上报人为当前用户；不能替换 reporterId；教室有效性向 M1 查证 |
| `maintenance:read:self` | `GET /work-orders`、`GET /work-orders/{id}` | 同上 | 只读本人上报记录 |
| `maintenance:read:assigned` | 同上，查询被派工单 | MAINTAINER | 只读当前分配给本人的工单 |
| `maintenance:read:all` | 同上，管理查询 | ADMIN | 首版全校管理范围；不自动拥有派单/维修/验收权 |
| `maintenance:dispatch` | `GET /maintenance/assignees`、`POST /work-orders/{id}/assignment` | ADMIN | 只对可派单状态操作；提交时向 M2 实时复核目标资格；候选列表不给邮箱 |
| `maintenance:work` | `POST /work-orders/{id}/start`、`POST /work-orders/{id}/completion` | MAINTAINER | 仅当前被派人；状态前置条件和并发版本必须匹配 |
| `maintenance:accept` | `POST /work-orders/{id}/acceptance`，通过/驳回 | ADMIN | 仅待验收；建议验收人不得为本单实际维修人，驳回维持维修限制 |
| `maintenance:evaluate` | `POST /work-orders/{id}/evaluation` | STUDENT、APPLICANT、MAINTAINER、ADMIN | 仅原报修人；验收通过后一次评价；不能评价他人工单 |
| `notification:read` | `GET /admin/notifications`、`GET /admin/notifications/{id}` | ADMIN | 仅 M3 受控运维查询；邮箱脱敏，不暴露原始参数/邮件正文 |
| `notification:retry` | `POST /admin/notifications/{id}/retry` | ADMIN | 原事件/原收件快照下重试指定失败任务；不重发已 SENT 的任务；必须审计 |
| `maintenance:audit:read` | `GET /admin/audit-logs` | ADMIN | 仅查询 campus_m3 的安全审计记录，不聚合读取其他服务数据库 |

工单若同时可由本人、被派人或管理员查询，任一读取权限满足且命中对应对象范围即可。写权限逐动作判断；ADMIN 角色不自动得到 `maintenance:work`，即使另外授予，也不能绕过被派人约束或验收分离规则。首版报修不限用户院系、维修管理全校范围是 M3 提案，若项目组采用院系隔离，应在实现前补 scope 字段与规则。

## 6. M3 需要 M2 提供的最小用户目录（C09/B07）

下列均为 M3→M2 的受限 SERVICE API 候选，不开放通用用户管理或密码相关字段。

| 场景与候选接口 | 最小输入/输出 | 新鲜度及失败策略 |
|---|---|---|
| `GET /integration/users/maintenance-candidates?capability=WORK&cursor=…&limit=20` | capability 只接受 WORK/DISPATCH/ACCEPT 三个枚举，由 M2 分别映射到 `maintenance:work/dispatch/accept`；仅返回当前启用且有对应有效权限的用户。data 为 items（userId、displayName、departmentCode）、nextCursor（末页为 null）；limit 1～100。按 userId 稳定排序，不返回 email、密码或完整角色目录。 | WORK 用于派单列表；DISPATCH/ACCEPT 用于 M3 升级/验收待办通知。名单可用于展示，不能作为提交时资格保证。M2 按当前库状态筛选。 |
| `GET /integration/users/maintenance-candidates/{userId}?capability=WORK` | 返回仍有效候选的 userId、displayName、departmentCode；不存在/禁用/无资格统一 404。 | 每次派单/改派落库前实时复核，超时/不可用则本次派单失败且不改原状态；不使用缓存放行。不声称跨服务核验与派单事务原子，核验后撤权仍可能有竞态，已发用户 token 仍受 C05 窗口约束。 |
| `POST /integration/users/contact-snapshots` | 输入 `userIds`（1～100 个规范 ID）；输出每个 ID 的 userId、displayName、departmentCode、status（ACTIVE/DISABLED/NOT_FOUND）、email（可 null）；email 仅 ACTIVE 时可用。不提供任意搜索/邮箱导出。 | M3 为自己工单事件在生成通知前取当前快照并持久化；目录暂不可用则先保留本地通知准备任务，恢复后生成一次固定收件快照。缺邮箱/停用者记录未能入队的原因并暴露管理待办。 |

人员目录两条路径要求 `integration:users:maintenance:read`；联系快照要求 `integration:users:contacts:read`。M2 对调用 subject 做白名单、限量和访问审计；M3 仅为当前业务关联用户查快照，不把服务权限转授给浏览器。

M3 的 `GET /maintenance/assignees` 只供持 `maintenance:dispatch` 的用户，后台固定查询 capability=WORK，不允许前端任意透传其他服务路径或权限过滤。首版不要求“所有历史工单显示最新姓名”：使用历史姓名快照并保留稳定 userId。M2→M3 通知由 M2 自己取联系资料并固定收件人，M3 不在线改写邮箱。

## 7. 统一通知契约、去重和失败边界（B01/B04/B05）

### 7.1 请求与成功响应候选

入口：`POST /integration/notifications`。HTTP 调用只接受 §4 指定的 M1/M2 服务身份；producer 从已验签 subject 取得，请求体不允许覆盖 source/operator。M3 本地事件只能通过可信应用服务进入同一流程。

| 字段 | 候选约束 |
|---|---|
| eventId | 必填 ASCII 字符串，1～128；允许字母、数字、冒号、下划线、短横线、点；业务事件及分批编号组成稳定 ID，重试不更换 |
| businessType / businessId | 必填；APPLICATION/BOOKING/WORK_ORDER；businessId 为规范十进制字符串。M2 的 applicationId 映射到 businessId，不在顶层另保留 applicationId |
| templateCode | 必填，白名单；与 callerSubject、businessType 绑定。M2 不能调用 BOOKING/WORK_ORDER 模板 |
| occurredAt | 必填，带时区偏移的 ISO 8601 时间，精度最多毫秒；规范化为 UTC 毫秒。正文显示使用 Asia/Shanghai；重试保留原业务发生时间 |
| recipients | 1～100 项，每项仅 userId、email；不支持抄送/任意显示名。邮箱为 ASCII addr-spec，不含显示名/CRLF；去外围空白，仅域名小写，保留本地部分大小写，不合并点号或加号别名。地址最长 254 字符 |
| parameters | 仅模板列出的 string→string 键值；不接受嵌套对象/null/未知键。最多 20 项，键最长 40、值最长 500 字符，拒绝 CR/LF 等控制字符；文本不作为 HTML 渲染 |

请求体上限建议 256 KiB；未知顶层字段整批拒绝，避免“applicationId 被忽略但调用方以为有效”。同 userId 同规范化邮箱的重复项折叠；同 userId 多邮箱整批 400；不同 userId 同规范化邮箱只生成一个投递任务，保留关联 userId，不将其他收件人地址写入邮件。

示例为测试数据，不表示联调日期或真实用户：

```json
{
  "eventId": "m2:application:1001:approved:v1:batch:0001",
  "businessType": "APPLICATION",
  "businessId": "1001",
  "templateCode": "APPLICATION_APPROVED",
  "occurredAt": "2026-11-03T16:00:00+08:00",
  "recipients": [{"userId": "2001", "email": "student@example.test"}],
  "parameters": {
    "applicantName": "测试申请人",
    "roomName": "测试教室 A101",
    "startAt": "2026-11-10T09:00:00+08:00",
    "endAt": "2026-11-10T11:00:00+08:00"
  }
}
```

新请求同事务提交通知记录与逐地址投递任务后，返回 HTTP 202：

```json
{"code":0,"message":"ok","data":{"eventId":"m2:application:1001:approved:v1:batch:0001","status":"ACCEPTED"}}
```

相同 key 与载荷重复提交返回 HTTP 200，data.status=`ALREADY_ACCEPTED`，回显同一 eventId。两者只表示 M3 已持久化接收，均不表示 SMTP 已接受、收件箱已收到或用户已读。

### 7.2 接收幂等、任务恢复与保留

- 唯一键 `(callerSubject,eventId)` 与所有任务创建在一个数据库事务内完成；并发重复依赖真实唯一约束，不能仅先查后插。事务回滚不返回 ACCEPTED；若响应丢失，发送方重放同一请求即可。
- 摘要包括规范化后全部请求字段；参数/对象键按字典序，收件用户按数值 userId、再按规范化邮箱的字典序排序，相同项折叠，邮箱及 occurredAt 规则见 §7.1；parameters 中的文本（包括 startAt/endAt 字符串）保留原值。以固定 UTF-8 JSON 序列化规则计算 SHA-256，快照中补充跨语言摘要样例后冻结。不同收件数组顺序、occurredAt 同一瞬时的不同 offset 不制造载荷冲突；改变收件人、模板、参数文本或业务发生时间则返回 40931。调用方须冻结 parameters 中时间字段的表示，不能在重试时更换其文本格式。
- 每次请求都先做身份/subject 归属校验；重放匹配已接受载荷时沿用接收时模板版本，不因模板以后更新而拒绝或重新发信。新事件按当时白名单校验并固定渲染模板版本；重试不使用会变化的模板覆盖旧正文。
- 通知接收持久化后由调度器领取任务；每次只向一个地址投递，使用唯一 `(notificationId,normalizedEmail)` 任务及数据库租约。进程重启后恢复待处理、重试等待及租约过期任务；不只放内存队列。
- 任务候选状态：PENDING、SENDING、RETRY_WAIT、SENT、FAILED_PERMANENT。SENT 仅指 SMTP 已接受该消息；结果丢失或发送成功后落库失败会留下重复发送窗口。稳定 Message-ID 可辅助追踪，不能保证邮件服务器去重或严格只发一次。
- 首版不自动清理事件去重键与载荷摘要，直到项目停用；终结满 30 天可清理邮件正文、参数和原始地址，保留最小事件/去重/结果事实。未完成任务不能按此清理。清理后相同重放仍返回 ALREADY_ACCEPTED，不因正文已清理重新创建投递；项目停用/删除策略由项目组登记。

### 7.3 HTTP 错误和交接重试

错误码均为 M3 建议预留，沿用当前五位数字规则，需三组确认无冲突后入快照；不直接改 common 枚举。错误 message 使用安全说明，不回显收件地址、凭据或原始载荷。

| HTTP / code | 含义 | M2/M1 调用方处理 |
|---|---|---|
| 400 / 40031 | 字段、邮箱、模板参数或未知字段非法 | 整批未接受；隔离任务供修复，不盲重试 |
| 401 / 40100 | 凭据无效、过期或身份 claim 不合法 | 按 §4 刷新一次；仍失败则暂停并告警 |
| 403 / 40300 | 合法身份没有调用/模板权限 | 暂停并告警；不改用用户 token |
| 409 / 40931 | 相同 callerSubject/eventId 的载荷不同 | 不覆盖旧请求；隔离并核对业务事件，不能随机换 ID 掩盖冲突 |
| 413 / 41331 | 请求体超过约定上限 | 修复分批策略后人工核对，不原样重试 |
| 429 / 42931 | 接收能力暂受限 | 返回 Retry-After 秒数；发送方按其等待并复用原事件 |
| 500 / 50000、503 / 50331、其他 5xx 或网络超时 | 接收失败或结果未知 | 用同一 eventId/载荷重试，不推断“未落库”；下次可能得到 ALREADY_ACCEPTED |

建议连接超时 2 秒、读取超时 5 秒；交接失败按 1/2/4…秒指数退避，上限 300 秒并加小幅随机抖动，429 优先遵守 Retry-After；连续 8 次失败暴露管理待办并低频继续。400/403/409/413 修复前不自动重试；401 规则见上。业务状态不回滚。若 M2 因数据错误需更正已拒绝载荷，只能在确认未接受、保留修订记录后受控修正；已接受事件不可变。

### 7.4 M3 邮件重试、部分失败与运维查询

SMTP 暂时错误/网络不确定结果按逐收件人任务重试（候选 30 秒指数退避，上限 30 分钟，首次失败起最多自动尝试 24 小时）；明确永久拒绝转 FAILED_PERMANENT；持续临时错误超过窗口也转该状态并记录 `RETRY_EXHAUSTED` 原因，可由管理员重试。错误原因保存安全分类，不保存 SMTP 凭据、整段响应或邮件正文。SMTP 整体认证错误属于配置故障，暂停发送并告警，不把所有地址判为不存在；恢复后继续原任务。

聚合状态建议 QUEUED（尚未发送）、SENDING（尚有发送/重试任务）、SENT（全部地址 SMTP 接受）、PARTIAL_FAILED（全部终结且部分成功）、FAILED（全部终结且全部失败）。M2 收到 ACCEPTED 后不依赖聚合状态推进审批，不因单个地址失败重新创建业务事件。

§5 的管理 API 至少返回事件 ID、业务类型/编号、投递状态/数量、重试次数、下次尝试时间、安全错误分类及脱敏邮箱。重试接口只操作原事件选定的失败任务，记录操作者与原因，不触碰 SENT 任务。管理入口与 HTTP 通知接收入口使用不同权限；不默认提供给 M2 业务 UI 的回调或查询接口。失败事件须在管理查询和结构化日志中可见；后者只含内部事件标识、计数及错误分类，不打印邮件/参数/地址。

## 8. 收件人、分批与模板（B02/B03）

### 8.1 收件人和异常处理

M2 在业务事件产生时按有效用户、当前权限及院系计算名单并保存快照。待办候选排除规则不能依赖“只有一个审批人”或用户名。申请人虽可能不能审批，仍保留自己的状态通知；同一用户在同一业务事件只通知一次。

超过 100 人时先去重，按数值 userId 稳定排序并切成固定批次；eventId 使用业务事件 ID 加批次，例如 `m2:application:1001:submitted:v1:batch:0001`。分批后的收件人、参数和 occurredAt 随 outbox 一起持久化；重试不重新查名单/邮箱、重排批次。多批可以先后被接受，不承诺跨批原子接收，M2 单独追踪每批交接状态。

缺邮箱、格式错误或停用用户由 M2 单独记“未能入队”的安全原因，合法用户正常分批；不能把无效地址整批发给 M3。没有合法收件人则不发空请求，保留通知异常记录；没有有效审批人还必须作为 M2 业务配置异常暴露，不能靠发邮件替代可审批性判断。M3 若收到无效收件数据，整批 400，不静默漏发部分用户。

### 8.2 M2 模板与参数表

所有 APPLICATION 模板都从信封取得申请编号，公共必需参数为 `applicantName`、`roomName`、`startAt`、`endAt`；时间为带偏移 ISO 8601 字符串，startAt < endAt。名称最长 100 字符；reason 最长 500 字符，来自 M2 明确选择的安全业务文本，不传原始异常、密码、token 或其他预约人资料。表中之外不允许附加参数；未来新增字段须版本评审。

| templateCode | 发送事实与候选收件人 | 附加必需参数 / 固定措辞规则 |
|---|---|---|
| APPLICATION_SUBMITTED | 已进入 PENDING_L1；申请人 + 同院系有效一级审批人，待办候选排除申请人 | `stage=L1`；仅描述申请待一级审批，不写“你一定可审批” |
| APPROVAL_NEXT_STAGE | 一级通过并进入 PENDING_L2；申请人 + 有效二级审批人，待办候选排除申请人和已处理一级的人 | `stage=L2`；不描述为最终审批成功 |
| APPLICATION_APPROVED | M1 确认占用后，M2 已成为 APPROVED；仅申请人 | 无；禁止在 CONFIRMING 时发送 |
| APPLICATION_REJECTED | 合法审批驳回；仅申请人 | `stage=L1/L2`、`reason`；无驳回意见时 M2 提供固定安全文本“未填写驳回意见” |
| APPLICATION_EXPIRED | 待审批/确认中到期；仅申请人 | `stage=PENDING_L1/PENDING_L2/CONFIRMING`、`releaseState=NONE_REQUIRED/PENDING/RELEASED`；PENDING 必须写“超时，释放处理中”，不能称已释放 |
| APPLICATION_CANCELLED | 申请人主动撤销待审批单；首版仅申请人，不另通知原待办人 | `stage=PENDING_L1/PENDING_L2`；M2 仍负责立即从待办查询移除该申请 |
| APPLICATION_CONFLICT | M1 明确资源冲突且 M2 已进入 CONFLICT；仅申请人 | `reasonCode=RESOURCE_CONFLICT/RESOURCE_UNAVAILABLE`；固定安全解释，不暴露他人的预约/工单信息 |

EXPIRED 中 NONE_REQUIRED 仅用于没有可能生效的占用命令，RELEASED 仅用于已获权威释放确认；结果不明使用 PENDING。M2 确认分支事实，M3 仅按参数渲染，不自行判断审批或 M1 占用状态。

模板由 M3 维护版本和文本，M2 审核业务准确性；无前端地址时只发纯文本、业务编号和时间，不硬编码页面 URL。未来链接由部署侧受控的前端基础地址和服务端路由模板产生，不能直接渲染请求传来的任意链接。

### 8.3 保留 M1/M3 统一服务能力

统一入口不限定 APPLICATION。以下列出首版候选目录，尚待相应业务组确认触发事实/参数，未冻结的模板不启用。不同模板只接受本行列出的参数和可信 source。

| source / businessType | 候选 templateCode | 收件人由谁确定 | 必需参数候选 |
|---|---|---|---|
| M1 / BOOKING | BOOKING_REMINDER_BEFORE_START、BOOKING_CHECKIN_REMINDER | M1：预约人；分别在开始前 15 分钟、开始后 10 分钟未签到触发 | roomName、seatCode、startAt、endAt |
| M1 / BOOKING | BOOKING_CANCELLED_NO_SHOW | M1：因未签到而实际取消后的预约人 | roomName、seatCode、startAt、endAt |
| M3 / WORK_ORDER | WORK_ORDER_ASSIGNED | M3：当前被派维修人 | roomName、description、assignedAt |
| M3 / WORK_ORDER | WORK_ORDER_ESCALATED | M3：当前维修人 + 当前有派单权限的有效管理用户 | roomName、deadlineAt、escalatedAt |
| M3 / WORK_ORDER | WORK_ORDER_COMPLETED | M3：当前有验收权限的有效管理用户，排除本单实际维修人 | roomName、completedAt、completionSummary |
| M3 / WORK_ORDER | WORK_ORDER_ACCEPTED | M3：原报修人 + 当前维修人 | roomName、acceptedAt |
| M3 / WORK_ORDER | WORK_ORDER_REJECTED | M3：当前维修人 | roomName、rejectedAt、reason |

时间、文本与大小约束沿用 §7；各事件稳定标识、收件快照及模板版本分别持久化。M1 决定提醒触发与取消业务，M3 负责邮件投递；M3 统一服务不会接管 M1 调度或 M2 审批状态机。

## 9. 公共审计建议（B06）

1. **采用显式安全摘要并改造公共切面。** 默认 `detail=null`；只有动作对应的白名单摘要构造器能输出字段，不再序列化原始 `pjp.getArgs()`，不依赖仅按字段名替换密码的黑名单。建议记录 actorKind、actorId、action、resourceType、resourceId、occurredAt、outcome、safeErrorCode、requestId，detail 仅记录业务 ID、动作和必要状态等非敏感字段。现有 AuditRecord/表结构不足的部分先评审 DTO/迁移，不悄悄覆盖 V1。
2. 操作人来自验签后的上下文；用户操作 `USER+userId`，服务调用 `SERVICE+sub`，定时任务 `SYSTEM`。后台命令可另存业务发起人引用，但不把未签名传入的 userId 当作当前人类身份，也不把 service subject 伪装成报修人。HTTP 异步线程若没有已验证身份快照则不能从任意头部补认操作人。
3. 登录/改密方法不进入通用参数序列化。M2 显式记录登录成功/失败、改密成功/失败等安全事件；未认证用户记 ANONYMOUS，不能将其自报用户名当作已确认 userId。只记录受控错误分类及限长关联号，不记录密码、哈希、JWT、Authorization、服务凭据、完整请求体、邮件参数或原始异常消息/堆栈中的业务参数。
4. 通用切面分别记录 SUCCESS/FAILURE，失败时重新抛出原异常；事务方法成功返回不等于提交成功。需要已提交事实的审计在事务 afterCommit 后写入；业务回滚不产生“已派单/已审批通过”成功审计，必要的失败尝试以独立审计事务记录 ROLLED_BACK/FAILURE。当前切面不能直接满足这些语义，须评审切面顺序与事务回调的实现。
5. 三服务分别实现 AuditWriter，写自己的 audit_log。审批记录、工单状态变更历史、通知/写回 outbox 属于业务事务中的强制事实，必须原子保存；通用审计的尽力写入不能代替它们。
6. 通用审计写入失败不改变已完成业务结果，但输出受控结构化告警（动作、资源 ID、关联号、错误分类）并增加可观察失败计数；不继续静默忽略，不打印丢失的原始 payload。具体指标接入按现有运维能力实现，至少能从日志及管理排查中发现丢审计事件。
7. M3 实现公共改造与脱敏测试，M2 至少一名评审人检查登录/改密、SERVICE/USER/SYSTEM 身份及回滚用例；各组维护自己的业务摘要构造器和 Writer。本文不直接更改共享代码。

## 10. M1 协作缺口、配置与实施顺序

### 10.1 维修写回必须与 M1/M2 一起确认的事项

- 保留现有 `POST /integration/rooms/off-shelf` 路径作为讨论基础。当前 `SeatOffShelfRequest` 只有 roomId/workOrderId/action，而文档把 workOrderId 单独称为幂等键；同一工单的 OFF_SHELF 与 RESTORE 载荷不同，不能被简单“工单 ID 去重”吞掉恢复，也不能让迟到的下架覆盖已完成恢复。
- 建议区分“工单限制归属 workOrderId”和“命令去重 commandId”，再增加单调 `desiredVersion`。首次下架与后续恢复使用不同 commandId；恢复保留高版本取消事实，旧命令只能返回当前状态。同 commandId 不同载荷拒绝。是否采用字段扩展或等价协议，需 M1 先评审；本文不改现有 DTO。
- M1 按工单保留维修限制集合；一单恢复只清除该单归属。其他未验收工单、M2 占用、M1 自身预约/资源停用不能被一起清空，新增座位也须受教室维修限制约束。验收驳回/待验收阶段不恢复座位。
- 建议存在历史预约时，先停止新预约，不静默删除已存在的预约；若现实安全要求强制撤销，应共同制定通知、退款/补偿（如适用）、归属写回与状态政策。该项为 A05 的三组议题，不能由 M3 单方确定，也不能声称已完成集成。
- M3 工单事务持久化写回 outbox，网络超时不视为已成功下架/恢复；工单业务状态与 `restrictionSyncStatus` 分开跟踪，未确认时显示同步中/失败可重试。维修开始与“资源已禁止新预约”的生效时点、恢复确认查询路径、错误分类及超时保护策略，须 M1/M3 冻结后实现。去重及高版本恢复事实须覆盖所有重试与业务有效期，首版建议不自动清除。

### 10.2 地址与环境变量建议

| 项目 | 本机开发 | compose 网络 | 状态 |
|---|---|---|---|
| M1_BASE_URL | `http://localhost:8081` | `http://m1:8081` | 新增候选；M2/M3 使用，服务路径不加 `/api/m1` |
| M2_BASE_URL | `http://localhost:8082` | `http://m2:8082` | 新增候选；M1/M3 取 token/目录 |
| M3_BASE_URL | `http://localhost:8083` | `http://m3:8083` | 新增候选；M1/M2 交接通知 |
| JWT_SHARED_SECRET | 环境注入 | 环境注入 | 已有配置；测试/生产去掉开发回退依赖 |
| SERVICE_AUTH_CLIENT_ID / SERVICE_AUTH_CLIENT_SECRET | 安全环境注入 | 安全环境注入 | 新增候选；客户端及 M2 登记/轮换方案待评审 |
| MAIL_HOST / MAIL_PORT | `localhost` / `1025` | `mailpit` / `1025` | 当前已有；本地 UI `http://localhost:8025` |
| MAIL_FROM | `no-reply@campus.example.test` | 同左（测试） | 新增候选；固定受控发件人，调用方不能传 From |

服务间通知内部路径为 `/integration/notifications`，若经网关则为 `/api/m3/integration/notifications`，仍必须通过服务身份鉴权；日常后台优先服务内网。`M*_BASE_URL` 在测试/生产必须显式配置，不能在容器里静默回退到 localhost。

### 10.3 按依赖安排，不代填日期

| 阶段 | 产出与退出条件 | 牵头方 |
|---|---|---|
| P0 设计回复 | 本人审阅本文；三组逐项填写结论、真实负责人及日期；向 M2 索取缺失的草案/ADR，协调编号，确定 C11 和 A05 | M3 发起讨论；三组确认 |
| P1 契约评审 | M2 汇总差异；身份/服务取 token、受限目录、统一通知、维修写回的 ADR 和快照获评审；M3 子集不能替代完整工单 API | 各 API 所属组；跨组评审 |
| P2 公共基础 | M2 公共身份/token/用户目录；M3 安全审计；三组同步升级并验证拒绝路径；部署侧安全配置完成 | M2、M3、部署负责人 |
| P3 各组实现 | M3 通知持久化/模板/重试、工单状态机与写回 outbox；M1 接收写回/限制核查；M2 通知 outbox；迁移从空 MySQL 可重放 | 各模块负责人 |
| P4 联调取证 | §11 用例逐条执行，记录提交/环境/请求/数据库与 MailPit 结果，随后填写实际可用接口、日期和剩余缺口 | M3 与 M1/M2 共验 |

P0/P1 结束只能说明设计已确认；不能据此标记需求“已实现”。本文没有修改需求状态、ADR 状态或正式快照。

## 11. 联调与验收方案（待执行）

下表给出未来接口实现后的可执行场景。**当前未运行以下业务测试，也没有真实联调证据。** 每项记录必须包含实际提交 SHA、环境、执行日期、执行人及脱敏结果，失败项保留。

| 用例 | 操作 | 预期及取证 |
|---|---|---|
| M3-C01 | M2 发合法 USER token 访问 M3 本人工单；改签名/iss/aud、删除必填 claim、令 token 过期；再让 USER/错误服务 subject 调通知入口 | 合法本人读取成功；无效凭据 401；有效身份无权限 403；不能用请求体 reporterId 越权；保存 HTTP 与安全日志 |
| M3-C02 | 普通用户、维修人员、管理员分别查他人工单、更新未分配工单、替他人评价；管理员试图自己维修后自己验收 | 按 §5 对象范围/状态拒绝；不因角色名称绕过；工单状态及业务历史未变化 |
| M3-C03 | 查维修候选后撤销该用户 work 权限/禁用，再派单；另模拟 M2 资格查询超时 | 提交时复核阻止派单且保留原状态；M3 不跨库、不用陈旧列表授权；记录复核后撤权的剩余竞态边界 |
| M3-N01 | 用 §7 示例先提交一次、重放一次，再并发提交相同请求；另重排 recipients/参数键，并仅改变 occurredAt 的 offset 表示同一瞬时 | 首次 202/ACCEPTED，重放 200/ALREADY_ACCEPTED；数据库仅一个事件及每地址一项任务；等价规范化不冲突；parameters 时间文本变更仍按不同载荷处理；MailPit 正常路径每地址一封 |
| M3-N02 | 在 M3 提交接收事务后切断响应，再由调用方 outbox 用原请求重试；同 eventId 另改一个参数或邮箱 | 原请求不新增任务；改载荷 409/40931，旧事件不被覆盖；不同 caller 的事件隔离，模板 source 权限仍生效 |
| M3-N03 | 让 M3 在提交数据库事务前失败，再重启重放；随后接受一单并在发送前重启 M3 | 未提交请求不返回接受且可重放；已接收的任务重启后仍能投递；取证事件、任务行与 MailPit 消息关联 |
| M3-N04 | 一个地址成功，另一个以可控 SMTP 测试服务返回临时拒绝/永久拒绝；恢复临时故障；再让 SMTP 成功后模拟任务状态保存失败 | 逐地址重试，正常已 SENT 地址不重发；永久失败可见且可人工重试；不确定窗口允许重复，不能据此宣称 exactly-once；M2 业务结果保留。MailPit 仅用于收件验证，错误注入用可控 SMTP 服务 |
| M3-N05 | 发 101 人单批、空列表、非法邮箱、未知模板、USER token；再由 M2 预处理缺邮箱用户并拆两批；模拟 429/5xx | 非法数据整批拒绝、无部分任务；合法拆批独立交接；429 按 Retry-After，5xx/超时同 ID 重试；无效地址异常有记录 |
| M3-N06 | 依次触发七种 APPLICATION 模板；CONFIRMING 时试图发送成功通知；到期释放未确认时查看文本 | M2 只在权威事实成立后生成对应事件；释放中不写已释放，驳回/冲突文本不泄露其他人信息；MailPit 中无任意 HTML/链接/凭据 |
| M3-A01 | 登录、改密、失败请求、USER/SERVICE/SYSTEM 操作分别植入可识别测试密码/token/正文；模拟业务事务回滚和 AuditWriter 失败 | 检查三服务审计及应用日志无测试敏感值；主体正确；回滚无“已提交”成功记录；业务历史事务一致；审计失败有安全告警，不静默消失 |
| M3-I01 | 同教室两工单分别下架，先验收一单再验收另一单；验收驳回；恢复先到、旧下架迟到；并发 M1/M2 预约 | 单张恢复不解除另一单/其他来源限制；驳回不恢复；旧命令不复活；M1 原子裁决及旧预约政策符合最终 A05，取证工单/outbox/M1 来源记录 |
| M3-I02 | M3→M1 写回成功但响应丢失、M1 不可用、服务 token 过期/M2 取 token 不可用 | 同一命令安全重试，outbox 重启不丢失；未确认不显示同步成功；服务鉴权不降级、受控刷新，恢复后收敛 |

实现阶段使用 Maven wrapper、真实 MySQL/Testcontainers；MailPit 验证正常邮件内容，错误 SMTP 服务验证故障分类。对去重、对象授权、回滚与脱敏各选一个关键分支故意破坏实现，确认对应测试变红。运行命令与结果随实现 PR 补入，不将本设计文档的格式检查写成业务验收通过。

## 12. 需要各方作出的决策与回填

- 本人/M3：审阅拟回复立场、首版全校报修/管理范围、验收分离、通知批次/保留默认值；补真实接口与评审负责人，不代填个人承诺。
- M2：确认 C03 同步升级、C09 三项受限目录能力、C11 统一服务取 token 的职责与可行排期；提供输入中引用但当前仓库缺失的 ADR/快照；确认七种模板、收件规则、业务错误分类映射及新增权限登记。
- M1：确认教室查询的权限/字段；与 M3 确认下架/恢复命令去重、乱序、多工单、限制核查、维修生效时点；与 M2 共同决定 A05 历史预约及维修冲突政策。
- 项目组/部署负责人：确认人数与公共层 ADR-003、跨组评审人员、院系代码维护、内部服务网络、凭据注入/轮换、共享组件发布顺序和真实联调日期。前端 G06、生产发布 G08 不因本文关闭。

本次交付只准备本地文档与输入归档，不执行接口实现、数据库迁移、通知发送、对外联系、提交或推送。用户审阅后可将本文逐项转成正式回复；相关方确认与契约评审记录齐备后再进入实现。
