# ADR-002：前端架构——待定

- 状态：**被覆盖**，见 [ADR-011](ADR-011-frontend.md)。以下保留 D2 原始记录。（2026-10-18 曾按 docs/structure.md 落定 React，同日经用户决策撤销，前端架构回到待定；React 骨架已从 frontend/ 移除）
- 决策人：项目组

## 待决内容

| 事项 | 候选 | 备注 |
|---|---|---|
| 技术栈 | React 18 / Vue 3 / 其他 | 任何能输出静态构建产物到 `frontend/dist` 的方案均与部署层兼容 |
| 责任人 | 待指定 | 6 人分 3 个后端组，前端工作量需单列归属 |

## 已定不变项（与前端选型无关）

- 后端 API 统一经 `/api/m1 | /api/m2 | /api/m3`（nginx 剥离前缀），响应统一 `ApiResponse{code, message, data}`
- 静态托管：nginx 挂载 `frontend/dist`（deploy/nginx/nginx.conf），路由 fallback 已配置（try_files → /index.html）
- 开发代理：选型落定后在 dev server 配置同款前缀代理即可

## 决策后动作清单

1. 新建 ADR 记录选型与理由（覆盖本文件状态）
2. 补齐 `frontend/` 脚手架，构建产物输出 `dist/`
3. AGENTS.md §1 前端行更新；.github/workflows 中恢复前端构建步骤（当前因前端待定已移除）
