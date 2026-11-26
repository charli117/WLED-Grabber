# 弹窗 / 键盘 / Tooltip 交互规范

视觉之外，admin UI 的交互也有统一约定。新增弹窗或 tooltip 时照此做，避免 ESC 处理泄漏、tooltip 触发面错位等回归。

## 自定义弹窗与 ESC 键盘处理

**背景**：项目有 6+ 自定义弹窗（`contributorModal`、`keyModal`、`newProjectModal`、`createModal`、`uploadModal`、`editNoteModal` 等），历史上 ESC 处理分散在 `projects.html`、`index.html`、`knowledge_note_detail.html` 等多个模板各自实现，部分弹窗缺失 ESC 支持。收敛到全局 ESC 栈是为了消除这种碎片化。

### 强制规则

- **MUST** 新增任何自定义弹窗（`role="dialog"` / `aria-modal="true"` / `<dialog>` / overlay modal）时，接入 `layout.html` 中定义的全局 ESC 关闭基础设施 `window.__gitAiEscStack`（如已实现），或遵循以下统一模式：
  ```javascript
  // 打开弹窗时注册
  window.__gitAiEscStack = window.__gitAiEscStack || [];
  window.__gitAiEscStack.push(function() { closeModal(); });

  // layout.html 中的全局 ESC 分发器自动调用栈顶函数
  ```
- **MUST** 在提交/加载期间通过 `enabled` 标志禁用 ESC，防止用户误关（参考 `gitAiConfirm` 实现）
- **MUST** `gitAiAlert()` 和 `gitAiConfirm()` 已内置 ESC 处理，使用这两个函数的弹窗无需额外接入
- **MUST** htmx 导航后清理 ESC 栈——`htmx:afterSettle` 事件中重置 `window.__gitAiEscStack = []`，防止旧处理器泄漏

### NEVER

- **NEVER** 在各模板文件中独立编写 `document.addEventListener('keydown', function(e) { if (e.key === 'Escape') ... })` 模式——应收敛到全局 ESC 栈
- **NEVER** 对同一弹窗注册多个 ESC 处理器
- **NEVER** 在 `initPage()` 中注册 ESC 处理器而不在 `htmx:afterSettle` 中清理（htmx boost 替换 body 后旧处理器会泄漏）
- **NEVER** 用原生 `window.alert()` / `window.confirm()` / `window.prompt()`——用 `gitAiAlert()` / `gitAiConfirm()` / `data-confirm`（见 `docs/development/frontend/dialog.md`）

### 现有弹窗 ESC 覆盖检查清单

| 模板文件 | 弹窗 ID | ESC 状态 |
|---------|---------|---------|
| `layout.html` | `gitAiConfirmDialog` / `gitAiAlertDialog` | ✅ 内置 |
| `projects.html` | `newProjectModal` / `mergeProjectsModal` | ✅ 已实现 |
| `index.html` | `contributorModal` | ✅ 已实现 |
| `knowledge_note_detail.html` | `editNoteModal` | ✅ 已实现 |
| `knowledge_notes.html` | 笔记弹窗 | ✅ 已实现 |
| `users.html` | `createModal` | ✅ 全局 ESC 栈 + 提交锁 |
| `keys.html` | `keyModal` | ✅ 全局 ESC 栈 + 提交锁 |
| `releases.html` | `uploadModal` | ✅ 全局 ESC 栈 + native cancel + 提交锁 |

## Tooltip 约定（Admin UI）

Admin 模板用 `layout.html` 里的 **fast-tooltip** 系统显示自定义浮动 tooltip。避免回归：

1. **图标触发（icon-only）**：`title` 和 `cursor-help` **只放在图标 span 上**，让 tooltip 在悬停图标时才出现。统一 markup：
   ```html
   {{ t.label_text }} <span class="tooltip-icon text-slate-300 cursor-help" title="{{ t.tip_xxx }}">&#9432;</span>
   ```
   中性语境用 `text-slate-300`，或用 `text-indigo-300` / `text-violet-300` 等匹配标签颜色（注意这些紫/靛类经统一层渲染为绿，见 [color-and-theming](color-and-theming.md)）。

2. **统一图标**：指标帮助 tooltip 一律用 `&#9432;`（info 图标）。每个带 tooltip 的指标标签/表头都加上它。

3. **不要**把 `title` 放在父元素（label/th/h3）上——tooltip 必须只在悬停图标 span 时触发。

4. **htmx 兼容**：`#fast-tooltip` 元素会在 `htmx:afterSettle` 时被重建（htmx boost 替换 body innerHTML 会移除它）。不要删掉 htmx 处理器里的 `ensureTooltip()` 调用。

5. **例外**：`.commit-msg-cell` 内的元素用另一套 tooltip 系统，fast-tooltip 会跳过它们。

6. **新 tooltip key**：给新列/标签加帮助图标时，在 `crates/server/src/i18n.rs` 加对应的 `tip_xxx` key（EN + ZH）。

## 参考

- 弹窗技术方案：`docs/development/frontend/dialog.md`
- 页面 JS 初始化模式（htmx 导航、幂等、null 检查）：`docs/development/frontend/initialization.md`
- 用户展示字段标准：`docs/development/user-display-standards.md`
