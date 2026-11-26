---
name: gitai-daily-dev
description: 在 git-ai 仓库把日常研发请求落到具体模块：依据项目知识和当前实现定位缺陷、迭代功能、复核提交或任务卡、整理技术文档。适用于需要联动代码、验证和项目文档的工作；单独做 SQL 调优、视觉设计或 MR 审查时优先用对应专项技能。
---

# Git AI 日常开发

先分清用户要的是**查明原因、给方案，还是动手修复**。例如“按方案核对完成度”产出差距和证据；“补齐未完成项”才进入实现。历史提示词、日志和知识文章是线索，不是今天的待办或操作授权。

## 按交付物选入口

| 用户在问什么 | 在 git-ai 怎么做 | 交付什么 |
|---|---|---|
| 为什么报错、慢、没有回复？ | 固定时间窗、环境、版本和受影响入口；把一个失败样本沿调用链和同条件成功样本对照。先区分现存缺陷、旧版本、外部故障、证据不足。 | 根因及反证；要求修复时保留修前失败、修后通过的最小行为回归。 |
| 新功能、页面或配置如何落地？ | 从用户可见行为向下追到 handler、权限、配置归属和存储；先找同类实现，再改最短链路。涉及 CLI/Server 契约复用 `crates/shared`，运行时设置复用 `server_settings`。 | 实现、针对成功与拒绝路径的测试，以及变化的契约。 |
| 审查改动或一段提交 | `git status --short --branch` 区分并行 WIP、暂存和已提交；待推范围用实际 upstream 的 `@{u}..HEAD`，无 upstream 不猜；时间窗固定两端，从较早核心提交开始。只审查不默认改；要求修复才改已证实的问题。 | 按严重性列位置、影响、依据和处置；大范围审查保留已审游标，分类不等于审完。专业评审见 `.claude/skills/gitai-code-review/SKILL.md`。 |
| 评估可行性、拆任务或按卡续做 | 评估先对比当前能力、缺口和复用点。拆卡借用 `.claude/skills/gitai-task-decomposition/SKILL.md` 的结构；把模板里的 Cargo 示例换成 `task --list` 中实际覆盖该行为的目标，无目标则标验证缺口。续做时核对总纲、依赖、HEAD 和 WIP，再选可独立验证的高优先级卡。 | 按请求交付方案、任务卡或实现；矩阵用“任务 ID → 验收条件 → 证据 → 状态”，共享文件串行。 |
| 整理技术文档、手册、修复记录 | 从 `docs/technical/index.md` 找模块正文；按当前源码原位修订。核实修复记录是否仍影响用户，再决定保留、合并或归档，不按文档年龄判断。 | 一份有效正文、正常的链接和可追溯的归档依据。对外手册写用户能做什么，不把路线图写成已交付。 |

## 选对证据

- **项目知识空间**：用户要求结合项目经验时，从当前空间或已确认的仓库绑定取得**知识空间项目 UUID**；它不等于同名部署项目的 ID。复用已登录的 CLI，例如 `git-ai knowledge search '分页' --project "$knowledge_project_id" --limit 5 --json`。只发脱敏的主题词；记下命中来源与适用范围，再用当前源码或回归验证。空结果、降级或无权限如实记录，可转用模块正文和历史修复记录；不去掉项目过滤，也不改用 SQL 读取受 ACL 保护的知识正文。
- **本地实现与设计**：入口是 `docs/technical/document-map.md` 和对应模块的 `00-overview.md`。文档语义检索用可用的 zvec-grep，精确路径、错误串用 `rg`；调用关系和编辑前影响面用 GitNexus。图不可用时按 `AGENTS.md` 降级并说明；HIGH/CRITICAL 在编辑前提示，UNKNOWN 不能当作无调用者。文档中的行号可能漂移，以符号和当前调用点为准。
- **数据库、日志、缓存**：需要时可直接复用当前项目环境变量（如 `DATABASE_URL`）和已有认证客户端做**有界只读**查询，不要求用户粘贴连接串。先确认项目/环境，限制时间、字段、行数和超时；PostgreSQL 使用只读事务，日志从 `.claude/skills/es-log-query/SKILL.md` 进入。Redis 运行时连接配置以项目 `server_settings` 契约为准，勿因旧示例另增 env。不要打印环境、在命令参数或产物中展开口令、复制原始个人数据，或把测试指向共享库。连接失败不换用其他项目凭据；迁移、改配置、重放、发布不属于读取。

## 验证与回写

用 `task --list` 选择与改动对应的 Taskfile 目标，不直接调用 `cargo build/test`。SQL、migration、索引先读 `.claude/skills/gitai-db-performance/SKILL.md`；Admin/Web 先读 `.claude/skills/gitai-design-system/SKILL.md`；指标口径用 `.claude/skills/gitai-metrics/SKILL.md`。复用既有权限 extractor、EN/ZH 文案和组件，不另造一套规范。

改了调用链、交互或关键参数，同步模块正文、概述与 `docs/technical/index.md`；改 schema 还要更新 `docs/technical/03-server-data/02-database-schema.md`。普通文案不机械改索引。过程证据进 `output/` 或 `docs/specs/execute/`；重大缺陷优先更新 `docs/fixes/` 中已有记录。归档保留原失败、替代入口和仍未关闭项，文档结构验证用 `task test:technical-docs`。

收尾写清**变了什么、怎么验证、还缺哪层证据**。本地回归、构建制品、部署版本和真实用户回执分别记账；没有设备或生产回执就保留待验收。保护其他人的 WIP，不擅自建分支，不代推或部署。

需要可直接改写的提示词、对照样本或交接格式时，读 [场景示例](references/scenarios.md)。文中仓库路径均从 git-ai 根目录解析。
