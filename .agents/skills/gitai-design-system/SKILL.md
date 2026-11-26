---
name: gitai-design-system
description: "git-ai-enterprise Admin/Web UI 的完整前端规范（Helix 设计系统 + 交互标准）——设计令牌、配色、排版、间距、圆角、组件外观（card/gtable/chip/hx-btn/统计块/头像/开关）、页面骨架、明暗双主题机制，以及自定义弹窗/ESC 键盘栈、fast-tooltip 系统。新建或修改 crates/server/templates 下任何页面/组件、写 HTML 结构或 class、选颜色/间距/圆角、处理暗色模式、新增弹窗（modal/dialog）或 tooltip 帮助图标、想让产出与既有 42 个页面视觉与交互一致时必读。Triggers: 新建页面、新增组件、admin UI、页面样式、Helix、设计规范、设计令牌、design token、配色、颜色、暗色模式、dark mode、dark: 变体、暗色重映射、透明度变体、漏白、helix.css 版本、theme、card、gtable、表格样式、chip、状态徽标、圆角一致、hx-btn、按钮样式、统计卡、stat tile、page-header、页面骨架、layout.html extends、Tailwind class 选择、弹窗、modal、dialog、ESC 关闭、tooltip、帮助图标、fast-tooltip、htmx afterSettle、gitAiAlert、gitAiConfirm。数字格式/指标见 gitai-metrics。"
---

# git-ai-enterprise 设计系统（Helix）

新建或修改 admin/web 页面与组件时，照此规范做，产出就能和既有页面浑然一体。真源是 `crates/server/static/admin/helix.css`（设计令牌 + Helix 组件类 + 暗色重映射层）与 `layout.html`（页面骨架 + 页头样式）。

## 设计理念

**开发者 / 终端美学**：克制的钴蓝强调色（`--accent`：`#2f68da` / `#497bdf`）与墨纸对比主按钮（`.hx-btn-primary` 使用 `--ink` / `--surface`），mono 字体（JetBrains Mono）用于标签、数字和终端质感元素，方形小圆角，克制的阴影，蓝图式角标与扫光等细节。整体安静、信息密集、像一个精致的开发工具面板——不是通用 SaaS 后台的圆润明快风。

理解这一点能帮你在没有明确规则时做对选择：偏克制而非花哨，用等宽数字而非比例字，用极淡的令牌色底而非高饱和色块。

## 两条最容易踩的红线（先记这两条）

1. **暗色 `[data-theme="dark"]` 是默认主题**，不是可选皮肤。任何自定义样式都必须在明暗两态成立。最省事的做法是**只用 CSS 令牌**（值随主题自动切换），不写死 hex。
2. **indigo / violet / purple 全家族在明暗两态都被强制收敛为强调色 `--accent`（钴蓝），与语义成功绿 `--ok` 分离**。既有模板里的 `text-indigo-600` 链接、`text-violet-600` 数字，渲染出来是 **`--accent`**（不是紫色）。本设计系统没有紫色按钮/链接——别指望紫色显示为紫色；语义绿用 `--ok`（或 `emerald/green`），信息蓝用 `--info`，语法青用 `--syn-cyan`。

## 完整红线清单

- **颜色只用令牌或被重映射覆盖的 Tailwind 家族**。写死 hex、或用未覆盖家族（`pink/teal/fuchsia/zinc/lime/neutral/stone`）→ 暗色下突兀、脱离调色板。
- **中性色走 `slate-*` / `gray-*`**（暗色层已重映射它们）。
- **语义色对号入座**：成功=`--ok`（`emerald/green`）、警告=`--warn`（`amber/yellow`）、危险=`--bad`（`rose/red`）、信息=`--info`（`blue/sky`）——用这些家族，暗色层才能接住。强调色统一走 `--accent`，别自造相近色值。
- **优先用 Helix 组件类**（`.card` `.gtable` `.chip` `.hx-btn` `.field` `.hx-stat`…），它们令牌驱动、零成本双主题。别用 Tailwind 手搓等价外观。
- **禁用 `dark:` 变体**：`tailwind.config` 未设 `darkMode` → `dark:` 跟随**操作系统**的 `prefers-color-scheme`，而非应用的 `[data-theme]`。深色系统 + 强制亮色主题时 `dark:text-white` 会变成**白字白底**。改用令牌，或在 helix.css 加 `[data-theme="dark"]` 规则。
- **状态徽标一律 `.chip`**（可带 `.dot`）。禁自造 pill 徽标（`rounded-full` + 比例字体）——与同页既有 `.chip` 并存会出现两种徽标语言。
- **等宽一律 `var(--mono)`**。禁写 `SF Mono` / `Menlo` / `Consolas` / `ui-monospace` 字体栈——那会把 JetBrains Mono 换掉，与全站 mono 元素割裂。
- **圆角只用 `--radius`(8) / `--radius-sm`(6) / `--radius-lg`(12)**。禁 `rounded-2xl`(16px) 等刻度外值；卡片用 `.card`，弹窗面板用 12px（与全局 `#gitAiConfirmDialog` 一致）。
- **页头用 `.page-header-sticky` + `.page-title`**。禁自定标题字号/字重（如 `text-2xl font-bold`），禁手搓 sticky 容器——会带出未重映射的 `bg-slate-50/95` 白条与错位的 gutter。
- **浮动层（下拉/浮层/tooltip）用令牌起步**：`--raised` / `--line-strong` / `--ink` / `--app-2` / `--shadow-md`。禁从 `#fff` 起步——这是最常漏暗色的地方。
- **改了 `helix.css` 必须 bump `?v=N`**：6 个 shell + 2 处断言，否则修复到不了客户端（`/static` 走启发式缓存）。
- **数字用等宽**：对齐的数字加 `tabular-nums`（或 `.stat-num`/`.tnum`），大数值套 `<span class="fmt-num">`（缩写见 `gitai-metrics`）。
- **别复制主题初始化脚本**：`partials/theme_init.html` 是唯一真源。
- **页面继承 layout**：每个页面 `{% extends "layout.html" %}`（公开页用 `share_layout.html`），别自造 `<html>` 骨架。
- **新可见文案进 i18n**：所有字符串加进 `i18n.rs` 的 EN + ZH（`define_i18n!` 编译期宏，禁运行时 i18n）。

## 决策路由（要做 X → 用 Y → 详见 Z）

| 你要做 | 用什么 | 详见 |
|---|---|---|
| 一个新页面 | `{% extends "layout.html" %}` + `.page-header-sticky` 骨架 | `references/page-skeletons.md` |
| 列表 / 数据表 | `.card.overflow-hidden` > `.overflow-x-auto` > `table.gtable` | page-skeletons.md 骨架 1 |
| 概览 / KPI | `.card.card-hover.hx-stat` 统计块 grid | page-skeletons.md 骨架 2 |
| 按钮 | `.hx-btn` + `-primary/-secondary/-warn/-danger`（尺寸 `-sm/-field/-lg/-icon`） | `references/components.md` |
| 分段 tab 切换 | `.hx-seg-ctrl.hx-seg-page` + `.hx-seg-item.active`（禁 card+hx-btn） | `references/components.md` |
| 状态 / 类型徽标 | `.chip` + `-accent/-info/-warn/-bad` | components.md |
| 卡片容器 | `.card`（可点加 `.card-hover`） | components.md |
| 输入 / 下拉 / 多行 / 开关 / 复选 | `.field`（select/textarea 同基类，弹层搜索加 `.field-sm`） / `.hx-filter-trigger` / `.switch` / `.hx-cb` | components.md |
| 筛选栏 | `.card` 里的 GET 表单 + `.field` / `.hx-filter-trigger` | page-skeletons.md 片段 |
| 分页 | `{% include "partials/pagination.html" %}` | page-skeletons.md 片段 |
| flash 提示 | `bg-emerald-50` / `bg-rose-50` 卡片 | page-skeletons.md 片段 |
| 选颜色 / 处理暗色 | CSS 令牌 + Tailwind 家族映射规则 | `references/color-and-theming.md` |
| 弹窗 / modal / ESC | 接入全局 `window.__gitAiEscStack`，禁原生 alert/confirm | `references/dialog-and-tooltip.md` |
| tooltip 帮助图标 | `&#9432;` + icon-only 触发（`title` 只放图标 span） | `references/dialog-and-tooltip.md` |
| 侧栏加新入口 | 导航项模板 + 权限/i18n 同步义务 | page-skeletons.md 末节 |
| 弹窗面板圆角 | 12px（`--radius-lg`），与全局 `gitAiConfirmDialog` 一致 | `references/color-and-theming.md` |
| 浮动层 / 下拉 / 菜单 | 令牌 `--raised` + `--line-strong` + `--shadow-md` | `references/dark-theme-remap.md` §五 |
| 暗色下漏出浅色底 | 补 helix.css §10 重映射（含 `hover:` / `group-hover:` 前缀） | `references/dark-theme-remap.md` §一·二 |
| 改了 `helix.css` | 同步 bump `helix.css?v=N`（6 shell + 2 断言） | `references/dark-theme-remap.md` §六 |

## 设计令牌速查（最常用的十来个）

颜色一律 `var(--token)`，不写死 hex。完整双值表见 `references/color-and-theming.md`。

```
底：   --app（页面底） --app-2（次级底/表头） --surface（卡片面） --raised（浮层面）
线：   --line（常规） --line-soft（弱） --line-strong（强/描边）
字：   --ink（主） --muted（次） --faint（更弱） --faintest（占位）
强调： --accent（钴蓝 #2f68da/#497bdf） --accent-2（hover 档） --accent-soft（极淡底） --accent-line（描边）
语义： --ok（绿 #10a36f/#2fc58a） --warn（琥珀） --bad（红） --info（蓝），各带 -soft
圆角： --radius(8) --radius-sm(6) --radius-lg(12)   字体：--mono（JetBrains Mono）
```

## 最小页面骨架（列表页，可直接抄）

```html
{% extends "layout.html" %}
{% block title %}{{ t.xxx_title }}{% endblock %}
{% block content %}
<div class="page-header-sticky">
  <div class="flex flex-col sm:flex-row sm:items-end sm:justify-between gap-4">
    <div class="min-w-0">
      <h1 class="page-title">{{ t.xxx_title }}</h1>
      <p class="page-subtitle" title="{{ t.xxx_desc }}">{{ t.xxx_desc }}</p>
    </div>
    <div class="flex items-center gap-2 flex-shrink-0">
      <button class="hx-btn hx-btn-primary">{{ t.action_new }}</button>
    </div>
  </div>
</div>

<div class="card overflow-hidden">
  <div class="overflow-x-auto">
    <table class="gtable w-full min-w-[640px]">
      <thead class="bg-slate-50/80"><tr>
        <th class="px-3 py-3 text-left text-xs font-semibold text-slate-500 uppercase tracking-wider whitespace-nowrap">{{ t.col_name }}</th>
      </tr></thead>
      <tbody>
        {% for r in rows %}
        <tr class="hover:bg-slate-50/50 transition-colors"><td class="px-3 py-3 text-sm">{{ r.name }}</td></tr>
        {% endfor %}
        {% if rows.is_empty() %}
        <tr><td colspan="1" class="px-6 py-12 text-center text-sm text-slate-400 italic">{{ t.no_data }}</td></tr>
        {% endif %}
      </tbody>
    </table>
  </div>
</div>

{% include "partials/pagination.html" %}
{% endblock %}
```

`.page-header-sticky` / `.page-title` / `.page-subtitle` 定义在 `layout.html` 内联 `<style>`（不在 helix.css）。内容容器 `#hxWrap` 与钉住后的页头共享 `--admin-page-max` / `--admin-page-gutter` 宽度契约；需要让页头背景、底边和正文卡片边界整体对齐时，在页头增加 `.page-header-contained`，不要在页面模板重复写 `max-w-*` 或响应式 padding。`<body>` 带 `hx-boost="true"`——外链要 `hx-boost="false"`。

## 校验产出

改完页面后，肉眼过一遍这几条：
- 令牌/覆盖家族用对了吗？没有写死 hex、没有未覆盖颜色家族。
- 切到暗色（顶栏主题控件）看一眼——底/字/线/描边都协调，没有刺眼的白块或黑字。
- 数字对齐（`tabular-nums`/`fmt-num`）、mono 标签大写、圆角一致。
- 新文案 EN + ZH 都加了。
- 复用了 Helix 组件类，而不是手搓。
- 新弹窗接了全局 ESC 栈、没用原生 alert/confirm；新 tooltip 是 icon-only 触发（见 `references/dialog-and-tooltip.md`）。

**可机械核对的四条**（漏一条就会在暗色或 CI 上翻车）：

- **新增了 Tailwind 颜色类？** 跑 `references/dark-theme-remap.md` §二 的自查脚本，输出为空才收工（只筛浅色底/渐变；饱和色与深遮罩不算缺陷）。
- **写了 `dark:` 变体？** 全部删掉——它跟随操作系统而非应用主题。
- **改了 `helix.css`？** bump `helix.css?v=N`（6 个 shell + 2 处断言），否则修复到不了客户端。
- **动了页头？** 同步 `crates/server/tests/fixtures/mobile_page_matrix.json` 的 `page_header_sticky_elements` 计数。

## 相关 skill / 文档（不重复，按需跳转）

- **暗色重映射层 / 漏白自查 / `dark:` 禁用 / helix.css 版本契约** → 本 skill `references/dark-theme-remap.md`
- **弹窗 / modal / ESC / tooltip 帮助图标** → 本 skill `references/dialog-and-tooltip.md`（原 `gitai-frontend-standards` 已并入此处）
- **数字格式化 / 指标定义（采纳率、AI 占比、fmt-num）** → `gitai-metrics` skill
- **用户展示单元（头像 + 名字链接 + 部门）** → `docs/development/user-display-standards.md`
- **页面 JS 初始化（htmx 导航、幂等、null 检查）** → `docs/development/frontend/initialization.md`
- **`gitAiAlert` / `gitAiConfirm` / `data-confirm`（禁原生 alert/confirm）** → `docs/development/frontend/dialog.md`
- **handler / 模板 / 权限 / migration 框架约束** → 项目 `CLAUDE.md`
