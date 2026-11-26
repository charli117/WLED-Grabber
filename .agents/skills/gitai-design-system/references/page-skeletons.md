# 页面骨架（可直接照抄）

每个 admin 页面都 `{% extends "layout.html" %}`，只覆盖 `title` + `content`（`head` 可选注入页面专属 CSS/JS）。骨架靠各页复制粘贴保持一致——`.page-header-sticky`、统计块、筛选卡都**没有**抽成 partial，所以这份骨架就是"真源"。

范本文件：`repos.html`（最干净的列表页）、`users.html`/`teams.html`/`dashboard.html`（带筛选+统计）。

## layout 提供的一切

`layout.html` 已经渲染：侧边栏（`#sidebar`，靠 `active_page` 高亮）、顶栏（命令面板 ⌘K + 语言/主题分段控件）、tmux 风状态栏、`#hxWrap`。`#hxWrap` 与钉住后的页头共同使用 `--admin-page-max` / `--admin-page-gutter`，页面模板不要重复声明内容最大宽度或左右 padding；页头表面也要和正文内容边界对齐时使用 `.page-header-sticky.page-header-contained`。侧栏/顶栏/状态栏都带 `hx-preserve`，htmx 局部导航不重绘。`<body>` 带 `hx-boost="true"`——**外链要显式 `hx-boost="false"`**。

`{% block %}` 只有 4 个：`title`（默认 `t.badge_admin`）、`head`（可选）、`content`（主体）、`default_page_size`（可选，默认 20，分页 JS 用）。

Handler 传给模板的标准字段（handler 侧约定，见 CLAUDE.md）：`t`、`lang`、`active_page`、`user_email`、`user_initial`、`user_id`、`user_role`、`nav_visible`、`flash_message`、`flash_error`；分页页额外带 `pg`（`Pagination`）。

---

## 骨架 1：列表页（最常用）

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
      <a class="hx-btn hx-btn-ghost btn-sm">{{ t.action_export }}</a>
      <button class="hx-btn hx-btn-primary">{{ t.action_new }}</button>
    </div>
  </div>
</div>

<div class="card overflow-hidden">
  <div class="overflow-x-auto">
    <table class="gtable w-full min-w-[640px]">
      <thead class="bg-slate-50/80"><tr>
        <th class="px-3 py-3 text-left text-xs font-semibold text-slate-500 uppercase tracking-wider whitespace-nowrap">{{ t.col_name }}</th>
        <th class="px-2 py-3 text-right text-xs font-semibold text-slate-500 uppercase tracking-wider whitespace-nowrap">{{ t.col_count }}</th>
      </tr></thead>
      <tbody>
        {% for r in rows %}
        <tr class="hover:bg-slate-50/50 transition-colors">
          <td class="px-3 py-3 text-sm"><a href="…" class="text-sm font-medium text-indigo-600 hover:text-indigo-800 hover:underline">{{ r.name }}</a></td>
          <td class="px-2 py-3 text-sm text-slate-700 font-medium text-right tabular-nums"><span class="fmt-num">{{ r.count }}</span></td>
        </tr>
        {% endfor %}
        {% if rows.is_empty() %}
        <tr><td colspan="2" class="px-6 py-12 text-center text-sm text-slate-400 italic">{{ t.no_data }}</td></tr>
        {% endif %}
      </tbody>
    </table>
  </div>
</div>

{% include "partials/pagination.html" %}
{% endblock %}
```

## 骨架 2：概览/仪表盘（统计块 + 内容）

在标题区之后放一排统计块，再放图表/表格卡片：

```html
{% block content %}
<div class="page-header-sticky">
  <div class="flex flex-col sm:flex-row sm:items-end sm:justify-between gap-4">
    <div class="min-w-0">
      <h1 class="page-title">{{ t.dash_title }}</h1>
      <p class="page-subtitle">{{ t.dash_desc }}</p>
    </div>
  </div>
</div>

<div class="grid grid-cols-1 gap-4 sm:gap-6 sm:grid-cols-2 lg:grid-cols-3 mb-8 sm:mb-10">
  <div class="card card-hover hx-stat p-4 sm:p-6 flex items-start justify-between group">
    <div>
      <dt class="text-sm font-medium text-slate-500 truncate">{{ t.dash_total }}</dt>
      <dd class="mt-2 text-3xl font-bold text-slate-900 tracking-tight fmt-num">{{ total }}</dd>
    </div>
    <div class="p-3 rounded-xl bg-indigo-50 text-indigo-600 group-hover:scale-110 transition-all duration-300">
      <svg class="w-6 h-6" fill="none" viewBox="0 0 24 24" stroke="currentColor" stroke-width="2"><path d="…"/></svg>
    </div>
  </div>
  <!-- 重复统计块… -->
</div>

<div class="card p-4 sm:p-6"><!-- 图表 / 明细表 --></div>
{% endblock %}
```

## 片段：筛选卡（放标题区之后、表格之前）

一个包在 `.card` 里的 GET 表单：

```html
<div class="card mb-4 px-4 sm:px-5 py-3.5">
  <form method="get" action="/admin/xxx" class="flex flex-col gap-2">
    <div class="flex w-full min-w-0 flex-wrap items-end gap-x-2 gap-y-3">
      <div>
        <label class="block text-xs font-semibold text-slate-500 uppercase tracking-wider mb-1">{{ t.label_search }}</label>
        <input type="text" name="q" value="{{ search_query }}" class="field w-full" placeholder="…" autocomplete="off">
      </div>
      <div>
        <label class="block text-xs font-semibold text-slate-500 uppercase tracking-wider mb-1">{{ t.label_role }}</label>
        <select name="role" class="field w-full">
          <option value="">{{ t.filter_all }}</option>
          <option value="admin" {% if filter_role == "admin" %}selected{% endif %}>{{ t.role_admin }}</option>
        </select>
      </div>
      <button class="hx-btn hx-btn-primary hx-btn-field">{{ t.action_filter }}</button>
      {% if !search_query.is_empty() %}
      <a href="/admin/xxx" class="hx-btn hx-btn-ghost btn-sm">{{ t.action_reset }}</a>
      {% endif %}
    </div>
  </form>
</div>
```

## 片段：flash 消息（放 content 顶部、标题区之后）

尚未抽成 partial，复制此段（`flash_message`/`flash_error` 是 `String`，空串即无消息，用 `is_empty()` 判断）：

```html
{% if !flash_message.is_empty() %}
<div class="mb-4 p-3 bg-emerald-50 border border-emerald-100 rounded-xl flex items-start gap-2">
  <svg class="w-4 h-4 text-emerald-500 mt-0.5 flex-shrink-0" fill="none" viewBox="0 0 24 24" stroke="currentColor"><path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M9 12l2 2 4-4m6 2a9 9 0 11-18 0 9 9 0 0118 0z"/></svg>
  <p class="text-sm font-medium text-emerald-800">{{ flash_message }}</p>
</div>
{% endif %}
{% if !flash_error.is_empty() %}
<div class="mb-4 p-3 bg-rose-50 border border-rose-100 rounded-xl flex items-start gap-2">
  <svg class="w-4 h-4 text-rose-500 mt-0.5 flex-shrink-0" fill="none" viewBox="0 0 24 24" stroke="currentColor"><path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M12 8v4m0 4h.01M21 12a9 9 0 11-18 0 9 9 0 0118 0z"/></svg>
  <p class="text-sm font-medium text-rose-800">{{ flash_error }}</p>
</div>
{% endif %}
```
flash 走 URL query（`?success=…&error=…`），不用 session（见 CLAUDE.md handler 规范）。

## 片段：分页

表格之后一行即可，宏会在总数不足一页时自动隐藏：

```html
{% include "partials/pagination.html" %}
```
需要直接调宏时：`{% import "macros/pagination.html" as m %}{% call m::pagination(pg, t) %}`。上下文需有 `pg`（`Pagination`，来自 `api/pagination.rs`）与 `t`。

## 骨架 3：公开分享页（`share_layout.html`）

对外只读页用精简布局（只有 Tailwind + helix.css，无侧栏/htmx/Chart.js）：

```html
{% extends "share_layout.html" %}
{% block title %}{{ title }}{% endblock %}
{% block content %}
<article class="card p-6 sm:p-8"><!-- 内容 --></article>
{% endblock %}
```
`share_layout` 顶部有一条 banner（编辑态绿/只读态琥珀），主区 `max-w-4xl mx-auto px-4 py-8`，底部自带 `.local-dt` 本地时间脚本。

---

## 新建"导航模块页"的额外义务

如果新页面是侧边栏里的一个新入口（而非现有页的子页），除了骨架，还必须按 CLAUDE.md 的「Module/Sub-module Changes and Role Permissions Sync」完成：

1. 在 `layout.html` 侧栏加导航项（`active_page` 判激活，见下），必要时包 `{% if nav_visible.xxx %}`。
2. `role_permissions` 配置（migration 初始 JSON + `server_settings`）加模块 ID。
3. `services/role_permissions.rs` 子模块常量更新。
4. `docs/enterprise/05-auth-admin.md` 页面/权限矩阵更新。
5. handler 里 `role_permissions::can_access_module(...).await`，无权返回 `StatusCode::FORBIDDEN`。
6. 所有用户可见文案加进 `i18n.rs` 的 EN + ZH（`define_i18n!` 宏，禁运行时 i18n）。

侧栏导航项范本（激活/非激活各控制外层底色 + 内层 SVG 两处）：

```html
<a href="/admin/xxx"
  class="nav-link group flex items-center gap-3 px-3 py-2.5 text-sm font-medium rounded-lg transition-all duration-200
  {% if active_page == "xxx" %}bg-primary-600/10 text-primary-400 border border-primary-500/20 shadow-sm
  {% else %}text-slate-400 hover:bg-slate-800 hover:text-white{% endif %}">
  <svg class="nav-icon w-5 h-5 flex-shrink-0 transition-colors
    {% if active_page == "xxx" %}text-primary-400{% else %}text-slate-500 group-hover:text-slate-300{% endif %}"
    fill="none" viewBox="0 0 24 24" stroke="currentColor" stroke-width="2"><path d="…"/></svg>
  <span class="nav-label">{{ t.nav_xxx }}</span>
</a>
```
