---
name: gitai-metrics
description: "git-ai-enterprise 指标定义表与数字格式化规范。新增/修改/展示任何计算指标（采纳率、AI 占比、效率、产出分）、在页面或图表显示数值、写 tooltip 数字时必读。Triggers: 采纳率、acceptance rate、AI 占比、ai_ratio、效率、efficiency、产出、output score、指标精度、数字格式化、fmt-num、fmt_num_compact、大数缩写、万/亿/K/M/B。"
---

# Metrics & Number Formatting (MUST Follow)

## Number Formatting

> 所有数值显示必须使用科学计数法优化，避免长数字影响 UI 布局。

**前端格式化（页面元素）：**
- 添加 `class="fmt-num"` 到包含数值的 DOM 元素
- `layout.html` 中的 `formatLargeNumbers()` 函数自动处理：
  - 中文环境：≥10,000 → "万"，≥1亿 → "亿"
  - 英文环境：≥10,000 → "K/M/B"
  - 1,000-9,999：千位分隔符
- Chart.js 图表使用 `fmtTok()` 函数（axis ticks / tooltips）

**后端格式化（tooltip / 属性值）：**
- 使用 `fmt_num_compact(n: i64) -> String`（定义于 `api/admin.rs`）
- 适用于 `title`、`data-*` 等属性中的数值
- 输出格式：≥10,000 → "12.3K"，≥1M → "1.2M"，≥1B → "1.2B"

**禁止行为：**
- NEVER 在模板中直接显示未格式化的大数值（如 `{{ total_commits }}` 不带 `fmt-num`）
- NEVER 重复实现数字格式化逻辑（复用 `fmt-num` 或 `fmt_num_compact`）
- NEVER 在 tooltip 中使用原始数值（必须调用 `fmt_num_compact` 预格式化）

## Metrics System

> 所有计算指标的命名、精度、公式必须跨页面/模块保持一致。新增指标前先查此表。

**公用计算函数：**
- `calc_acceptance_rate(accepted, generated)` — 定义于 `api/admin.rs`，所有采纳率计算 MUST 使用此函数（或同等公式）

**指标定义与精度规范：**

| 指标 ID | 中文名 | English | 公式 | 精度 | 备注 |
|---------|--------|---------|------|------|------|
| `ai_ratio` | AI 占比 | AI Ratio | `(AI + Mixed) / (Human + AI + Mixed) × 100` | 整数 | 仅衡量代码归属比例 |
| `acceptance_rate` | 采纳率 | Acceptance Rate | `AI_Accepted / Total_AI_Generated × 100` | 1 位小数 | 衡量 AI 生成代码被保留的比例 |
| `daily_acceptance` | 每日采纳率 | Daily Acceptance | 同 `acceptance_rate`，按天聚合 | 1 位小数 | 趋势图数据点 |
| `acceptance_pct` | 采纳率(工具维度) | Tool Acceptance | 同 `acceptance_rate`，按工具/模型分组 | 1 位小数 | 工具对比 |
| `efficiency` | 效率 | Efficiency | `Total_AI_Generated / AI_Accepted` | 1 位小数 | 越低越好，显示为 `Nx` |
| `avg_ai_per_commit` | 人均 AI/提交 | Avg AI/Commit | `AI_Additions / Commits` | 1 位小数 | — |
| `output` | 产出 | Output | 复合指标 (committed lines + active days + AI accepted) | 整数 (0-100) | 团队/用户排名用 |

**命名约束（DRY i18n）：**
- 采纳率统一使用 i18n key 含 `acceptance` — NEVER 使用 `utilization`、`adoption`（变量/字段可不同但标签必须一致）
- 产出统一使用 i18n key 含 `output` — NEVER 使用 `code_output`、`代码产出`
- 变量命名：`acceptance_rate`（总体）、`acceptance_pct`（分组小计）、`daily_acceptance`（时序）— NEVER 使用 `ai_pct`、`ai_adoption` 表示采纳率

**精度规则（绝对约束）：**
- 采纳率类 (acceptance) → 1 位小数 `(x * 10.0).round() / 10.0`
- 占比类 (ratio) → 整数 `.round()`
- 效率类 (efficiency) → 1 位小数 `(x * 10.0).round() / 10.0`
- 评分类 (score 0-100) → 整数或 1 位小数（视上下文）
- 模板显示格式：1 位小数用 `{:.1}`，整数用 `{:.0}` — 同一指标跨页面 MUST 精度相同
