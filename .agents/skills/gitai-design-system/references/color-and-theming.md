# 配色与主题系统

设计系统的真源是 `crates/server/static/admin/helix.css`（页面通过 `layout.html` 以 `helix.css?v=N` 最后加载，覆盖前面的 Tailwind）。理解这一层是新建页面不踩色彩坑的前提。

## 为什么是"令牌 + Tailwind 重映射"两层

项目有 42+ 个历史模板，早期直接写 Tailwind 颜色类（`bg-white`、`text-slate-600`、`text-indigo-600`）。Helix 重设计没有重写这些 markup，而是：

1. 定义一套 CSS 变量（设计令牌），light 在 `:root`、dark 在 `[data-theme="dark"]`。
2. 用一层作用域样式，把模板已经在用的 Tailwind 工具类**重映射**到这些令牌上。

结果：整套面板在明暗两态都协调，且新页面只要沿用"被覆盖到的" Tailwind 类，就自动获得双主题。跳出这套约定（用没被覆盖的颜色家族、写死 hex）才会出问题。

## 暗色是默认主题

- `theme_init.html`（`partials/`）在首绘前读 `gitai-helix-theme` cookie（localStorage 兜底，`theme_default` 为首访默认 `dark`）设 `data-theme`，避免 FOUC。这是唯一真源，**不要在别处复制这段内联脚本**。
- 写任何自定义样式都必须同时在明暗下成立。用令牌（值随 `[data-theme]` 自动切换）是最省事的做法；用固定 hex 则要自己写 `[data-theme="dark"]` 覆盖。

## 设计令牌速查（light / dark 双值）

颜色一律引用 `var(--token)`，不要写死 hex。

| 类别 | 令牌 | light | dark | 用途 |
|---|---|---|---|---|
| 底 | `--app` / `--app-2` | `#fafafa` / `#f3f3f4` | `#0a0a0b` / `#16161a` | 页面底 / 次级底（表头、输入底） |
| 面 | `--surface` / `--raised` | `#ffffff` | `#111114` | 卡片面 / 浮起面（弹层、toast） |
| 线 | `--line` / `--line-soft` / `--line-strong` | `#ececec` / `#f5f5f5` / `#d8d8d8` | `#1f1f24` / `#16161a` / `#2a2a30` | 常规 / 弱 / 强分隔线与描边 |
| 字 | `--ink` / `--muted` / `--faint` / `--faintest` | `#0e0e10` / `#4a4a52` / `#6b6b75` | `#ededf0` / `#a8a8b0` / `#84848e` | 主 / 次 / 更弱 / 占位 |
| 强调 | `--accent` / `--accent-2` | `#2f68da` / `hsl(220,70%,46%)` | `#497bdf` / `hsl(220,70%,66%)` | 强调钴蓝（链接、焦点环、页面 tab） |
| 强调辅 | `--accent-ink` / `--on-accent-text` / `--accent-soft` / `--accent-line` / `--accent-glow` | — | — | 强调底上的字 / 极淡底 / 描边 / 辉光 |
| 语义 | `--ok` / `--warn` / `--bad` / `--info`（各带 `-soft`） | `#10a36f` / `#c48a0a` / `#d94141` / `#3673c8` | `#2fc58a` / `#e0b151` / `#ec6a6a` / `#5a9cf0` | 成功（绿）/ 警告 / 危险 / 信息 |
| 语法 | `--syn-red/green/amber/blue/cyan/magenta` | — | — | 代码高亮、多类别标签 |
| 阴影 | `--shadow-sm/md/lg` `--ring` | — | — | 卡片浮起 / focus 双环 |
| 圆角 | `--radius`(8px) `--radius-sm`(6px) `--radius-lg`(12px) | — | — | 卡片 / 按钮输入 / 弹层 |
| 侧栏 | `--rail` `--rail-2` `--rail-line` `--rail-ink` `--rail-muted` `--rail-faint` `--rail-active` `--rail-accent` | — | — | 侧边栏始终是暗色轨道 |
| 字体 | `--mono` | JetBrains Mono, ui-monospace, … | — | 标签、数字、终端质感元素 |

## Tailwind 颜色家族 → 令牌的映射规则

新页面若用 Tailwind 颜色类，只能用"被重映射覆盖"的家族，否则暗色下不适配：

| 意图 | 用哪个 Tailwind 家族 | 实际渲染 |
|---|---|---|
| 中性文字/背景/描边 | `slate-*` / `gray-*` | 暗色下重映射到 `--ink/--muted/--app/--line…` |
| 主操作按钮 | `.hx-btn-primary` | 墨纸反色（`--ink` 底 + `--surface` 字），非彩色填充 |
| 强调（链接、AI、高亮） | `indigo-*` / `violet-*` / `purple-*` | **一律收敛为 `--accent` 钴蓝（明暗两态）** |
| 成功 / 正向增量 | `emerald-*` / `green-*` / `primary-*` | → `--ok` 语义绿 |
| 警告 | `amber-*` / `yellow-*` | → `--warn` |
| 危险 / 错误 | `rose-*` / `red-*` | → `--bad` |
| 信息 | `blue-*` / `sky-*` | → `--info` |

### ⚠️ 头号陷阱：indigo/violet/purple 一律收敛到 `--accent`

helix.css 有一整段「Purple-family unification → family accent（ALL THEMES）」把 indigo/violet/purple 全家族（文字/底/描边/ring/阴影/渐变/hover/group-hover/peer-checked 等所有变体）强制映射到 `--accent`（钴蓝），而不是紫色。

所以 `repos.html` 里的 `text-indigo-600` 链接、`text-violet-600` 的 AI 数字，**渲染出来是 `--accent` 强调色，不是紫色**。这是历史 markup 与统一层配合的产物。

对新页面的含义：
- 想要"主强调色"，写 `text-indigo-600 hover:text-indigo-800`（沿用既有模板惯例）**或**直接 `style="color:var(--accent)"` 都行，二者同色。
- **绝不要**期望紫色/靛蓝真的显示为紫色——常规 UI 中没有紫色（仅评分 S 级等数据编码使用 `--syn-magenta`）。
- 想要语义成功绿用 `--ok`（与 `--accent` 独立），想要青色用 `--syn-cyan`。

## 红线

- **只用令牌或被覆盖的 Tailwind 家族**。写死 hex（`style="color:#6366f1"`）或用未覆盖家族（`text-pink-500`、`bg-teal-400`、`text-fuchsia-600`）→ 暗色下突兀、与调色板脱节。
- **别造平行强调色**。强调色走 `--accent`，成功绿走 `--ok`，不要 `text-lime-500` 之类未映射家族。
- **中性色走 slate/gray**，不要 `zinc/neutral/stone`（重映射未覆盖）。
- **语义色对号入座**：成功/警告/危险/信息分别走 accent(emerald)/amber/rose/blue 家族或对应令牌，让暗色层能接住。
- Helix 组件类（`.card` `.chip` `.hx-btn` `.field` `.gtable`…）本身就是令牌驱动的，用它们等于零成本拿到双主题——优先用组件类，而非手搓颜色。
