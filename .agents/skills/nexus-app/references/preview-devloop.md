# 预览沙箱 dev-loop（preview sandbox）

> 从 SKILL.md §2 提取。预览沙箱的创建/推送/复用/诊断/故障恢复全流程。

## 2. 路径①：预览沙箱 dev-loop（推荐 95% 场景）

适合：联调阶段、把 PR 改动甩给前端/产品 review、Agent 自驱迭代。**支持 Node.js（react/nextjs/vue/svelte/express）、Python、Go 三类项目。**

### 2.0 发布预览：选择策略（复用已有沙箱 or 新建）

发布预览前**必须先决策**：复用已有沙箱（快，秒级生效，且 previewUrl 不变 → 已分享给前端/产品/客户的预览链接持续有效）还是新建沙箱（慢，2–5 min，会生成新链接导致旧分享链接失效）。

> **管道预览阶段（Task Studio pipeline）= control-plane 自动复用优先（13-13 §6.1.3）**：发布管道的 `preview` 阶段由 control-plane 在 `startPreviewOperation` 内自动决策——项目已有活跃沙箱时 **push 更新**（秒级、previewUrl 不变），无活跃沙箱或用户显式 `forceCreate` 时才 `create` 新建。管道 Agent **不自行** `nexus preview list`，只执行 taskInstruction 给定的 create/push 命令。下方决策树与 circuit breaker 适用于**交互式 dev-loop**（Agent 自驱场景）；管道场景的复用决策已下沉到 control-plane，Agent 无需参与。

#### 强制规则

- **MUST** 默认复用最近活跃（`active`）或可恢复（`auto_paused` / `stopped` / `expired`）的沙箱，**不得**在用户未明确要求时新建沙箱——复用沙箱保持 `previewUrl` 不变，已分享的预览链接持续可用，避免链接反复变化造成混淆；新建沙箱会换链接，仅限用户明确要求（`--force-new` / `forceCreate`）或无活跃沙箱时
- **MUST** 对 `preview create` 失败实施 **circuit breaker**：同一轮任务中累计创建失败 **≥ 3 次**后**立即停止**，不再重试
- **MUST** 触发 circuit breaker 后向用户报告：① 每次失败的 stage + error 摘要，② 已尝试次数，③ 建议用户自行诊断或联系运维
- **NEVER** 在无用户确认的情况下无限重试 `preview create`——每一次失败的 create 都会遗留一个 `error` 状态的沙箱占用配额
- **NEVER** 在已有可复用沙箱时跳过复用直接新建——除非用户明确要求或满足下方"何时必须新建"条件

**决策流程**（Agent / 自动化脚本必读）：

```bash
# Step 1: 查询当前项目的所有预览沙箱
nexus preview list --output json | jq '.data[]'
```

**Step 2: 按沙箱状态选择操作路径**

| 现有沙箱状态              | 场景                                   | 推荐操作                 | 命令                                                                                                                                                                                                       |
| ------------------------- | -------------------------------------- | ------------------------ | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `active`                  | 代码变更，框架/环境不变                | **复用：push 更新**      | `nexus preview push <sandboxId> .`                                                                                                                                                                         |
| `active`                  | 需要切换框架、端口、启动命令或环境变量 | **新建**                 | `nexus preview create --source .`                                                                                                                                                                          |
| `auto_paused` / `stopped` | 沙箱被暂停但沙箱数据完好               | **先激活再 push**        | `nexus preview update <sandboxId> --state active --timeout 360` → `nexus preview push <sandboxId> .`                                                                                                       |
| `expired`                 | 沙箱已过期（有 snapshot 可恢复）       | **激活重建** 或 **新建** | `nexus preview update <sandboxId> --state active --timeout 360`（从 S3 snapshot 恢复）；或直接 `nexus preview create --source .`                                                                           |
| `error`                   | 上次创建/重试失败（同沙箱可恢复）      | **同沙箱 retry**（优先） | `nexus preview retry <sandboxId> [--install-cmd "…"] [--dev-cmd "…"]` —— 重连保留的 VM 重跑 install→start→wait-for-port，**不新建沙箱**；VM 已销毁或重试仍败才 `nexus preview create --source .`（会新建） |
| 无沙箱（列表为空）        | 首次发布                               | **新建**                 | `nexus preview create --source .`                                                                                                                                                                          |

**何时必须新建（不能复用）**：

- 需要更换 `--framework`（如 react → nextjs）
- 需要更换 `--install-cmd` 或 `--dev-cmd`
- 需要更换 `--env-file` 中的 InsForge 连接配置（切换后端项目）
- 需要干净的 `node_modules` / Python venv（依赖冲突严重到 reinstall 无法修复）

**何时应该复用（推荐）**：

- 仅修改了源代码文件（.tsx/.py/.go 等）
- 仅修改了 `package.json` 依赖版本（push 后会自动 reinstall + 重启）
- 沙箱仍在有效期内且只是日常迭代
- 需要保留沙箱中已有的运行时状态（数据库 seed / 缓存等）

**Agent 自动化决策示例**：

```bash
# Step 1: 查询所有沙箱，按最近活跃时间降序，优先找可复用的
PREVIEW_JSON=$(nexus preview list --output json)

# Step 2: 优先找 active 沙箱（最近更新的排最前）
SANDBOX_ID=$(echo "$PREVIEW_JSON" | jq -r '
  [.data[] | select(.status=="active")]
  | sort_by(.updatedAt // .createdAt) | last
  | .sandboxId // empty')

if [ -n "$SANDBOX_ID" ]; then
  echo "复用活跃沙箱: $SANDBOX_ID"
  nexus preview push "$SANDBOX_ID" .
  exit $?
fi

# Step 3: 没有 active → 找可恢复的（auto_paused / stopped / expired），激活后复用
SANDBOX_ID=$(echo "$PREVIEW_JSON" | jq -r '
  [.data[] | select(.status=="auto_paused" or .status=="stopped" or .status=="expired")]
  | sort_by(.updatedAt // .createdAt) | last
  | .sandboxId // empty')

if [ -n "$SANDBOX_ID" ]; then
  echo "激活已暂停沙箱: $SANDBOX_ID"
  nexus preview update "$SANDBOX_ID" --state active --timeout 360
  nexus preview push "$SANDBOX_ID" .
  exit $?
fi

# Step 4: 确实没有任何可复用沙箱 → 新建（需用户确认 or 明确指令）
echo "⚠ 无可复用沙箱，需要新建。"
echo "  提示: 新建沙箱耗时 2–5 min，请确认是否继续。"
# Agent 场景下，向用户确认后执行:
nexus preview create --source . --framework react --timeout 360
```

**Circuit Breaker — 创建失败上限（Agent / 自动化脚本必须实现）**：

```bash
CREATE_FAILURE_COUNT=0
MAX_CREATE_FAILURES=3
FAILURE_LOG=""

create_preview() {
  nexus preview create --source . --framework "$1" --timeout "${2:-60}" 2>&1
  local rc=$?
  if [ $rc -ne 0 ]; then
    CREATE_FAILURE_COUNT=$((CREATE_FAILURE_COUNT + 1))
    FAILURE_LOG="${FAILURE_LOG}\n#${CREATE_FAILURE_COUNT}: exit=$rc $(date +%H:%M:%S)"
    if [ $CREATE_FAILURE_COUNT -ge $MAX_CREATE_FAILURES ]; then
      echo ""
      echo "╔══════════════════════════════════════════════════════════╗"
      echo "║  ⛔ CIRCUIT BREAKER: 预览创建已连续失败 ${CREATE_FAILURE_COUNT} 次，停止重试  ║"
      echo "╠══════════════════════════════════════════════════════════╣"
      echo -e "║  失败记录:${FAILURE_LOG}"
      echo "╠══════════════════════════════════════════════════════════╣"
      echo "║  建议操作:                                               ║"
      echo "║  1. 本地验证应用能否正常启动                               ║"
      echo "║     Node: npm run dev / Python: python3 main.py          ║"
      echo "║     Go: go run .                                         ║"
      echo "║  2. 检查 --framework / --dev-cmd / --env-file 是否正确    ║"
      echo "║  3. nexus preview list 查看失败沙箱的 error 详情          ║"
      echo "║  4. 持续失败请联系运维排查 E2B 集群状态                     ║"
      echo "╚══════════════════════════════════════════════════════════╝"
      return 1
    fi
  fi
  return $rc
}
```

> **性能对比**：`push` 更新已有沙箱通常 5–30s（取决于文件量和是否触发 reinstall）；`create` 新建需要 2–5 min（含 sandbox.create + install-deps + start-process）。**日常迭代优先 push，只有确认无可复用沙箱时才 create。**
>
> **链接稳定性**：`push` 复用 → previewUrl 不变 → 已分享的预览链接持续有效；`create` 新建 → 新 previewUrl → 旧链接失效。日常迭代优先 `push` 也是为了不让已分享给前端/产品/客户的预览链接反复变化。

---

### 2.1 创建预览（带本地代码 seed）

> 如果已有活跃沙箱且仅是代码变更，直接 `nexus preview push` 更省时（见 §2.0 决策表）。

#### 前置校验（可选 —— 仅人工交互场景，且仅当 create 反复失败时再排查）

> ⚠️ **自动化管道场景禁止本地预检**：当由任务工作室发布管道（preview 节点）或任何自动化脚本驱动时，**直接执行 `nexus preview create --source .`**，不要跑下面的本地预检。`npm run dev` / `python3 main.py` / `go run .` 不会自动退出，会耗尽整个超时预算；`npm run build` 跑的是 Rollup 生产构建，而沙箱跑的是 `vite dev`（esbuild），构建错误不一定阻塞 dev server。沙箱自身的 `wait-for-port` 健康检查才是应用能否启动的真实判据。仅在**人工交互**且 create 已失败、需要定位根因时，才酌情用下列检查。

```bash
# 1. 验证 archive 预估大小（可选；CLI 已硬编码排除 node_modules/.git/.next/dist）
du -sh --exclude=node_modules --exclude=.git --exclude=.next --exclude=dist .
# 预期 < 50MB；明显超大时可检查 .nexusignore 是否需要补充

# 2. 本地 dev server 能启动（可选；仅在 create 失败、怀疑应用本身跑不起来时）
#    注意：这些命令不会自动退出，务必后台运行 + 超时 kill，勿在前台阻塞
# Node.js:
npm run dev   # 后台运行，确认能监听端口后立即 kill
# Python:
python3 main.py
# Go:
go run .
```

> 💡 **推荐：** 所有使用 `--source` 的项目应在根目录创建 `.nexusignore`：
>
> ```gitignore
> # .nexusignore (recommended baseline)
> node_modules
> .next
> .nuxt
> dist
> build
> coverage
> .turbo
> .cache
> *.log
> ```
>
> CLI 已硬编码排除 `node_modules/.git/.next` 等目录，但 `.nexusignore` 提供对 CLI 版本行为差异的防御层，且支持项目特定的大文件排除。

> ⚠️ **`--source <dir>` 前置条件**：dir 必须是 _单一可跑_ 的项目根，按框架类型满足：
>
> | 框架                                      | 必须文件                                          | 缺省启动命令                                  | 缺省端口  |
> | ----------------------------------------- | ------------------------------------------------- | --------------------------------------------- | --------- |
> | Node.js (`react`/`nextjs`/`vue`/`svelte`) | `package.json` + `scripts.dev`                    | 框架 dev server                               | 5173/3000 |
> | Node.js (`express`)                       | `package.json` + `scripts.start`                  | `npm start`                                   | 3000      |
> | Python (`python`)                         | `requirements.txt` / `pyproject.toml` / `Pipfile` | `uvicorn main:app --host 0.0.0.0 --port 8000` | 8000      |
> | Go (`go`)                                 | `go.mod`                                          | `go run .`                                    | 8080      |
>
> **不是** monorepo 根 / 多 workspace 根。
>
> **monorepo 自动定位（当前 CLI 已内置）**：当 `--source` 指向的根 `package.json` 无框架信号（即 monorepo 根）且未传 `--framework` 时，CLI 扫描直接子目录寻找**单一**可跑 app 子目录（跳过声明 `workspaces` 的嵌套 monorepo 根、隐藏目录、符号链接），打包该子目录并以其框架推断为准--使 `nexus preview create --source .` 对 monorepo（如 insforge-nexus：根是 lefthook 锚点，真正的 Next.js app 在 `control-plane/`）开箱可用。找到 0 个或多个候选时抛 `CONFIG_INVALID` 并提示 `--source <subdir>`；显式 `--framework` 关闭该扫描（尊重显式意图）。
>
> 不满足时沙箱会卡在 `wait-for-port` 阶段，服务端返回 `details.stage=wait-for-port` +
> `details.cause`（CLI ≥ 0.2.0-nexus.x 会打印 stage/cause；旧 CLI 仅显示
> `code=INTERNAL_ERROR | Failed to create preview`，需升级 CLI 才能看到原因）。
>
> **Python 项目注意**：如入口文件不是 `main.py` 中的 `app` 对象（如 `web_server.py`），必须用 `--dev-cmd` 覆盖启动命令。

```bash
# Node.js 前端项目
nexus preview create \
  --source .                  # 关键：把 cwd 打 tar.gz 上传到 /app；不带 --source 沙箱只跑框架脚手架
  --framework react           # 缺省：从 ./package.json 推断（next/nuxt/vue/svelte/react/express）
  --timeout 360                # 沙箱过期分钟数；只接受 15/30/60/120/240/360/720/1440
  # 可选：--branch <label> --install-cmd "pnpm i" --dev-cmd "pnpm dev" --env-file .env.preview
  # 可选：--no-wait    → 打印 operationId 后立即退出（CI 场景）

# Python 项目（默认 uvicorn main:app）
nexus preview create \
  --source . --framework python --timeout 360
  # 入口不是 main:app 时必须覆盖：
  # --dev-cmd "python3 web_server.py"
  # --dev-cmd "uvicorn app:application --host 0.0.0.0 --port 8000"

# Go 项目
nexus preview create \
  --source . --framework go --timeout 360
  # 可选：--dev-cmd "go run ./cmd/server"
```

**异步创建流程（2026-05-06 起）**：

1. CLI `POST /previews` → 服务端同步校验 + quota check → **立即返回 `202 { operationId, logsUrl }`**
2. 沙箱全流程（sandbox.create → write-files → install-deps → start-process → wait-for-port，2–5 min）在服务端后台执行
3. CLI 自动订阅 SSE 端点 `/preview-operations/:opId/logs`，**实时显示步骤进度**：
   ```
     ✓ [sandbox.create] sandbox created (8200ms)
     ✓ [write-files] files written (3100ms)
     ✓ [install-deps] dependencies installed (45000ms)
     ✓ [start-process] dev server started (2100ms)
     ✓ [wait-for-port] port ready (1500ms)
   ```
4. **SSE 自动重连（CLI ≥ 0.2.9-nexus.13）**：连接中断时 CLI 自动重连最多 3 次（2s/4s/8s 指数退避），通过 `?afterId=N` 从断点续传，已收到的事件自动去重。超过 3 次后报 `NETWORK` 错误并提示 `nexus preview list --output json` 检查状态。
5. SSE `done` 帧携带最终 `result { sandboxId, previewUrl, expiresAt }` → CLI 渲染结果
6. 失败时 SSE `done { status: "failed", error }` → CLI exit 50（`API_ERROR`）

**`--no-wait`**：打印 `{ operationId, logsUrl }` 后立即退出，适合 CI 管道在后续步骤中轮询或订阅。

**向后兼容**：CLI 通过 HTTP 状态码自动适配——收到 202 走 SSE 尾随，收到 201（旧 server）走原同步流程，无需版本协商。

返回 `{ sandboxId: "ipzr...", previewUrl: "https://..." }`。**记下 `sandboxId`，后续所有命令都吃它。**

#### 2.1.1 SSE 构建日志诊断与修正（Agent 必读）

SSE 进度流是**实时判断沙箱构建状态的唯一可靠信号**。Agent / 自动化脚本**必须**监听每个 step event 并按失败阶段采取修正动作，而非被动等待超时。

**SSE 事件类型**：

| 事件                                       | 含义                                                    | Agent 动作                                                                                                                                                                                                                                                                                                                                                                                                          |
| ------------------------------------------ | ------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `type: "ready"`                            | SSE 连接建立                                            | 无需动作                                                                                                                                                                                                                                                                                                                                                                                                            |
| `type: "event"` + `step: "sandbox.create"` | E2B 沙箱实例创建完成                                    | 无需动作；失败通常是 E2B 配额/网络问题，重试一次                                                                                                                                                                                                                                                                                                                                                                    |
| `type: "event"` + `step: "write-files"`    | 源码写入沙箱                                            | 失败 → 检查 archive 大小是否超限（`preview.source_archive_max_bytes`），清理 `node_modules/dist/.git` 后重试                                                                                                                                                                                                                                                                                                        |
| `type: "event"` + `step: "install-deps"`   | 依赖安装（npm install / pip install / go mod download） | **实时 stdout 流**（02-28 §16.1）：install-deps/build 阶段 stdout（npm/cargo 逐行输出）经 `recordStep` 实时流入 SSE（200ms 按行节流），不再仅 start/ok 生命周期事件——Agent 可实时观察安装/构建进度。失败 → `error` 字段含完整 stderr（`ETIMEDOUT` / `404 Not Found` / `EACCES` / `Cannot find module`），按 §2.1.2 分诊；模板镜像已预缓存 `@insforge-nexus/sdk` + npm `--prefer-offline` 消除私有 registry 网络依赖 |
| `type: "event"` + `step: "start-process"`  | dev server / 应用进程启动                               | 失败 → 确认启动命令正确；Node 检查 `scripts.dev`/`scripts.start`，Python 检查入口文件是否存在，Go 检查 `main.go`；`--dev-cmd` 可覆盖                                                                                                                                                                                                                                                                                |
| `type: "event"` + `step: "wait-for-port"`  | 等待端口就绪                                            | 失败 → **最常见的用户侧问题**，见下方分诊                                                                                                                                                                                                                                                                                                                                                                           |
| `type: "heartbeat"`                        | 保活帧                                                  | 无需动作；持续收到 heartbeat 但无新 step 说明当前步骤仍在执行（服务端每 30s 刷新 heartbeat，不会因长步骤被误标 abandoned）                                                                                                                                                                                                                                                                                          |
| `type: "done"` + `status: "succeeded"`     | 构建成功                                                | 提取 `result.previewUrl` 打开验证                                                                                                                                                                                                                                                                                                                                                                                   |
| `type: "done"` + `status: "failed"`        | 构建失败                                                | 读 `error` 字段定位失败步骤，按下方分诊表修正后重试                                                                                                                                                                                                                                                                                                                                                                 |
| `type: "done"` + `reason: "aborted"`       | 操作被回收（进程崩溃/硬超时）                           | 重试 `nexus preview create`；CLI ≥ 0.2.9-nexus.13 已自动重连 SSE，此事件仅在服务端主动终止操作时出现                                                                                                                                                                                                                                                                                                                |

> **沙箱应用运行日志（dev server stdout，02-28 §16.1 类别 c）**：`start-process` 后 dev server 输出重定向到沙箱内 `/tmp/app.log`，由 `streamPreviewLogs`（500ms 增量 tail）实时采集并镜像落盘。**实时查看**：
>
> - CLI：`nexus preview logs <projectId> <sandboxId> --follow [--max-duration <s>]`（持续消费当前 SSE 连接，Ctrl-C 或客户端 hard deadline 退出；服务端结束连接后需重新执行命令获取最新 tail，当前 CLI 不自动携带 `since` 重连）
> - HTTP：`GET /api/v1/projects/:id/previews/:sandboxId/logs`（`text/event-stream`，帧类型 `ready`/`log`/`heartbeat`/`gone`/`done`）
>
> dev server 启动即崩时，`start-process`/`wait-for-port` 失败帧的 `error` 字段附带 `--- sandbox app.log ---` 摘要 + `diagnoseAppLog` 产出的 `[hint]`。沙箱销毁后该端点返 `gone`。

**`wait-for-port` 失败分诊**（占 90% 构建失败）：

| `error` / `cause` 关键词                      | 根因                                                     | 修正                                                                                                           |
| --------------------------------------------- | -------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------- |
| `Missing script: "dev"`                       | `package.json` 没有 `scripts.dev`（Node.js 项目）        | 加上 `"dev": "vite"` 或用 `--dev-cmd` 覆盖                                                                     |
| `Cannot find module 'xxx'`                    | 依赖缺失（`install-deps` 漏装或 archive 排除了必要文件） | 本地 `npm install && npm run dev` 自验，通过后 `nexus preview push` 整目录重推                                 |
| `ModuleNotFoundError` / `No module named`     | Python 依赖缺失                                          | 本地 `pip install -r requirements.txt && python3 main.py` 自验                                                 |
| `Failed to resolve import`                    | 源码引用了未推送的文件                                   | `nexus preview push <sandboxId> .` 整目录覆盖                                                                  |
| `EACCES` / `permission denied`                | 文件权限问题                                             | 通常是 E2B 模板 bug，重试一次；持续出现报运维                                                                  |
| `Port 5173 did not become ready` + 无其他错误 | dev server 启动但监听了非预期端口（Node.js）             | 检查 `vite.config.ts` 的 `server.port`，或用 `--dev-cmd "vite --port 5173 --host 0.0.0.0"` 强制                |
| `Port 8000 did not become ready`（Python）    | uvicorn 未启动或入口文件/对象名不匹配                    | 用 `--dev-cmd "python3 web_server.py"` 或 `--dev-cmd "uvicorn <module>:<app> --host 0.0.0.0 --port 8000"` 覆盖 |
| `Port 8080 did not become ready`（Go）        | Go 进程未监听或编译失败                                  | 本地 `go run .` 确认能编译启动                                                                                 |

**`install-deps` 耗时预期与超时行为**：

| 项目规模                           | 典型耗时 | 说明                      |
| ---------------------------------- | -------- | ------------------------- |
| 小型（< 50 packages）              | 30–60s   | 大部分从模板 npm 缓存命中 |
| 中型（50–200 packages）            | 60–180s  | 部分需联网拉取            |
| 大型（Next.js 16 + 400+ packages） | 180–600s | 接近硬超时上限            |

- 硬超时：**600s（10 分钟）**，超时后步骤报 `install-deps failed: exit status 1`
- 模板已预缓存 `@insforge-nexus/sdk` + npm `--prefer-offline`，私有依赖无需联网
- 服务端每 30s 刷新 heartbeat，长时间运行的 install-deps **不会**被 reaper 误标为 abandoned
- 如果 install-deps 超过 5 分钟仍未完成，通常是沙箱出网受限（npm registry 不可达）

**`install-deps` 失败分诊**（2026-05-06 起 error 字段含完整 stderr）：

| `error` 关键词                                     | 根因                                                                                      | 修正                                                                                                                                                                                                                                                                                                                                                                |
| -------------------------------------------------- | ----------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `ETIMEDOUT` / `network`                            | 沙箱出网被阻断，无法访问 npm registry                                                     | 模板镜像已预缓存常用依赖，`--prefer-offline` 模式优先用缓存；确认 `SANDBOX_INTERNAL_HOSTS_MAP` 中是否配置了 registry 的 host:ip 映射                                                                                                                                                                                                                                |
| `EACCES` / `permission denied`                     | npm install 无 root 权限写 `/app/node_modules`                                            | 平台 bug，重试一次；持续出现报运维（已通过 `runAsRoot()` 修复）                                                                                                                                                                                                                                                                                                     |
| `404 Not Found` / `E404`                           | package 不存在或 registry 不可达                                                          | 确认包名版本正确；`@insforge-nexus/sdk` 已预缓存在模板镜像中无需联网拉取                                                                                                                                                                                                                                                                                            |
| `Cannot find module`                               | 依赖安装成功但缺少运行时模块                                                              | 本地 `npm install && npm run dev` 验证 `package.json` 无遗漏                                                                                                                                                                                                                                                                                                        |
| `Unsupported engine`                               | Node 版本不兼容                                                                           | 模板镜像固定 Node 20；项目 `engines` 字段限制过严时去掉或放宽                                                                                                                                                                                                                                                                                                       |
| `exit status N`（无 stderr）                       | 通用安装失败                                                                              | 本地重现 `npm install` 定位根因后重推                                                                                                                                                                                                                                                                                                                               |
| `ETARGET` / `No matching version` / 404 但本地能装 | 沙箱 registry 元数据遮蔽（如 cvte 上 browserslist 缺 4.x，本地 `~/.npmrc` 走 npmjs 能装） | **同沙箱恢复，禁止新建**：error 态用 `nexus preview retry <sandboxId> --install-cmd "npm install --registry=https://registry.npmjs.org/ --@insforge-nexus:registry=https://artifactory.gz.cvte.cn/artifactory/api/npm/cvte-npm-registry/"`；active 态用 `nexus preview reinstall <sandboxId> --install-cmd "…"`。npm scope 优先级保证 `@insforge-nexus/*` 仍走 cvte |

**Agent 自动化修正流程**（推荐）：

```bash
# 0. 初始化 circuit breaker（必须在任务开始时初始化）
CREATE_FAILURE_COUNT=0
MAX_CREATE_FAILURES=3

# 1. 优先复用已有沙箱（见 §2.0），只有确认无可复用沙箱时才 create
#    使用 §2.0 的决策脚本选择沙箱

# 2. 如果 SSE 显示 install-deps 失败：
#    读 error 字段 stderr 定位具体原因（ETIMEDOUT / E404 / EACCES），按上表分诊
#    本地重现验证：
npm install                                    # Node.js
pip install -r requirements.txt                # Python
go mod download                                # Go

# 3. 如果 SSE 显示 wait-for-port 失败：
#    先看 error/cause 关键词匹配上表；本地自验最可靠
npm run dev                                    # Node.js
python3 main.py                                # Python（或实际入口文件）
go run .                                       # Go

# 4. 修正问题后优先 push 到已有沙箱（如有 active/可恢复沙箱）
#    只有沙箱状态为 error 且无其他可用沙箱时才重新 create
SANDBOX_ID=$(nexus preview list --output json | jq -r '
  [.data[] | select(.status=="active" or .status=="auto_paused" or .status=="stopped")]
  | sort_by(.updatedAt // .createdAt) | last | .sandboxId // empty')
if [ -n "$SANDBOX_ID" ]; then
  nexus preview push "$SANDBOX_ID" .
else
  # Circuit breaker: 检查失败次数
  CREATE_FAILURE_COUNT=$((CREATE_FAILURE_COUNT + 1))
  if [ $CREATE_FAILURE_COUNT -ge $MAX_CREATE_FAILURES ]; then
    echo "⛔ 已连续创建失败 ${CREATE_FAILURE_COUNT} 次，停止重试。"
    echo "请用户检查: 1) 本地应用能否启动 2) 框架/命令配置 3) E2B 集群状态"
    exit 1   # 停止，交由用户决策
  fi
  nexus preview create --source . --framework <fw> --timeout 360
fi

# 5. 如果 done { reason: "aborted" }：
#    纯平台侧问题，重试一次；两次 abort 联系运维
#    同样受 circuit breaker 保护，≥3 次 create 失败后不再重试
```

**关键原则**：

- **复用优先**——任何迭代操作的第一步是 `nexus preview list` 查找可复用沙箱，只有确认无可用沙箱时才 create
- **不要盲目重试**——先读 SSE `error` / `cause` 定位根因，修正后优先 `push` 到已有沙箱
- **circuit breaker 强制**——同一轮任务中 `preview create` 累计失败 ≥ 3 次后**必须停止**，向用户报告失败摘要（stage、error、尝试次数），由用户决定后续操作（手动排查 / 换框架 / 联系运维 / 放弃）
- **SSE 断连不等于失败**——CLI ≥ 0.2.9-nexus.13 自动重连 3 次；若仍失败，用 `nexus preview list --output json` 检查操作是否仍在后台执行，**不要**立即重新 create
- **`wait-for-port` 失败 ≠ 控制面故障**——99% 是用户应用问题，本地启动验证是最快手段（Node: `npm run dev`、Python: `python3 main.py`、Go: `go run .`）
- **构建成功后务必浏览器打开 `previewUrl` 烟雾测试**——SSE succeeded 仅代表端口可达，不代表应用功能正确

### 2.2 推全量更新（推荐：本地 build 通过后整目录 push）

> 这是**复用已有沙箱**发布的标准路径。如不确定是否该复用，见 §2.0 决策表。

```bash
# 先在本地验证通过，避免把破代码送进沙箱
# Node.js:
npm run build
# Python:
pip install -r requirements.txt && python3 main.py
# Go:
go build .

nexus preview push <sandboxId> .   # 已 link → 省略 projectId；CLI 自动 tar.gz 整目录走 PATCH /files archive
```

`preview push` 是**事务性**——要么整批推上去要么整批失败重试，不会出现"半截目录"导致 Vite 解析爆炸的情况。**始终用它而非逐文件 PATCH 循环**（逐文件 PATCH 在大目录场景容易触发 5xx/timeout）。

### 2.3 单文件热补丁（小改动 / 紧急修复）

```bash
nexus preview files patch <sandboxId> \
  --file src/components/example.tsx \
  --content @src/components/example.tsx     # @path 表示从本地 UTF-8 文件读
```

单文件 patch 不打 tar，延迟低；**但**：

- 不要在 tight loop 里连发 ≥5 次而不 sleep——control-plane 会 `INTERNAL_ERROR` / 504。
- 改 `package.json` / `package-lock.json` 时**用 `preview reinstall`**，不要用 patch。

### 2.4 改了依赖：`preview reinstall`

```bash
nexus preview reinstall <sandboxId>     # 跑沙箱内 install + 重启 dev server；幂等
# 需切换 install 命令(registry/包管理器)时,在原沙箱恢复(不新建):
nexus preview reinstall <sandboxId> --install-cmd "npm install --registry=https://registry.npmjs.org/ --@insforge-nexus:registry=https://artifactory.gz.cvte.cn/artifactory/api/npm/cvte-npm-registry/"
```

### 2.5 跟踪日志

```bash
nexus preview logs <sandboxId>              # 排空当前 tail 后退出
nexus preview logs <sandboxId> --follow                    # 持续消费当前 SSE 连接；断开后重新执行
nexus preview logs <sandboxId> --follow --max-duration 300 # 客户端最多跟随 300 秒
```

### 2.6 暂停 / 续期 / 销毁

```bash
nexus preview update <sandboxId> --state paused      # 暂停（保留磁盘，停计费时长）
nexus preview update <sandboxId> --state active --timeout 120   # 续期 + 唤醒
nexus preview list                                    # 看所有沙箱状态
nexus preview delete <sandboxId> --yes                # 项目作用域删除（推荐）
```

---
