# ADR-001：Spring Boot 采用 3.5.16 成熟线（而非 4.1.x）

- 状态：已接受（2026-10-18）
- 决策人：项目组（用户发起）

## 背景

初始脚手架为 Spring Boot 4.1.1（2025-11 发布的新大版本）。MyBatis-Plus 在 SB4 线存在自动配置失效的已知问题（baomidou/mybatis-plus#7009）；SB4 生态（springdoc 等）适配仍在收敛期。分析正本见 `docs/技术栈可行性报告.md`（决策点 D1）。

## 决策

锁定 Spring Boot **3.5.16**（3.5.x 最终 OSS 版本，2026-06-25 发布）+ `mybatis-plus-spring-boot3-starter` 3.5.16 + springdoc 2.8.16。完整版本矩阵见 `docs/技术选型报告.md`。

## 理由

1. 规避 SB4 + MyBatis-Plus 兼容风险（可行性报告 R1 直接解除）
2. 3.x 生态与 AI 语料最成熟，匹配"必须用 AI 助手开发"的课程要求
3. 3.5.16 是 3.5.x 收官版：学期内无破坏性变更，版本冻结即稳定

## 后果与已知权衡

- 3.5.x OSS 补丁已停发（2026-06-30 止）；课程项目接受。企业支持至 2032，资料长期可查
- 课程结束后如需延续，按官方迁移指南升级 4.x
- SB3 starter 命名与 SB4 不同（`spring-boot-starter-web` 而非 `-webmvc`），已在根/服务 pom 落实
