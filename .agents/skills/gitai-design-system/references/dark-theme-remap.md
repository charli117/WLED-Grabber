# 暗色重映射层：契约、陷阱与自查

`helix.css` §10「DARK MODE — remap Tailwind utilities」是本设计系统**最脆弱**的一层：它是**手工维护的允许清单**，不是自动生成。模板里每出现一个此前没用过的 Tailwind 颜色类（尤其带透明度的变体），就可能在暗色下漏出浅色底。

暗色是默认主题 → 这类漏底就是**首屏可见的缺陷**。本文是该层的操作手册。

## 一、透明度变体是独立的类

Tailwind 把 `bg-amber-50` 与 `bg-amber-50/60` 编译成**两个不同的类**。覆盖了前者不等于覆盖后者。

实测（2026-09 治理）：模板使用 293 种颜色类，其中 **30 种浅色底/渐变变体未被覆盖**，散落 34 处、跨 ~20 个模板 —— 全部在暗色下渲染成近白块。

**变体前缀同样要覆盖**：`hover:bg-slate-50/70`、`has-[:checked]:bg-indigo-50/40`、`group-hover:bg-cyan-100` 的类名本身带前缀，普通 `.bg-slate-50\/70` 规则**匹配不到**，必须写完整转义选择器：

```css
[data-theme="dark"] .hover\:bg-slate-50\/70:hover { background-color: var(--app-2) !important; }
[data-theme="dark"] .group:hover .group-hover\:bg-cyan-100 { background-color: rgba(86,182,194,0.15) !important; }
```

渐变停靠点要分别写 `--tw-gradient-from` / `--tw-gradient-to` / `--tw-gradient-stops`（见 helix.css 中 `from-*` / `to-*` / `via-*` 组）。

## 二、自查脚本（新增 Tailwind 颜色类后跑）

```python
import re, pathlib, collections
css = pathlib.Path('crates/server/static/admin/helix.css').read_text()
dark = set()
for m in re.finditer(r'\[data-theme="dark"\]([^{]*)\{', css):
    for c in re.findall(r'\.((?:[A-Za-z0-9_-]|\\.)+)', m.group(1)):
        s = c.replace('\\', '')
        dark.add(s); dark.add(s.split(':')[-1])   # 去掉变体前缀的形式也登记

tok = re.compile(r'class="([^"]*)"')
UT = re.compile(r'^(?:[a-z-]+:)*(?:(?:bg|text|border|ring|divide|from|to|via)-'
                r'(?:slate|gray|indigo|blue|violet|purple|emerald|green|amber|yellow|'
                r'rose|red|cyan|sky|orange|teal|pink|fuchsia|zinc|lime|neutral|stone)-'
                r'\d{2,3}(?:/\d{2})?|white|black)$')
LIGHT = re.compile(r'-(?:50|100|200)(?:/|$)')

usage, where = collections.Counter(), collections.defaultdict(set)
for f in sorted(pathlib.Path('crates/server/templates').rglob('*.html')):
    for m in tok.finditer(f.read_text()):
        for c in m.group(1).split():
            if UT.match(c):
                usage[c] += 1; where[c].add(f.name)

bad = {k: v for k, v in usage.items()
       if k not in dark and k.split(':')[-1] not in dark
       and ('bg-' in k or k.split(':')[-1].startswith(('from-', 'to-', 'via-')))
       and LIGHT.search(k.split(':')[-1])}
for k, v in sorted(bad.items(), key=lambda x: -x[1]):
    print(f"{v:3d}x  {k}  [{len(where[k])}f] {', '.join(sorted(where[k])[:3])}")
```

**输出为空 = 暗色底无漏白。**

**判读**：只筛 `bg-` / `from-` / `to-` / `via-` 的 **50/100/200 浅色**。饱和色（`bg-emerald-500`）与深色遮罩（`bg-slate-900/60`）两态都成立，**不是缺陷** —— 不要"顺手"给它们加重映射。

## 三、陷阱：`.gtable thead th` 的特异性会吃掉 th 上的工具类

`.gtable thead th` 特异性 **(0,1,2)**，Tailwind 的 `.text-xs` / `.uppercase` / `text-slate-500` 是 **(0,1,0)**。

→ `.gtable` 内 `<th>` 上的 `text-xs uppercase tracking-wider text-slate-500` **全部惰性**，表头仍按 `.gtable thead th` 渲染（mono、`.64rem`、`letter-spacing .1em`、uppercase）。

同理 `<thead class="bg-slate-50/80">` 也惰性：`.gtable thead th` 自带不透明 `background: var(--surface)`，压在 `thead` 背景之上。

**含义**：

- 改表头样式要改 `helix.css` 的 `.gtable thead th`，**不要**在 `<th>` 上堆工具类。
- 实测 `<th>` 有 15 种类写法、`<thead>` 有 9 种变体 —— 但它们**渲染结果本就一致**。**不要**当作不一致去"统一清理"，那是零收益 churn（违反外科手术式修改）。
- 需要对齐时用 `.text-right` / `.text-center`：helix.css 为它们写了 (0,2,2) 的更高特异性规则。

## 四、陷阱：禁用 `dark:` 变体

`layout.html` / `share_layout.html` 的 `tailwind.config` **没有设 `darkMode`** → Tailwind 默认 `'media'`，`dark:` 工具类跟随**操作系统的** `prefers-color-scheme`，而非应用的 `[data-theme]`。

两者不同步时就会反向：

| 场景 | 后果 |
|---|---|
| 深色系统 + 用户强制亮色主题 | `dark:` 仍生效 → `dark:text-white` 在浅色页上是**白字白底** |
| 浅色系统 + 应用暗色主题 | `dark:` 不生效（基类多被重映射层接住，影响较小） |

**规则**：不要写 `dark:`。要暗色适配就把基类交给重映射层（`text-slate-900` → `var(--ink)` 等）；要精确控制就在 helix.css 加 `[data-theme="dark"]` 规则。

## 五、陷阱：浮动层必须用令牌

下拉菜单、浮层、tooltip、菜单这类"浮起面"最易漏 —— 常写在页面/布局的 `<style>` 里，作者以 `#fff` 起步、忘了配暗色。

实测案例：`layout.html` 的 `.git-ai-export-menu` 写死 `background:#fff; border:1px solid #e2e8f0` 且**无暗色覆盖** → 3 个知识页的导出浮层在暗色下是白板。

**规则**：浮起面一律

```css
background: var(--raised);      /* 比 --surface 高一档 */
border: 1px solid var(--line-strong);
color: var(--ink);
border-radius: var(--radius);
box-shadow: var(--shadow-md);
/* hover: var(--app-2) */
```

两态自动成立，无需写 `[data-theme="dark"]`。

## 六、工程契约：改 helix.css 内容必须同步两处

helix.css 以 `helix.css?v=N` 加载。通用 `/static` 路由**没有** `Cache-Control`（仅 `/static/fonts` 有 `max-age=31536000, immutable`），浏览器走启发式缓存 → **不 bump 版本号，修复到不了用户**。

1. **bump `?v=N`**：6 个 shell 模板（`layout.html`、`index.html`、`login.html`、`error.html`、`ios_enroll.html`、`share_layout.html`）+ 2 处断言（`crates/server/tests/local_fonts_contract_test.rs`、`tests/__tests__/metrics-trend-layout.test.js`）。
2. **新增/删除页头**：同步 `crates/server/tests/fixtures/mobile_page_matrix.json` 中该模板的 `source_inventory.page_header_sticky_elements` —— `tests/admin_ui_alignment_test.rs` 逐模板做**精确相等**断言。

## 相关

- 令牌双值表与颜色家族映射 → `color-and-theming.md`
- 页面骨架、页头宽度契约 → `page-skeletons.md`
- 弹窗 / tooltip 交互标准 → `dialog-and-tooltip.md`
