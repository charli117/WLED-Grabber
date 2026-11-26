---
name: gitai-mr-review
description: "git-ai-enterprise 的 MR/PR 代码审查流程与项目专属检查清单（GitLab gitlab.gz.cvte.cn / wa-ai/git-ai-enterprise）。审查 MR、发布审查评论、复核别人反驳的审查结论时必读。Triggers: 审查 MR、review MR !N、code review、发布审查评论、glab mr note、审查清单。"
---

# MR Review — 流程与项目检查清单

## Step 0：对齐 live HEAD（每次审查的第一步，不可跳过）

审查结论**必须**基于 MR 当前 HEAD 的 diff，禁止使用本地缓存的 diff 快照（如 `output/*.diff`）。

```bash
# 1. 取 MR 当前 head sha
GITLAB_HOST=gitlab.gz.cvte.cn glab api "projects/wa-ai%2Fgit-ai-enterprise/merge_requests/<N>" | jq -r .sha
# 2. 与上次审查所用 sha 比对；不一致则重新拉取
git fetch cvte
git diff <base_sha>..<head_sha>
```

- 每条审查结论标注所对照的 HEAD sha（如「基线对齐 HEAD `463e0f2`」）。
- 被反驳"不属实"时，先核对是「看错了」还是「审了过期快照」——后者要承认流程问题，明确区分于技术误报。
- 发布评论：`GITLAB_HOST=gitlab.gz.cvte.cn glab mr note create <N> --message "$(cat file)"`（已认证身份 heanqi）。

> 教训来源：MR !7 审查用了 33 小时前的快照，3 条结论在 HEAD 已被作者修复，被判"不属实"，损害审查可信度。

## 项目专属检查清单

逐项过一遍，不适用的跳过：

- [ ] **SQL 性能红线** — 新增/修改的查询对照 `gitai-db-performance` skill（OR 跨列 / WHERE 列函数 / format! 内插 / 前缀通配 LIKE / 预查询+OR 回退）；可先跑 `task lint:sql` 拿候选清单
- [ ] **架构约束** — Axum 0.8 / sqlx raw SQL（无 ORM）/ Askama / Tailwind CDN（helix.css 为唯一例外）/ 共享 wire types 进 `crates/shared`
- [ ] **Handler / 模板 / 权限模式** — 对照 CLAUDE.md：Auth extractors、`create_router()` 单一路由注册、模板必备字段、`can_access_module` 权限检查
- [ ] **i18n** — 模板中不得出现硬编码用户可见文案；新 key 必须经 `define_i18n!`（宏结构强制 EN+ZH 成对）
- [ ] **指标一致性** — 新指标或数值展示对照 `gitai-metrics` skill（公式复用 `calc_acceptance_rate`、命名含 acceptance/output、精度跨页面一致、大数用 fmt-num）
- [ ] **前端设计与交互** — 新页面/组件、弹窗/tooltip 对照 `gitai-design-system` skill（设计令牌/组件复用、暗色适配；ESC 栈接入、icon-only tooltip、禁 window.alert/confirm）
- [ ] **migration ↔ 文档同步** — `crates/server/migrations/` 有变更时，`docs/development/database-schema.md` 必须同 MR 更新
- [ ] **role_permissions 四步同步** — 新增/删除面板模块时检查 CLAUDE.md「Module/Sub-module Changes」四步是否齐全
- [ ] **文档同步表** — 按 CLAUDE.md「Documentation Sync」核对 `docs/enterprise/*.md`、`docs/index.md`、roadmap 状态
- [ ] **门禁** — `task lint`（clippy -D warnings）、`task test`、`task format:check` 结果如何；CI 环境陷阱见 memory `gitlab-ci-test-env-pitfalls`

## 上游合并类 MR 附加项

- 对照 `docs/development/code-merge.md` 的冲突解决策略与审查清单
- 归属（attribution）改动核对 memory `attr-sessions-to-prompts-adaptation`（sessions→prompts 适配）
