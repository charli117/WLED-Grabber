# 组件目录（Helix 组件类）

全部定义在 `crates/server/static/admin/helix.css`。这些类是令牌驱动的，用了就自动适配明暗双主题。优先复用它们，而不是用 Tailwind 手搓等价外观。

括号内为 helix.css 行号锚点（行号会漂移，以类名为准）。

## 目录
- [按钮 hx-btn](#按钮)
- [Chip 标签](#chip-标签)
- [卡片 card](#卡片)
- [表格 gtable](#表格)
- [表单控件 field / switch / checkbox](#表单控件)
- [统计块 hx-stat](#统计块)
- [排版：mono-label / stat-num](#排版)
- [头像 hx-avatar](#头像)
- [数据可视化：meter / spark](#数据可视化零件)
- [筛选下拉 hx-popup / hx-filter-trigger](#筛选下拉)
- [导航胶囊 kn-pill](#导航胶囊)
- [反馈：toast / live-dot / skeleton / page-loader](#反馈零件)
- [键盘 kbd](#键盘提示)

---

## 按钮
基类 `.hx-btn` 管宽高/字号/圆角/焦点/禁用。再叠**一个变体** + **可选尺寸**。禁止再用 Tailwind `px-4 py-2 bg-indigo-600` 手搓等价按钮。

### 变体（按功能）

| 功能 | 类 | 场景 |
|---|---|---|
| 主操作 | `.hx-btn-primary` | 保存 / 应用 / 新建 / 确认 / 分享 |
| 次操作 | `.hx-btn-secondary`（`.hx-btn-ghost` 同义别名） | 取消 / 重置 / 导出 / 编辑 / 关闭 |
| 谨慎 | `.hx-btn-warn` | 归档 / 合并 / 再提取 |
| 破坏 | `.hx-btn-danger` | 删除 / 吊销 |

### 尺寸

| 类 | 高度 | 场景 |
|---|---|---|
| （默认） | 36px | 页头 CTA、弹窗页脚 |
| `.hx-btn-field` | 38px | 筛选栏，对齐 `.field` |
| `.hx-btn-sm` / `.btn-sm` | 30px | 表格行内动作 |
| `.hx-btn-lg` | 42px | 登录等强调表单 |
| `.hx-btn-icon` | 正方形 | 只放图标 |
| `.hx-btn-block` | 宽 100% | 登录 / 全宽 |

```html
<button class="hx-btn hx-btn-primary">保存</button>
<button class="hx-btn hx-btn-secondary">取消</button>
<button class="hx-btn hx-btn-primary hx-btn-field">筛选</button>
<a class="hx-btn hx-btn-secondary hx-btn-sm">导出</a>
<button class="hx-btn hx-btn-warn hx-btn-sm">归档</button>
<button class="hx-btn hx-btn-danger hx-btn-sm">删除</button>
<button class="hx-btn hx-btn-secondary hx-btn-icon hx-btn-sm" title="编辑"><svg class="w-4 h-4">…</svg></button>
<button class="hx-btn hx-btn-primary hx-btn-lg hx-btn-block">登录</button>
```
- `disabled` 自动降透明度 + 禁指针；`:focus-visible` 自带 `--ring` 双环。
- 只放图标时加 `.hx-btn-icon`，内层 `<svg class="w-4 h-4">`。

## Chip 标签
`.chip`（22px 高、mono 字）+ 语义变体，用于类型/状态/比率徽标。

```html
<span class="chip">其他</span>                    <!-- 中性灰 -->
<span class="chip chip-accent">67%</span>          <!-- 绿（=chip-ok） -->
<span class="chip chip-info">企业</span>            <!-- 蓝 -->
<span class="chip chip-warn">待处理</span>          <!-- 琥珀 -->
<span class="chip chip-bad">已停用</span>           <!-- 红 -->
<span class="chip chip-ok"><span class="dot"></span> 在线</span> <!-- 带状态点 -->
```

## 卡片
`.card` 是所有容器的基础面（`--surface` 底 + `--line` 描边 + `--radius` 圆角）。

```html
<div class="card p-4 sm:p-6">…</div>                       <!-- 普通卡片 -->
<div class="card card-hover p-6">…</div>                    <!-- 可点/hover 有 accent 扫光 + 上浮 -->
<div class="card overflow-hidden"><table class="gtable">…</table></div> <!-- 裹表格，overflow-hidden 裁圆角 -->
<div class="card tick p-6">…</div>                          <!-- 四角有蓝图式角标 -->
```

## 表格
`.gtable` 自带：mono 大写表头、行 hover 高亮、hover 时首列 inset accent 强调条、末行去底线、表头 sticky。外面套 `.card.overflow-hidden` > `.overflow-x-auto`。

```html
<div class="card overflow-hidden">
  <div class="overflow-x-auto">
    <table class="gtable w-full min-w-[640px]">
      <thead class="bg-slate-50/80"><tr>
        <th class="px-3 py-3 text-left text-xs font-semibold text-slate-500 uppercase tracking-wider whitespace-nowrap">名称</th>
        <th class="px-2 py-3 text-right text-xs font-semibold text-slate-500 uppercase tracking-wider whitespace-nowrap sortable" data-sort="numeric">提交</th>
      </tr></thead>
      <tbody>
        {% for r in rows %}
        <tr class="hover:bg-slate-50/50 transition-colors">
          <td class="px-3 py-3 text-sm">
            <a href="…" class="text-sm font-medium text-indigo-600 hover:text-indigo-800 hover:underline">{{ r.name }}</a>
          </td>
          <td class="px-2 py-3 text-sm text-slate-700 font-medium text-right tabular-nums"><span class="fmt-num">{{ r.commits }}</span></td>
        </tr>
        {% endfor %}
        {% if rows.is_empty() %}
        <tr><td colspan="2" class="px-6 py-12 text-center text-sm text-slate-400 italic">{{ t.no_data }}</td></tr>
        {% endif %}
      </tbody>
    </table>
  </div>
</div>
```
约定：
- 数字列 `text-right tabular-nums` + 内层 `<span class="fmt-num">`（大数缩写由 helix.js 处理，见 `gitai-metrics` skill）。
- 可排序表：`<table class="gtable table-sortable">` + 表头 `.sortable` + `data-sort="numeric|date"`；紧凑表加 `.table-compact`。
- 时间用 `<time class="local-dt" datetime="{{ iso }}">{{ iso }}</time>`（本地时区转换脚本已在 layout）。
- 空态统一 `colspan=N` + `px-6 py-12 text-center text-sm text-slate-400 italic`。
- 主链接沿用 `text-indigo-600 hover:text-indigo-800`（实际渲染为绿，见 color-and-theming）。

## 表单控件
基类 `.field` 管高度/字号/圆角/描边/焦点。`<input>` / `<select>` / `<textarea>` / 自定义筛选触发器都叠这一层，禁止再用 Tailwind `rounded-lg border border-slate-200 px-3 py-2` 手搓等价外观。布局类（`w-full` / `flex-1` / `w-20` / `pl-10`）留在元素上。

```html
<input class="field w-full" placeholder="搜索…" autocomplete="off">
<select class="field w-full">…</select>                          <!-- 自带 chevron，禁 appearance 手搓 -->
<textarea class="field w-full" rows="4"></textarea>              <!-- 自动撑高 + 可纵向拖 -->
<input class="field field-sm w-full" placeholder="在列表中筛选"> <!-- 30px，弹层内搜索 -->
<button type="button" class="field hx-filter-trigger w-full">部门 ▾</button>
<input type="checkbox" class="hx-cb">                            <!-- 令牌驱动复选框 -->
<input type="radio" class="hx-radio">                            <!-- 令牌驱动单选，选中为 accent 实心点 -->
<div class="switch on"></div>                                    <!-- 开关（.on 为开），JS 切换 -->
```

| 类 | 用途 |
|---|---|
| `.field` | 38px 单行输入 / 原生 select / 筛选触发器 |
| `textarea.field` | 多行：取消固定高度，`min-height: 5.5rem` |
| `.field-sm` | 30px 紧凑，弹层内搜索框 |
| `.hx-cb` | 15px 令牌复选框，选中为 accent 实心 + 勾 |
| `.hx-radio` | 18px 令牌单选，选中为 accent 实心 + 内点 |
| `.hx-filter-trigger` | 自定义多选触发器，chrome 与 `.field` 同源；选中加 `.has-selection` |
| `.searchable-select` | 可搜索下拉（JS 把 native select 换成 trigger）；trigger 同样走 `.field` chrome |

暗色下原生 `input/textarea/select` 已被统一改成 `--app-2` 底 + `--ink` 字；`.field` 家族已自带令牌，不必再叠 `bg-white` / `focus:ring-indigo-*`。

## 统计块
仪表盘/概览的 KPI 卡：`.card.card-hover.hx-stat`（`.hx-stat` 会在左上角画一条 accent 短线）。

```html
<div class="grid grid-cols-1 gap-4 sm:gap-6 sm:grid-cols-2 lg:grid-cols-3">
  <div class="card card-hover hx-stat p-4 sm:p-6 flex items-start justify-between group">
    <div>
      <dt class="text-sm font-medium text-slate-500 truncate">
        总提交 <span class="tooltip-icon text-slate-300 cursor-help" title="{{ t.tip_commits }}">&#9432;</span>
      </dt>
      <dd class="mt-2 text-3xl font-bold text-slate-900 tracking-tight fmt-num">{{ total_commits }}</dd>
    </div>
    <div class="p-3 rounded-xl bg-indigo-50 text-indigo-600 group-hover:scale-110 transition-all duration-300">
      <svg class="w-6 h-6" fill="none" viewBox="0 0 24 24" stroke="currentColor" stroke-width="2"><path d="…"/></svg>
    </div>
  </div>
</div>
```
- 大数字 `text-3xl font-bold tracking-tight fmt-num`；标题旁可跟 `&#9432;` tooltip 图标（图标才带 `title`，规范见 `references/dialog-and-tooltip.md`）。
- 图标块 `p-3 rounded-xl` + 语义色底（`bg-indigo-50 text-indigo-600` 等，会收敛为绿）。
- 同排统计卡的图标底色**可差异化**（参考 `dashboard.html` 混用 `bg-indigo-50` / `bg-blue-50` / `bg-emerald-50`）**也可统一**——只要都在受管家族内（见 color-and-theming），暗色都接得住，按信息层级自行取舍即可。
- grid 断点常用 `sm:grid-cols-2 lg:grid-cols-3` 或 `lg:grid-cols-4`。

## 排版
- `.mono-label`：mono、超小、大写、字距拉开的标签（`--faint` 色），配 `.tk`（accent 色的 token 强调）。
- `.stat-num` / `.tnum`：等宽数字（`font-variant-numeric: tabular-nums`），所有对齐的数字都该用。
- `.font-mono` / `.hx-mono`：切到 JetBrains Mono，给终端质感元素用。

## 头像
`.hx-avatar`：24px 方形、mono、`--app-2` 底（由 helix.js 注入首字母/渐变）。用户单元的完整规范（渐变紫头像 + 名字链接 + 部门）见 `docs/development/user-display-standards.md`。

## 数据可视化零件
```html
<div class="meter"><span style="width:67%"></span></div>   <!-- 5px 进度条，accent 填充 -->
<div class="spark"><i style="height:40%"></i><i class="hot" style="height:80%"></i>…</div> <!-- 迷你柱状 -->
```
更复杂的图表用 Chart.js（layout 已加载 `window.__initCharts` / `window.__safeChart` 帮助函数）。

## 筛选下拉
自定义多选筛选：触发按钮 `.field.hx-filter-trigger`（选中时加 `.has-selection`）+ 浮层 `.hx-popup`（含 `.hx-popup-header/-footer/-item`）。弹层内搜索框用 `.field.field-sm`。范本见 `users.html` 的 `users-filter-toolbar`。原生 `<select>` 套 `.field w-full`。

## 分段切换 hx-seg
**禁止** `card` 外包一层再塞 `hx-btn`（双边框）。

| 场景 | 类 | 激活态 |
|---|---|---|
| 顶栏语言/主题 | `.hx-seg-ctrl` + `.hx-seg-item` | 抬起 surface chip |
| **页面 tab**（维度/视图/指标） | 再加 **`.hx-seg-page`** | 强调色 `--accent` 实心（`--on-accent-text` 反色文字） |

```html
<div class="hx-seg-ctrl hx-seg-page" role="group" aria-label="…">
  <a href="…" class="hx-seg-item active">岗位族</a>
  <a href="…" class="hx-seg-item">职位</a>
</div>
```
- 单层轨道描边；项无边框。`.hx-seg-page` 用 `min-height:34px` + 充足横向 padding，中文不会被裁切。与 `.field` / `.hx-btn-field` 同一行时再叠 `.hx-seg-field`（桌面 38px，窄屏 44px）。

## 导航胶囊
`.kn-pill`（+ `.kn-pill-active` / `.kn-pill-inactive`）：知识库风格的 pill 导航（知识空间 toolbar，默认 `min-height: 2.75rem`）。morph 顶栏用 `.knowledge-morph-pill.kn-pill` 压到 `2.125rem`，与 `hx-seg-page` 对齐。项目详情页的 tab 条另有专用 partial `partials/project_subnav.html`（靠 `active_project_tab` 高亮）。

## 反馈零件
- Toast：`#hxToaster` 容器 + `.hx-toast`（helix.js 提供 API）。
- `.live-dot`：脉冲状态点（"live"指示）。
- 骨架屏：`.skeleton` + 尺寸 `.sk-text` / `.sk-h3` / `.sk-block` / `.sk-circle`。
- 全屏加载：`#hx-page-loader`（终端风 dot-grid + 光束，helix.js 控制显隐）。

## 键盘提示
`kbd` / `.hx-kbd`（实体键帽）、`.keyhint`（更淡的行内提示）。命令面板 `⌘K` 触发器 `.search-trigger` 已在 topbar。
