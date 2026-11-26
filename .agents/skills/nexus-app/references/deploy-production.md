# 应用生产发布（项目 source policy）

> **状态：2026-09-20 本地候选，尚未集成原 `main`、发布 CLI 或触发远端部署。** 生产发布能力不由 `codingMode` 限制；项目 `deployBranchMode/deployBranch` 决定使用远程 branch 还是本地 snapshot，`codingMode` 只选择失败后的 self-heal Agent。Task Studio pipeline 仅用于已有代码变更/持久化代码活动的非空 Task。
> 所有 app-source / app-pipeline 发布都必须先按 `project-sync` 完成仓库收敛；当前 `HEAD` 与 `origin/main` 不一致、存在未提交/未推送修改、冲突或同步终态未知时停止发布。
> 仓库同步后，先完成目标 source policy 配置，再执行唯一认证门禁 [`public-auth-admission.md`](public-auth-admission.md)（canonical path: `references/public-auth-admission.md`）。配置变化会改变豁免 `runtimeFingerprint`；不得沿用配置前的 status/review。

## 0. 发布前仓库同步门禁

- 先保存并提交本地/在线工作区中本次应发布的修改，再 `git fetch origin main`，无损合并或 rebase 远端变更；禁止 `reset --hard`、强推或丢弃任一侧代码。
- local 项目按 `project-sync` 获取/准备仓库与一次性 push session，再推送 `HEAD:main`；remote 项目按 `project-sync` 执行 `/sync {scope:"code"}`，等待同步终态，必要时手动解决非 fast-forward 冲突并 push。
- 最终验证工作树 clean，且 `git rev-parse HEAD` 等于 `git rev-parse refs/remotes/origin/main`。无仓库时先完成建仓和首推。
- 冲突、同步失败、凭证失败、SHA 不一致或状态未知时停止发布；不得启动下面任一发布命令。`nexus skill sync` 只同步技能库，不能通过本门禁。
- 发布失败后如修复了源码，必须重新完成本门禁，再重跑原 app-source 或 app-pipeline 入口。manual branch 失败不得自动改本地源码或重包 snapshot；应修复远程 branch，重新同步并重做 auth 验证。
- 要使用远程 `main`，先执行 `nexus project update [projectId] --deploy-branch main --deploy-branch-mode manual`。该命令复用已有 `PATCH /api/v1/projects/:id`；不修改 `codingMode`、auto branch 管理或 cleanup policy。
- 配置完成后才执行 auth admission；`unavailable`、用户取消/未知选择、豁免 pending，或批准记录与当前 branch/SHA/`runtimeFingerprint`/provenance exact binding 不一致时停止。auto snapshot 的 `--branch` 仍只是 unique `deploy/*` 诊断 label，不是审批 branch。

## 1. 普通应用源码发布（app-source）

```bash
export PATH="$PWD/.insforge-nexus/bin:$PATH"

# deployBranchMode=manual, deployBranch=main
nexus deploy [projectId]

# deployBranchMode=auto 或未配置
nexus deploy [projectId] --source .
```

- CLI 首先 `GET /api/v1/projects/:id/deploy/bridge`，仅接收 `{data:{deployBranchMode:'manual'|'auto',deployBranch:string|null}}`；不获取可能解密 API Key 的完整项目详情。GET 与 POST 共享 project admin RBAC 和只读部署配置 helper，不读取密钥。manual 只允许无显式 source/branch/framework/prod-cmd 的 `nexus deploy [projectId]`（可选 `--force-rebuild`），请求体为 `{sourceMode:'project-branch',branch:'main',forceRebuild?:true}`；不打包、上传或推送 snapshot。
- auto/未配置保持既有 snapshot pack/upload/push 与 bounded local self-heal；完整字面命令仍为 `nexus deploy --source .`（需要时可在 `deploy` 后加入 projectId），其诊断 `--branch` label 不是审批 branch。
- 服务端在 route 和 runner handoff 前重读并匹配配置，拒绝 stale snapshot、模式错配或非当前 manual branch；两条路径统一进入 `prepareDeployRunner`、managed runner、`runDeployAgent` 与 operation `logsUrl` SSE。manual 由 bridge 向 runner 传入 `sourceLifecycle:'preserve-configured-branch'`，跳过 `promoteProjectDeployedBranchToMain`、`recordSnapshotPromotionCompleted`，返回 `snapshotCleanupReady=false`；traffic lease、正常 deploy event、metadata 与成功终态保留。auto/Task 默认 `promote-snapshot` 不变。
- manual 构建失败不触发本地 self-heal/repack；修复远程 `main` 后重新同步、重新读取 auth status/review，再重跑无 snapshot 参数的命令。
- `.insforge-nexus/production-deploy.lock.json` / `nexus current` 的顶层 `command` 记录策略中性的 `nexus deploy`，不得无条件固定 `--source .`；兼容字段 `routing='source-snapshot'` 保持不变，真实来源由 `sourcePolicy` / `choicePolicy.deploySource` 决定。local/remote 仅决定 self-heal executor。
- ik* 项目密钥足够，不要求 nx* 登录；客户端会在鉴权前按 Control Plane policy 自动 re-exec 推荐 CLI 并同步 skill manifest。

## 2. Task Studio 应用流水线（app-pipeline）

仅用户明确发布一个已有代码历史的非空 Task 时使用：

```bash
nexus pipeline run <task-id> --target deploy --project <projectId>
```

readiness 必须来自 development user/assistant 会话或成功 commit/deploy；`conversationTurnCount` 会在 phase 切换归零，`hasPendingChanges=false` 也不能单独证明 task 为空或已 clean。pipeline 保持 review → auto-commit → deploy，并消费 logs SSE。

## 3. 平台版本操作（platform-ops）

```bash
nexus project deploy <projectId> --platform-version <version>
```

`nexus project deploy --version` 只打印 CLI 自身版本并零 API 调用。platform-ops 不能代替 app-source，也不能作为 remote Task pipeline 绕过手段。

### 3.1 Python / monorepo 项目布局（failure 2 教训）

平台生成的 Python Dockerfile 从 **repo root** `COPY requirements.txt ./`，并以 `uvicorn <module>:app`（默认 `main:app`）启动 —— 期望 `requirements.txt` + 入口模块（如 `main.py`）在仓库根。若项目源码在子目录（如 `backend/`）：

- **最简**：在根放 `requirements.txt`（可镜像 `backend/requirements.txt`）+ 一个 `main.py` shim（`sys.path.insert` 指向子目录后 `from server import app` 再 re-export）。realtime-voice-test-client 即用此法（commit 1b84908）。
- **更干净**：在仓库根提交自定义 `Dockerfile`，`COPY backend/requirements.txt` + `WORKDIR /app/backend` + `CMD uvicorn server:app`；平台检测到根 Dockerfile 后直用（`hasCommittedDockerfile`），不再生成模板。
- **全栈**（`backend/` + `frontend/`）：模板无前端构建步骤，需把前端产物预构建并提交（如 `backend/static_dist`），或在自定义多阶段 Dockerfile 里加前端构建。

**构建失败诊断**：`COPY requirements.txt ./` 失败时，self-heal 现有专属诊断 `docker/copy-failed`（commit ff535bc6a），给出"build context 缺失文件 + 子目录修复路径"的 `[hint]`，不再落到 `build/unknown` 被 GitLab archive HTTP 406 瞬态噪音掩盖。`COPY failed` 属 self-healable —— Agent 可加根文件 / 提交自定义 Dockerfile 修复。

### 3.2 基础镜像运行时窗口（`dockerfile/base-image-runtime-unsupported`）

`preparing` 预检除「镜像必须来自内部 CVTE registry」外，还校验 `FROM` 的**语言运行时版本**是否落在平台窗口内（Node 18–24、Python 3.11–3.12、Go 1.22–1.24、Rust 1.77–1.93；真源 `FRAMEWORK_RUNTIME_CONSTRAINTS`，03-06 §15）：

- **低于下界 = error（阻断）**：`node:10`/`node:14`、`python:3.7`、`golang:1.16`、`rust:1.60` 等一律在 `preparing` 阶段以 `DEPLOY_PREFLIGHT_FAILED` 停止，不消耗鲸云构建分钟数。典型根因是 Node <18（npm 6 无法解析 lockfileVersion 3 锁文件）。
- **高于上界 = warning（不阻断）**：例如 `rust:1.95`，部署继续，但该版本不在运维审核的构建镜像集合内（`rust:1.93` 已随鲸云 2026-09-21 支持并入窗口，且为平台首选）。
- **修复**：把该 `FROM` 改回窗口内版本；镜像来源取 `ccloud-cli build-template types` 的 `validBaseImage` 或系统设置 `deploy.app_type_mapping[framework].baseImage`（`[hint]` 会直接给出后者），**不要自行拼接或猜测 tag**。改完先按 §0 重新收敛仓库，再重跑同一发布入口。
- **非仓库根 Dockerfile**：发布流程只抓仓库根 `Dockerfile`；`Dockerfile.*`、`docker/`、`build.sh`、`projects.config.buildCommand` 里的基础镜像由 Agent 在发布前主动核对，发现窗口外版本时停下修复，不得用本地 `docker build` 绕过。

## 5. 日志、自修复与完成判定

- Task app-pipeline 默认通过 `logsUrl` SSE 等待；交互式执行不要用 `--no-wait` 丢失阶段、self-heal 和 `[hint]`。断线后按 `?afterId=<id>` 续传，不要用固定 sleep 或只看 `pipeline status` 代替日志流。
- app-source 跟踪 snapshot operation SSE；Task app-pipeline 跟踪 pipeline run/stage/operation SSE。两类 operation 不得混用。
- `CCLOUD_BUILD_FAILED`：按结构化 `[hint]` 修复 Dockerfile、依赖、框架或启动命令；只要仓库内容发生变化，就先重新执行 §0 的同步门禁，再重跑同一 app-source 或 Task app-pipeline 入口。只有明确证明仓库内容未变化时才可直接重试。
- `CCLOUD_HEALTH_TIMEOUT`：检查应用入口、监听地址、端口以及 previous logs。Control Plane 会按 `app logs --previous` → 当前 Pod 日志 → 绑定 App ID 的 `observe logs`（LiteLog）顺序采集有界日志，并将 App ID、日志来源和具体摘录传给部署 self-heal Agent。Agent 应优先基于已提供摘录修复；需要更多上下文时读取 `ccloud-runtime-debug` 的 `observe logs` 约束，并参考 `es-log-query` 的 App ID / message / level 查询思路，但不得索取或持久化鲸云、ES 凭据。
- `DEPLOY_OUTCOME_UNKNOWN`：先确认 CCloud 是否已经 release，再使用新的 idempotency key 重试；不得直接重复触发。
- 只有任务/run `status=succeeded`，项目 `ccloudVersionId` / `ccloudAppUrl` 等结果字段已回写，并且生产 URL 健康检查通过，才报告成功。
- 若应用启用浏览器 Auth/Portal SSO，首页 200 仍不足以证明发布成功；必须继续完成 [`portal-sso-same-origin.md`](portal-sso-same-origin.md) §5 的同源 refresh、Cookie、安全与身份映射验收。
- auth admission 只判断是否需要认证处置，不判定 SSO 完整性；已完整 SSO 仍按既有入口与分层验收发布，无需重复安全选择。

## 6. CCloud 首次发布预检

`ccloudAppId` 仅表示已绑定应用身份；首次发布时 `ccloudTplId`、`ccloudVersionId`、`ccloudAppUrl`、`lastDeployedAt` 为空并不自动表示代码错误。若构建触发返回 `CCLOUD_APP_CONTEXT_MISMATCH`，或提示 bound appId 不在当前 credential/cluster context：

1. 停止无变化重试和代码自修复，把它归类为 Control Plane 的 CCloud 凭据/租户/集群上下文问题。
2. 保存 projectId、codingMode、run/operationId、脱敏错误码与 `[hint]`；不要复制 link.json、Authorization、令牌或完整原始日志。
3. 由平台运维核对 `system_settings.deploy.CCLOUD_CLI_TOKEN` 及 tenant/team/project/cluster 上下文。仅当数据库行不存在且读取成功时，才检查 deployment env bootstrap fallback。
4. 修复后按当前 source policy 重试：manual 修复远程 branch 并重新同步/auth 后运行 `nexus deploy [projectId]`；auto/未配置继续 `nexus deploy [projectId] --source .`。只有原本就是非空 Task 的 app-pipeline 才继续 pipeline run。

## 7. 禁止混用

- local 项目未同步、未转换就伪造 Task Studio pipeline
- 把 `nexus project deploy --platform-version` 当作应用源码发布
- 把 `nexus skill sync` 当作项目源码同步；它只同步 skill 库
- 用 Docker/K8s/Jenkins、本地 build 或手工 ccloud-cli 代替平台发布
- 因 Task Studio task 无代码历史而伪造 taskId 或强行发布

## 8. 终态 URL

`ccloudAppUrl` 是鲸云生产应用地址，`externalUrl` 是 InsForge BaaS 数据面地址，`activePreviewUrl` 是预览地址。三者不可混用。
