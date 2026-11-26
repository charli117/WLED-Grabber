# ccloud canary 命令参考

> ⚠️ **范围说明（2026-06-18 审计 H3）：** 以下灰度命令仅供**交互式 Agent** 手动驱动。
> **控制面自动部署管线（`ccloud-deploy.ts`）尚未接入 canary** —— 自动发布走单版本
> 全量切流（`app traffic <versionId>=100`），不做渐进灰度。把 canary 编排进自修复
> 部署循环属 **P2 技术债**，与 `docs/technical/control-plane/03-delivery/03-08-deploy-self-heal.md`
> 一并规划（参见 `docs/fixes/2026-06-18-ccloud-skills-vs-impl-audit.md` H3）。

## 创建

```bash
ccloud-cli app canary --yes \
  --app-id <appId> \
  --cluster-id <clusterId> \
  --retain-app-version-id <oldAppVersionId> \
  --image-tag <tag> \
  --replicas <n> \
  [--traffic-steps "1,10,50,100"] \
  [--interval-second 30] \
  [--canary-app-version-id <newVersionId>]
```

创建前先读取 detail，确认 retain 是当前承载流量的旧版本，并展示目标镜像、副本、流量阶梯和间隔后单独确认。`replicas >= 1`，`intervalSecond >= 1`（CLI flag 为 `--interval-second`）。建议 steps 去重并按递增顺序传入；服务端会排序，并在末尾不是 100 时自动补 100。

创建响应返回 `jobId` 和 `canaryAppVersionId`；立即保存 `jobId`，它是后续精确查询和控制该灰度任务的来源。

## 状态

```bash
ccloud-cli app canary-status \
  --app-id <appId> \
  --cluster-id <clusterId> \
  [--job-id <jobId>]
```

status 响应不返回 `jobId`。已从创建响应取得时传 `--job-id`；省略时由服务端解析该应用当前活动任务。控制前必须先执行 status 获取最新状态。正文关注：

- `status`：`EXECUTING/PAUSE` 为进行中，`COMPLETE/FAILED/CANCELED` 为终态。
- `retainAppVersion/canaryAppVersion`：新旧镜像及流量比例。
- `executions` 中当前/已完成阶梯、预计剩余时长和 `log`。

默认按根 Skill 轮询，最长等待预计阶梯时长加 5 分钟；失败时展示 log，不重建任务。

## 控制

```bash
ccloud-cli app canary-pause --app-id <appId> --cluster-id <clusterId> [--job-id <jobId>]
ccloud-cli app canary-resume --yes --app-id <appId> --cluster-id <clusterId> [--job-id <jobId>]
ccloud-cli app canary-step-up --yes --app-id <appId> --cluster-id <clusterId> [--job-id <jobId>]
ccloud-cli app canary-cancel --yes --app-id <appId> --cluster-id <clusterId> [--job-id <jobId>]
```

- pause 是保护动作，用户明确要求且最新状态允许时可直接执行。
- resume、step-up、cancel 会推进或终止生产流量流程，必须展示最新状态和影响并单独确认。
- 控制响应中的 `jobId` 只用于确认被接受的目标任务；控制后再次 status，返回实际状态，不把 action 接受当作任务完成。
