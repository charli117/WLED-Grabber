# 监控与日志匹配指引（Agent 必读）

> Agent 在监控 pipeline run / preview 日志时，必须用结构化字段匹配，禁止裸字符串匹配。

## 禁止的匹配模式

**NEVER** 裸匹配 `failed` -- 会误伤文件名/路径（如 `failed_events_2026.json`、`build-failed` 步骤名）：

```text
❌ grep "failed"        # 误报：匹配到文件名、步骤名
❌ log.includes("fail") # 误报：同上
```

## 正确的匹配模式

### 1. 匹配 SSE 事件的 `status` 字段

```text
✅ event.status === "failed"           # 终态失败
✅ event.step === "build-failure"      # 构建失败步骤
✅ event.step === "runtime-failure"    # 运行时失败步骤
```

### 2. 匹配 `exit_code` / `reason`

```text
✅ done.reason === "error"             # SSE done 帧失败
✅ done.status === "failed"            # 终态失败
✅ "exit code" + 非零数字              # 子进程失败
```

### 3. 匹配阶段失败事件

pipeline run 的 SSE 事件有明确的 `step` 字段：

| step              | 含义           | 失败判定                                   |
| ----------------- | -------------- | ------------------------------------------ |
| `building`        | 鲸云 CI 构建   | `level: "error"` 或后续 `build-failure` 步 |
| `build-failure`   | 构建失败       | 出现即失败                                 |
| `runtime-failure` | 运行时检查失败 | 出现即失败                                 |
| `rolling-back`    | 回滚中         | 跟随 `failed` 终态                         |
| `error`           | 终态错误       | `level: "error"`                           |
| `failed`          | 管道终态失败   | `done.status === "failed"`                 |

### 4. context-snapshot 不是失败

`context-snapshot` 步是 **信息性** 的（审查结论快照），`truncated: true` 表示已截断为摘要。
**NEVER** 因 `context-snapshot` 内含 `failed_events` 文件路径而误判管道失败。

## --ndjson 推荐

仅当发布已有代码变更的非空 Task Studio 任务时，非 TTY（CI/Agent）场景 **推荐** `nexus pipeline run <task-id> --target deploy --ndjson`：

- 每行一个 JSON 对象（`run_started` / `activity` / `done`）
- 含 `runId` / `step` / `status` 结构化字段，便于程序化匹配
- 禁止内联巨型 blob（context-snapshot 已截断为摘要）

## 终态判定

管道终态看 `done` SSE 帧：

```json
{"type":"done","reason":"completed","status":"succeeded","result":{...}}
{"type":"done","reason":"error","status":"failed","error":"..."}
{"type":"done","reason":"timeout","status":"running"}
```

- `status === "succeeded"` -> 生产发布成功，读 `result.ccloudAppUrl`
- `status === "failed"` -> 失败，读 `error`（含 `[hint]`）
- `status === "running"` -> 仅表示本段 SSE 超时而服务端仍在运行；优先用 `?afterId=<id>` / `Last-Event-ID` 重连 logs，`pipeline status` / `pipeline list` 只用于辅助复核，不做固定轮询替代
