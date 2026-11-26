---
name: nexus-app
description: >-
  ⛔「Deploy this project to production」/「部署到生产」/「部署发布」→ 统一入口在用户未指定模式时先按 §0.0.2 做「预览发布 / 生产发布」结构化二选一（固定文案，不得代选）；生产分支发布前必须先按 `project-sync` 完成仓库代码收敛，再按项目持久化 deploy source policy 执行 `references/public-auth-admission.md` 的认证准入；冲突、同步未完成、admission unavailable 或认证处置未闭环时停止发布。`deployBranchMode=manual` 时先用 `nexus project update [id] --deploy-branch main --deploy-branch-mode manual` 固定远程分支，再运行无 snapshot 参数的 `nexus deploy [id]`；`auto`/未配置保持 `nexus deploy [id] --source .` snapshot。`codingMode` 只选择 self-heal executor，不限制生产发布能力。Task Studio 的 `nexus pipeline run <task-id> --target deploy` 仅用于已有代码变更/持久化代码活动的非空任务。`nexus project deploy --platform-version` 是 InsForge 平台版本操作，不是应用源码发布。模式选定后不得用 AskQuestion/多选菜单改选部署目标或部署方式，安全认证处置必须真实使用结构化二选一，两者不得合并成一个菜单；Jenkins/docker/K8s、本地 build 不能代替应用发布，`nexus skill sync` 不能冒充项目代码同步。Portal SSO 以本技能 §16 与 01-06 托管 OAuth 为权威。

version: 1.21.0
author: luowei
---

# Nexus 应用接入与发布指引

> **🔒 DEPLOY INTENT LOCK（`/nexus-app "部署发布当前项目。发布前先向用户展示「预览发布」与「生产发布」两种模式的固定说明并等待其选择，不得代为默认；选择预览发布后按预览 dev-loop 复用优先更新或创建沙箱，选择生产发布后先按 project-sync 完成仓库代码同步（保留并提交本地修改，拉取并合并远端/在线变更，推送后验证当前 HEAD 与 origin/main 一致；存在冲突或同步未完成时停止发布），同步与认证准入完成后再执行应用发布管道，失败修复后必须重新同步再发布。"` 命中时，本节优先级 = ∞）**
>
> | 字段              | 值                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                  |
> | ----------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
> | **mode**          | 未指定模式时先执行 §0.0.2 的二选一；用户已明确「预览发布 / 生产发布」时跳过询问，直接进入对应分支                                                                                                                                                                                                                                                                                                                                                                                                                                                                                   |
> | **repo-sync**     | 仅生产分支：发布前按 `project-sync` 收敛本地与远端代码；当前 `HEAD` 必须等于 `origin/main`，冲突、未提交或未推送时 fail closed                                                                                                                                                                                                                                                                                                                                                                                                                                                      |
> | **routing**       | 预览分支进入 `PREVIEW INTENT LOCK` / §2 dev-loop；生产分支保留 `routing='source-snapshot'` 兼容字段，真实来源由 `sourcePolicy`（项目 `deployBranchMode/deployBranch`）决定                                                                                                                                                                                                                                                                                                                                                                                                          |
> | **command**       | 预览：复用优先 `nexus preview push <sandboxId> .`，无可复用时 `nexus preview create --source .`；生产：manual 运行 `nexus deploy [id]`，auto/未配置可显式运行 `nexus deploy [id] --source .`                                                                                                                                                                                                                                                                                                                                                                                        |
> | **unified-entry** | 需要显式表达目标环境时用统一入口 `nexus deploy --env production [id]` / `nexus deploy --env preview <sandboxId> [dir]`；省略 `--env` 等同 `production`，即现有生产行为不变                                                                                                                                                                                                                                                                                                                                                                                                          |
> | **use-instead**   | `--env production` 的底层实现就是上表的既有 bridge deploy（`nexus deploy [id]` / `nexus deploy [id] --source .`）；`--env preview` 的底层实现是 `nexus preview push <sandboxId> <dir>`；仅统一入口省略 `[dir]` 时补 `.`，底层 push 的 `<dir>` 仍必填。**两条底层命令仍可直接调用、未弃用**：preview 的生命周期操作（`create`/`update`/`logs`）本就必须走底层命令，统一入口不覆盖它们；`--env preview` 只做 push 路由，不创建或挑选沙箱，且拒绝生产专用选项（`--source`/`--framework`/`--prod-cmd`/`--branch`/`--no-wait`/`--max-self-heal-attempts`/`--force-rebuild`）而非静默忽略 |
> | **executor**      | `codingMode=local` → 本机 Agent；`codingMode=remote` → 在线 Agent coding；未知时由 Control Plane 项目记录选择                                                                                                                                                                                                                                                                                                                                                                                                                                                                       |
> | **Task Studio**   | 仅当用户明确发布已有代码变更/持久化代码活动的非空 Task 时使用 `nexus pipeline run <task-id> --target deploy`                                                                                                                                                                                                                                                                                                                                                                                                                                                                        |
> | **platform-ops**  | `nexus project deploy --platform-version <version>`；只管理 InsForge 平台版本，不承载应用源码                                                                                                                                                                                                                                                                                                                                                                                                                                                                                       |
> | **forbid**        | 跳过或代选部署模式、选定后仍用 AskQuestion/多选菜单改选部署目标或部署方式、`nexus project deploy` 代替 app-source、Jenkins、Docker/K8s、本地 build、`--no-wait`、固定 status 轮询                                                                                                                                                                                                                                                                                                                                                                                                   |
>
> `.insforge-nexus/production-deploy.lock.json` 与 `nexus current` 的顶层 `command` 必须是策略中性的 `nexus deploy`，不得无条件写成 `nexus deploy --source .`；`routing='source-snapshot'` 仅为兼容字段，真实来源由 `choicePolicy.deploySource` / 项目 `deployBranchMode/deployBranch` 决定。self-heal 执行体分叉才来自 `codingMode`；不得把 `codingMode` 重新引入为生产能力门禁。统一入口的 `mode` 行只决定进入预览还是生产分支，不改变两种模式各自的既有约束。
>
> **⛔ STOP — 收到统一 deploy 入口时（先定模式，再走对应分支）：**
>
> 0. **先定模式**：用户未指定模式时执行 §0.0.2 的二选一（固定文案 + 结构化提问，等待答复），不得代为默认；已明确「预览发布 / 生产发布」时跳过询问。选「预览发布」→ 进入 `🔒 PREVIEW INTENT LOCK` 与 §2，不执行下面的生产门禁；选「生产发布」→ 继续第 1 步。
> 1. **生产分支**：先按 `project-sync` 执行发布前仓库同步：保留并提交本地修改，获取并合并 `origin/main` 的远端/在线变更，推送后验证当前 `HEAD` 与 `origin/main` 一致；冲突、未提交、未推送或同步状态未知时停止发布。`nexus skill sync` 只同步技能库，不能通过此门禁。
> 2. 若要求远程 `main` 作为手工发布源，先运行 `nexus project update [id] --deploy-branch main --deploy-branch-mode manual`。配置变化会改变豁免 `runtimeFingerprint`，所以必须在配置后再读取 status/review，旧 fingerprint 不得沿用。
> 3. **MUST read** [`references/public-auth-admission.md`](references/public-auth-admission.md) 并完成 auth admission；该唯一流程负责安全二选一、静态豁免申请或 §16 托管 Portal SSO 接入。取消、未知、unavailable 或 branch/SHA/fingerprint/provenance 不匹配均停止。
> 4. admission 与 exact binding 通过后，manual 只运行 `nexus deploy [id]`，不得显式传 `--source`、`--branch`、`--framework`、`--prod-cmd`；auto/未配置运行 `nexus deploy [id] --source .`。默认 wait 并消费 `logsUrl` SSE，断线用 `?afterId=<id>` 续传。
> 5. `codingMode` 只决定同步方向和谁处理 `[hint]` / 代码 self-heal，不决定 source policy 或能否发布。manual 失败不得自动修改/重包本地源码；修复远程 branch 后重新同步并重做 auth 验证。
> 6. 仅明确发布非空 Task Studio task 时才运行 pipeline；启动前同样完成仓库同步与 auth admission，持久化代码活动来自 development user/assistant 会话或成功 commit/deploy，`conversationTurnCount` 在 phase 切换会归零，`hasPendingChanges=false` 也不能单独证明空任务。
> 7. 禁止 `nexus project deploy`、Jenkins、Docker/K8s 或本地 build 代替 app-source 发布；模式选定后不得再用 AskQuestion/多选菜单改选部署目标或部署方式，但不得因此跳过认证安全选择，也不得把模式选择与认证处置选择合并成一个菜单。

### 0.0 发布客户端自动兼容（先于具体发布动作）

- 始终优先使用项目 shim：`export PATH="$PWD/.insforge-nexus/bin:$PATH"`。不要在 prompt、脚本或 CI 中设置 `NEXUS_CLI_VERSION`；当前平台 shim 不接受该 override。
- 当前 CLI 对 `deploy`、`project deploy`、`pipeline run --target deploy`、`pipeline release` 会在鉴权前读取 Control Plane 推荐版本；运行版本较旧时自动用推荐 package/version/registry 重启原命令，并用 recursion guard 防止循环。
- 同一发布预检会按服务端 manifest 静默刷新完整 SKILL 库；`nexus deploy --source .` 还会在项目已声明 `@insforge-nexus/sdk` 时使用现有 npm/pnpm/yarn 升级 SDK；Task Studio pipeline 不修改本机依赖。
- `NEXUS_AUTO_UPGRADE=0` / `NEXUS_AUTO_UPGRADE_SDK=0` 只用于临时故障隔离，不得写入长期项目配置。
- 若日志为 `DIRECT_PUSH_SUCCEEDED` 后紧接 `mv: cannot move '.' to 'docker-build-ctx-*/./.': Device or resource busy`，判定为鲸云中已持久化的旧模板仍使用 `tarPath=.`。升级到当前 CLI/SKILL，并执行 `nexus deploy --source . --force-rebuild` 强制同步模板；当前控制面会传入 `.nexus-direct-push-artifact`，并在真实应用镜像构建完成后把 `Dockerfile-jenkins-local` 收敛为 `FROM <已构建镜像>` 的兼容层。不要修改业务源码或手工旁路 CCloud。

### 0.0.1 Agent 第一反应（禁止偏离）

收到上述 `DEPLOY INTENT LOCK` 后，先按 §0.0.2 定模式（用户未指定时），再进入本节；生产分支必须先读取并执行 `project-sync` 的“发布前仓库收敛门禁”，不得直接跳到 deploy：

```bash
export PATH="$PWD/.insforge-nexus/bin:$PATH"
# 先保留/提交本地修改，拉取并合并远端变更，推送并验证：HEAD == origin/main
# 需要远程 main 手工发布源时，先配置，再重新执行 auth status/review：
nexus project update [id] --deploy-branch main --deploy-branch-mode manual
nexus deploy [id]
# auto/未配置项目保持：nexus deploy [id] --source .
```

- 任一同步冲突、未提交文件、未推送提交、`HEAD != origin/main` 或同步终态未知都必须停止发布并保留诊断证据；禁止 `reset --hard`、强推或丢弃任一侧修改来“通过”门禁。
- 发布失败并完成代码修复后，先重新执行同一仓库同步门禁，再重试 source deploy 或 Task Studio pipeline。
- `ik_` 项目密钥可用于项目作用域操作；不要仅因发布就强制要求 `nx_` 或 `nexus auth login`。
- 本地编码由本机 Agent 自修复；在线编码由 Agent coding 自修复；manual branch 与 snapshot 均进入同一个 `prepareDeployRunner` / managed runner / `runDeployAgent` 生产链。
- 发布成功必须以 deploy SSE succeeded 终态、项目回写字段和生产 URL 健康检查共同确认。

### 0.0.2 部署模式二选一（统一入口，先于任何发布动作）

统一 `/nexus-app "部署发布…"` 入口**不预设模式**。用户没有明确说模式时，发布前先用宿主可用的结构化提问工具（`AskUserQuestion`、`AskQuestion` 或 `request_user_input`）给出下面两个选项，并**逐字**展示对应说明，然后等待答复：

> **预览发布**：支持内网访问（访问域名格式 `https://*.agi.exc.show`），承载平台为 E2B 沙箱网关，可以快速更新、部署，适合开发阶段需要快速验证迭代的系统（发布时间 < 5min），单次有效期最长 24 小时，过期 E2B 沙箱会自动休眠，休眠期间只要有用户请求会自动激活（延迟 < 100ms），如果休眠超过 30 天（期间无任何用户请求），则会自动回收，自动回收后需要重新预览发布才可以使用。
>
> **生产发布**：支持公网及内网访问（访问域名格式 `https://*.agi.cvte.com`），由于默认发布到公网，经安全管理要求必须经过代码安全审查才可以发布，承载平台为鲸云 CI/CD 系统，适合开发完成投入生产使用的系统（代码审查、构建发布时间 > 30min），无有效期限制，仅在用户删除项目时才进行资源回收（项目暂停不受影响）。

- **原文展示**：展示时去掉 Markdown 反引号，只保留域名本身；不得改写、缩写、补编说明或替换成自己的概括。
- **两个分支**：选「预览发布」→ 进入 `🔒 PREVIEW INTENT LOCK` 与 §2 dev-loop（复用优先，不经过生产门禁）；选「生产发布」→ 继续 §0.0.1 的发布前仓库收敛门禁、`references/public-auth-admission.md` 认证准入与 §17.1 source deploy。
- **不得代选**：取消、超时、空答复、未知值或工具异常时不得自动选择，必须停止并等待用户明确答复；宿主没有结构化提问工具时，只发送单轮明确文本列出上述两项，然后等待，不得在同一轮假定答案并继续。
- **不重复询问**：用户已明确「预览发布 / 生产发布」时跳过本步骤，直接进入对应分支——例如从预览 tour 复制的预览提示词、或用户明确说“部署到生产”。模式一旦选定，本次发布不得再用 AskQuestion/多选菜单改选部署目标或部署方式；重选只在用户明确要求时发生。
- **不是安全选择**：本节只是部署模式入口选择，**不是**认证处置选择；`references/public-auth-admission.md` §3 的安全二选一必须独立执行，两者不得合并为同一个菜单，也不得互相替代。

## 0. 「Deploy this project to production」— 最高优先级路由

### 0.1 项目配置驱动的统一 deploy bridge

普通应用源码统一经过同一个 deploy bridge 与 managed runner。CLI 先调用 `GET /api/v1/projects/:id/deploy/bridge`，仅返回 `{data:{deployBranchMode:'manual'|'auto',deployBranch:string|null}}`；不 GET 可能解密 API Key 的完整项目详情。GET 与 POST 沿用同一 project admin RBAC，并共用只读取部署配置、不读取密钥的 `readDeploySourcePolicy` helper；随后调用同路径 POST，POST/service 两次权威配置校验仍保留。`deployBranchMode=manual` 时，`nexus deploy [id]` 只提交 `{sourceMode:'project-branch',branch:'main',forceRebuild?:true}`，不上传或推送 snapshot，也不修改 auto/cleanup 配置；`auto`/未配置时保持 `nexus deploy [id] --source .` 打包上传。服务端在 route 与 runner handoff 前重读并匹配配置，拒绝 stale snapshot 或错配 branch。

| deploy source policy | 生产命令                       | 输入与约束                                                               |
| -------------------- | ------------------------------ | ------------------------------------------------------------------------ |
| `manual` + `main`    | `nexus deploy [id]`            | 仅远程 `main`；禁止显式 source/branch/framework/prod-cmd；失败不本地重包 |
| `auto` / 未配置      | `nexus deploy [id] --source .` | 保持本地 snapshot、可选诊断 label与既有 bounded self-heal                |

`codingMode=local|remote` 不改变上述 source policy，只选择用户/本机 Agent 或在线 Agent coding。manual 与 snapshot 都复用 `prepareDeployRunner`、managed runner、`logsUrl` SSE 和 `runDeployAgent` 生命周期。manual 经 bridge 显式传入 `sourceLifecycle:'preserve-configured-branch'`，跳过 `promoteProjectDeployedBranchToMain`、`recordSnapshotPromotionCompleted`，并返回 `snapshotCleanupReady=false`；仍保留 traffic lease、正常 deploy event、metadata 与成功终态。auto/Task 默认 `promote-snapshot` 不变；该内部参数不由 CLI 请求体指定，也不绕过认证。

### 0.1 发布前仓库收敛门禁（仅生产分支；app-source / app-pipeline 共用）

1. 读取 `project-sync`，确认当前项目 `codingMode`、Git 仓库根、目标 `origin/main` 与同步方式；不得用 `nexus skill sync` 代替项目源码同步。
2. 先保留本地修改：完成最小验证后提交所有应发布源码；不得 stash 后遗漏、`reset --hard`、强推或删除冲突文件。
3. local：按 `project-sync` 调用 `/sync` 准备/绑定仓库与一次性 push session；在 push 前 `git fetch origin main`，把 `origin/main` 合并或 rebase 到当前提交，解决冲突并重新验证，再 push `HEAD:main`。
4. remote：先保护在线工作区改动，再调用 `/sync {scope:"code"}` 拉取 GitLab 最新代码并等待 `project.sync.code.*` 终态；非 fast-forward 时手动 merge/rebase，完成验证后 push。
5. 发布前最后执行 `git fetch origin main`，要求工作树 clean，且 `git rev-parse HEAD` 与 `git rev-parse refs/remotes/origin/main` 完全一致。无仓库时先由 `project-sync` 完成建仓和首推。
6. 任一冲突、同步失败、凭证失败、远端 SHA 不一致或状态未知都 fail closed；保存命令、分支、SHA 与脱敏错误，不启动 `nexus deploy` / `nexus pipeline run`。

### 0.2 Task Studio 任务发布边界

`nexus pipeline run [task-id] --target deploy` 仅适用于 `codingMode=remote` 且已有代码历史的非空 Task Studio 任务：

- Task 应为 `accepted` / `published`，`hasCodeHistory=true`，不处于 requirements/design 等未产码阶段。
- 当前目录源码或普通 git 工作树发布使用项目 source policy 对应的 `nexus deploy`；manual 取远程 branch，auto/未配置取本地 snapshot，不得为此制造空 Task Studio task。
- stage 真值来自 `GET /tasks/:tid/pipeline-status` 与生产库 `coding.pipeline_stages`；`preview → code-review → commit → deploy` 仅为当前默认示例，必须服从实际 `dependsOn` 和 run snapshot。
- 当前生产 `commit.enabled=false` 表示隐藏手动阶段并由 runner 自动 commit，不表示跳过提交。
- `conversationTurnCount=0` 可能是 phase 切换后的计数归零；`hasPendingChanges=false` 也不能单独证明 Agent 工作区没有 review-fix 变更。

### 0.3 首次 CCloud 发布的绑定预检与错误分类

`ccloudAppId` 只是鲸云应用身份，不等于当前 control-plane 凭据已经能访问该应用。首次发布时 `ccloudTplId` / `ccloudVersionId` / `ccloudAppUrl` / `lastDeployedAt` 为空可以是正常的首次发布状态；但如果构建触发返回 `CCLOUD_APP_CONTEXT_MISMATCH`，或提示 “bound appId is outside the current credential or cluster context”，必须将其归类为 **CCloud 凭据/租户/集群上下文阻断**，而不是源码、框架或 Agent coding mode 问题。

- 先保留当前发布会话的连续证据：source deploy 的 operationId/logsUrl，或非空 Task Studio pipeline 的 run/operation/request 标识；并运行 `nexus project show --output json` 记录脱敏绑定字段。
- 保持原发布类型与 source policy：manual 重跑无 snapshot 参数的 `nexus deploy [id]`，auto/未配置重跑 snapshot 命令；非空 Task Studio task 重跑其 pipeline。不要通过空任务、convert 或另一条部署命令绕过阻断。
- 不要猜测式重复发布；先由平台运维通过 Admin/系统设置核对加密的 `system_settings.deploy.CCLOUD_CLI_TOKEN`（这是 canonical 凭据）及其 tenant/team/project/cluster 上下文。只有数据库查询成功且该行不存在时，才检查 deployment env 的 `CCLOUD_CLI_TOKEN` / `CCLOUD_API_KEY` bootstrap fallback；数据库行存在、显式为空或解密失败时不得用环境变量覆盖，也不要默认要求 K8s Secret 或重启 Pod。
- GitLab 推送、阶段前置和模板配置成功只证明准备完成，不能证明 CCloud 构建触发或生产发布成功。

### 0.4 应用发布与平台运维边界

| 路径             | 命令                                                                     | 用途                                         |
| ---------------- | ------------------------------------------------------------------------ | -------------------------------------------- |
| **app-source**   | manual：`nexus deploy [id]`；auto/未配置：`nexus deploy [id] --source .` | 普通应用源码发布；local / remote 通用        |
| **app-pipeline** | `nexus pipeline run [task-id] --target deploy`                           | 已有代码历史的非空 Task Studio 任务发布      |
| **platform-ops** | `nexus project deploy [projectId] --platform-version <version>`          | InsForge 平台版本部署/升级；不是应用源码发布 |

无 Jenkinsfile 不是阻断理由。禁止把 `currentVersion`、preview 状态或 `deploy-history` schema 错误当作切换到 Jenkins/K8s/docker build 的依据。

## 平台概念与编码模式（读前先了解）

> 本节解答「为什么只能内网访问」「本地编码 vs 在线编码有何不同」「预览发布与生产发布区别」等高频疑惑。技术命令细节见后续各 §。

### 网络安全与访问模型

基于安全考虑，以下三类地址**默认仅内网可达**；公网访问需先接入 VPN：

| 资源             | 说明                                                                 |
| ---------------- | -------------------------------------------------------------------- |
| **管理控制台**   | InsForge-Nexus 控制面（项目创建、系统设置、任务工作室等）            |
| **项目基础服务** | 各项目数据面（认证、S3 存储、数据库、AI 网关、边缘函数、消息服务等） |
| **预览发布地址** | E2B 沙箱预览 URL（见下文「预览发布」）                               |

项目完成测试验证并通过**安全审查**后，可部署到**鲸云**生产环境；鲸云发布的生产地址**支持公网访问**（见下文「生产发布」）。

### 本地编码

| 维度             | 说明                                                                                                                                                                |
| ---------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| **源代码位置**   | 用户本地开发环境                                                                                                                                                    |
| **编译与运行**   | 本地开发编译                                                                                                                                                        |
| **基础服务**     | 可调度 InsForge-Nexus **线上**基础服务（认证、S3 存储、数据库、AI 网关、边缘函数、消息服务）                                                                        |
| **预览发布**     | 支持快速预览发布（见「预览发布」）                                                                                                                                  |
| **生产发布前置** | 每次 app-source / app-pipeline 发布前都按 `project-sync` 收敛本地修改与 `origin/main`；只有要切换到在线编码或使用 Task Studio 时才额外执行 `/convert target=remote` |
| **Agent 自修复** | 预览发布、代码审查、代码提交、生产发布全过程由**本机 Agent** 执行异常自修复；相关操作须使用平台技能 **`/nexus-app`**（详见 §17）                                    |

### 在线编码

| 维度             | 说明                                                                                                                                                         |
| ---------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| **开发环境**     | 项目内置 **Agent Coding 节点**（预装 VS Code + Claude Code）                                                                                                 |
| **源代码位置**   | Agent Coding 节点内开发、编译                                                                                                                                |
| **基础服务**     | **无感**使用 InsForge-Nexus 线上基础服务（认证、S3 存储、数据库、AI 网关、边缘函数）                                                                         |
| **预览发布**     | 支持快速预览发布                                                                                                                                             |
| **生产发布前置** | 每次 app-source / app-pipeline 发布前都按 `project-sync` 收敛在线工作区与 `origin/main`；Task Studio 还要求 Agent Pod 健康、task 已产出代码并完成代码审查    |
| **Agent 调度**   | 审查/提交/预览可由 Agent Coding 节点内的 **Claude Code CLI** 调度；生产部署统一由 control-plane 执行（见 §3.0 / §17.3），Agent Pod 不持有 `CCLOUD_CLI_TOKEN` |

### 任务工作室

| 维度         | 说明                                                                                                                                                                                       |
| ------------ | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| **适用范围** | **仅在线编码项目**启用                                                                                                                                                                     |
| **依赖**     | 强依赖 **Agent Coding 节点**（预装 VS Code + Claude Code）                                                                                                                                 |
| **源代码**   | 在 Agent Coding 节点内开发、编译                                                                                                                                                           |
| **服务集成** | 开发中可使用系统设置（`/admin/system-settings#agent_integration`）预置的**快捷操作**，一键集成 InsForge-Nexus 线上基础服务（认证、S3 存储、数据库、AI 网关、边缘函数、消息服务）；详见 §15 |
| **发布管道** | 按流水线管道依次完成：**预览发布 → 代码审查 → 代码提交 → 生产发布**（阶段集合与顺序以 `coding.pipeline_stages` 配置为准，见 §3.0）                                                         |

### 预览发布

| 维度           | 说明                                                                                                                                                                                                                                                                               |
| -------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| **访问方式**   | **仅内网**（公网需 VPN）                                                                                                                                                                                                                                                           |
| **访问域名**   | `https://*.agi.exc.show`                                                                                                                                                                                                                                                           |
| **承载平台**   | **E2B 沙箱网关**（Firecracker 一次性沙箱，`ipzr*`）                                                                                                                                                                                                                                |
| **适用场景**   | 开发阶段快速验证迭代                                                                                                                                                                                                                                                               |
| **发布耗时**   | 通常 **< 5 min**（新建沙箱；复用已有沙箱 push 更快，见 §2.0）                                                                                                                                                                                                                      |
| **有效期**     | 单次最长 **24 小时**（`--timeout` 最大 1440 分钟）                                                                                                                                                                                                                                 |
| **休眠与唤醒** | 过期后 E2B 沙箱自动休眠（`auto_paused`）；休眠期间用户访问 URL 由 E2B `autoResume` 自动唤醒 VM。若唤醒后应用服务未恢复（如自托管 E2B 网关 autoResume 失效），control-plane 探活会在 60s/沙箱节流下自动重启 dev server 兜底；仍失败则需在预览页手动「激活」（fast-path 或快照重建） |
| **自动回收**   | 休眠后 **30 天内无任何用户请求**则自动回收；回收后需**重新预览发布**方可继续使用                                                                                                                                                                                                   |
| **命令入口**   | `nexus preview create / push / …`（路径①，见 §2）                                                                                                                                                                                                                                  |

### 生产发布

| 维度         | 说明                                                                                                                                                                                                                                                                                |
| ------------ | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| **访问方式** | **公网 + 内网**（默认发布到公网）                                                                                                                                                                                                                                                   |
| **访问域名** | `https://*.agi.cvte.com`（应用生产地址读取 `projects.ccloudAppUrl` / deploy `resultPayload.appUrl`；`externalUrl` 是 BaaS 数据面）                                                                                                                                                  |
| **安全门控** | 经安全管理要求，**必须先通过代码安全审查**方可发布                                                                                                                                                                                                                                  |
| **承载平台** | **鲸云 CI/CD** 系统（ccloud）                                                                                                                                                                                                                                                       |
| **适用场景** | 开发完成、投入生产使用的系统                                                                                                                                                                                                                                                        |
| **发布耗时** | 代码审查 + 构建通常 **> 30 min**（含鲸云镜像构建与健康检查，见 §14.1）                                                                                                                                                                                                              |
| **有效期**   | **无有效期限制**                                                                                                                                                                                                                                                                    |
| **资源回收** | 仅在用户**删除项目**时回收资源；**项目暂停不影响**已发布实例                                                                                                                                                                                                                        |
| **命令入口** | 普通 app-source 由项目 source policy 选择 `nexus deploy [id]`（manual）或 `nexus deploy [id] --source .`（auto/未配置）；非空 Task 的 app-pipeline 使用 `nexus pipeline run <task-id> --target deploy`；**platform-ops** 使用 `nexus project deploy --platform-version`（§3 / §17） |

### 模式对照速查

|                | 本地编码                    | 在线编码               |
| -------------- | --------------------------- | ---------------------- |
| 源代码         | 用户本机                    | Agent Coding 节点      |
| 任务工作室     | 不适用                      | 启用（管道编排）       |
| 生产发布 Agent | 本机 Agent + `/nexus-app`   | 节点 Claude Code CLI   |
| 代码审查       | 本机 skill（`code-review`） | 任务工作室 review 阶段 |
| 预览域名       | `*.agi.exc.show`（内网）    | 同左                   |
| 生产域名       | `*.agi.cvte.com`（公网）    | 同左                   |

---

## 0A. 前置条件（一次性）

> **当前平台客户端策略（2026-08-10）**：用户侧只允许第一方 `@insforge-nexus/cli@0.2.13-nexus.18` / `@insforge-nexus/sdk@0.2.13-nexus.18`，registry 固定为 `https://artifactory.gz.cvte.cn/artifactory/api/npm/cvte-npm-registry/`。禁止使用社区 `@insforge/*`、npmjs 默认源、`@latest` 或任意 `NEXUS_CLI_VERSION` override。

1. **Node.js ≥ 18** + `npx` 在 PATH。
2. **拿到** project id（UUID 或 slug）、data-plane `api_base_url`（每个项目独立，格式 `https://<slug>.<PROJECTS_BASE_DOMAIN>`，如 `https://myapp.projects.gz.cvte.cn`）、admin API Key（`ik_…`）。control-plane URL（CVTE 内部默认 `https://control.gz.cvte.cn`）在 BaaS 与 control-plane 不同 host 时**必须**通过 `--control-plane-url` 显式传入。
3. **CVTE Artifactory 网络可达**：`https://artifactory.gz.cvte.cn/artifactory/api/npm/cvte-npm-registry/`（virtual，自动代理 npmjs.org/taobao）。

---

## 1. 首次接入：`nexus link`（写 link + shim + 修 PATH 蒂）

> 这是**唯一**需要敲长 npx 的一次。之后的所有命令都走 shim 短调用。

```bash
npx --registry=https://artifactory.gz.cvte.cn/artifactory/api/npm/cvte-npm-registry/ \
    -p @insforge-nexus/cli@0.2.13-nexus.18 \
    nexus link \
      --project-id <uuid-or-slug> \
      --api-base-url https://<slug>.projects.gz.cvte.cn \
      --control-plane-url https://control.gz.cvte.cn \
      --api-key ik_xxxxxxxx
# 可选：--no-report 关链接上报
```

`nexus link` 会**原子地**：

1. 写 `.insforge-nexus/link.json`（含 `project_id` / `api_base_url` / `api_key` / `cli_registry`，schema 强制）。
2. 生成项目级 shim `.insforge-nexus/bin/nexus`（POSIX）+ `nexus.cmd`（Windows）；shim 固定拉取 `@insforge-nexus/cli@0.2.13-nexus.18`，并拒绝非 canonical CVTE Artifactory registry。
3. 把 `.insforge-nexus/bin/` 追加到仓库根 `.gitignore`（如存在）。
4. **探测 PATH 上是否存在 shadowing 的全局 `nexus`**（旧版 `npm i -g @insforge-nexus/cli`），若有：
   - 永远 stderr 警告（含旧版本号 + 项目 shim 路径）。
   - 默认 best-effort：`npm uninstall -g @insforge-nexus/cli` → `npm install -g --registry=https://artifactory.gz.cvte.cn/artifactory/api/npm/cvte-npm-registry/ @insforge-nexus/nexus-bootstrap@0.2.13-nexus.18`，让全局 `nexus` 自动 walk 上层 `.insforge-nexus/link.json` 转发到项目 shim。
   - 关掉自同步：`--no-global-sync` 或 `NEXUS_LINK_SKIP_GLOBAL_SYNC=1`（CI / sudo-less / 离线必备）。
5. 不带 `--api-key` + 也找不到 keychain/profile/env 时，TTY 下自动触发 Portal SSO 登录（非 TTY 仅打 hint，link 本身仍 exit 0）。

### 1.1 把 shim 暴露给当前 shell（三选一）

```bash
# macOS/Linux 当前 shell（一次性）
export PATH="$PWD/.insforge-nexus/bin:$PATH"

# macOS/Linux 团队推荐（direnv 自动）
echo 'PATH_add .insforge-nexus/bin' >> .envrc && direnv allow

# Windows PowerShell 当前会话
$env:Path = "$PWD\.insforge-nexus\bin;$env:Path"
```

之后 `nexus current` / `nexus metadata` / `nexus preview list` 直接短调用即可。

> 如果第 4 步装了 `@insforge-nexus/nexus-bootstrap`，**任何**子目录直接敲 `nexus <cmd>` 都会自动向上 walk 到含 `.insforge-nexus/link.json` 的目录并 exec 项目 shim——零 PATH 维护成本。

### 1.2 验证接入

```bash
nexus current      # 应打印 masked api_key + project_id
nexus metadata     # 走 BaaS /api/metadata，验证数据面凭据
nexus --version    # 应是 0.2.13-nexus.18（与控制面 sdk-snippets.ts CLI_PINNED_VERSION 一致）
```

### 1.3 解除接入

```bash
nexus unlink       # 删 .insforge-nexus/link.json + .insforge-nexus/bin/ + 软删除服务端 cli_links 记录
```

---

> **🔒 PREVIEW INTENT LOCK（`/nexus-app "预览发布当前项目，优先在已有沙箱上更新激活，如果发布失败请结合E2B 日志流进行项目代码修复后，再次进行预览发布"` 命中时，本节优先级 = ∞）**
>
> 命中来源包括：用户明确要求预览发布（含预览 tour 复制的提示词），以及在 §0.0.2 统一入口中选择「预览发布」后的执行分支。该分支不执行生产侧的仓库收敛门禁与 auth admission。
>
> - **reuse-first**：先执行 `nexus preview list --output json`；已有 `active` 沙箱时 `nexus preview push <sandboxId> .`，可恢复沙箱先 `nexus preview update <sandboxId> --state active --timeout 360` 再 push。
> - **create-only-on-explicit-new**：仅用户明确要求新建/换框架/`--force-new`，或确认无可复用沙箱时，才执行 `nexus preview create --source .`。
> - **diagnostics**：失败时消费 CLI SSE 的 `stage` / `error` / `cause` 与 E2B 日志；需要运行态日志时执行 `nexus preview logs <sandboxId> --follow`，修复项目代码后重跑原 push/create 路径，禁止盲目新建。

## 2. 路径①：预览沙箱 dev-loop（推荐 95% 场景）

> **全文已提取到 [`references/preview-devloop.md`](references/preview-devloop.md)**
> （沙箱创建/推送/复用决策/SSE 诊断/故障恢复/circuit breaker）。
> Agent 处理预览任务时直接读 reference 文件，避免主文档过大被截断。
> 关键决策树：用户说「创建预览 / create sandbox / push code」-> 默认 **ensure-preview**（复用优先，保持 previewUrl 不变 → 已分享的预览链接持续有效，避免链接反复变化）；
> 仅明确「新建 / 换框架 / `--force-new`」才 `create`（会换链接，使旧分享失效）。`create` 失败后 **MUST** 立刻 `preview list` 回落 `push`。

> **管道预览阶段（Task Studio pipeline）= control-plane 复用优先（13-13 §6.1.3）**：发布管道的 `preview` 阶段由 control-plane 在 `startPreviewOperation` 内自动决策——项目已有活跃沙箱时 **push 更新**（秒级、previewUrl 不变），无活跃沙箱或用户显式 `forceCreate` 时才 `create` 新建。管道 Agent **不自行** `nexus preview list`，只执行 taskInstruction 给定的 create/push 命令。本节 §2.0 的复用决策树适用于**交互式 dev-loop**（Agent 自驱）；管道场景的复用决策已下沉到 control-plane，Agent 无需参与。

## 3. 平台版本操作 `nexus project deploy --platform-version`

> 本节是 platform-ops，不是 app-source；是否允许执行由平台版本操作自身的 guard 决定。`--platform-version` 专用于 InsForge 平台版本，不能把裸 `--version` 当成部署版本。

适合：上 staging / production，需要可回滚、可审计。

### 3.0 发布管道前置强制（pipeline prerequisite gate）

> 命中关键词：`code-review`、`pipeline`、`PREREQUISITE_NOT_SATISFIED`、`--force`、`deploy 前置`、`dependsOn`。

**核心事实：** 对于 task-pipeline 项目（v2 在线编码 / remote-coding），deploy 门控按 `coding.pipeline_stages` 的 `dependsOn` **传递闭包**校验（生产库示例：`preview → code-review → deploy`；`commit` disabled 时不门控）。后端在 `POST /deployments` 与 task deploy 路由挂 `pipeline-prerequisites.ts`；**禁止**硬编码 `code-review → commit → preview` 顺序——以 `GET /tasks/:tid/pipeline-status` 为准。不满足时整条路由返回 **`422 PREREQUISITE_NOT_SATISFIED`** + `[hint]`，CLI 已知此 code 并会透传修复指令。

> **阶段顺序以配置为权威（CLAUDE.md 禁止硬编码）：** 上述 `code-review → commit → preview → deploy` 仅为默认配置示例——阶段集合、顺序、依赖、门控前置的真实来源是 `system_settings.coding.pipeline_stages`（admin 可在 `/admin/system-settings#agent_integration` 编辑），运行时通过 `GET /tasks/:tid/pipeline-status` 取真相快照。**禁止**假设某阶段一定 enabled / 一定在固定位置；一切以 `pipeline-status` 响应的 `order` 与 `complete` 为准。

**应用生产入口不在本节。** 普通 local/remote app-source 均使用 policy-aware `nexus deploy`；manual 读取远程 branch，auto/未配置读取本地 snapshot。本节仅描述 InsForge 平台版本升级/回滚。

**触发边界：** `nexus project deploy --platform-version` 仅触发平台版本操作。应用源码发布由统一 policy-aware deploy bridge 触发；Task Studio pipeline 仅处理已有代码活动的非空 Task。

**deploy 触发路径与门控边界：**

| 触发方式                                                        | 后端路由                          | 是否走 Task Studio 门控 | 说明                                                |
| --------------------------------------------------------------- | --------------------------------- | ----------------------- | --------------------------------------------------- |
| `nexus project deploy [id] --platform-version <version>`        | `POST /projects/[id]/deployments` | 平台版本操作            | 不承载 app-source；remote guard 防止误当 Task 发布  |
| Task Studio UI / `nexus pipeline run <task-id> --target deploy` | `POST /tasks/[tid]/pipeline-runs` | ✅                      | 仅非空任务；runner 校验 dependsOn 链                |
| `nexus project deploy <slug> --platform-version <ver>`          | `POST /projects/[id]/deployments` | ❌                      | 仅 InsForge 平台版本升级；不是 Task Studio 应用发布 |

**`PREREQUISITE_NOT_SATISFIED` 的样子（CLI 输出）：**

```
✗ Pipeline stage "Code Review" (code-review) must be completed before this deploy can run.
[hint] Run code-review first: open the task in Task Studio and complete the Code Review
       stage, then retry the same codingMode-specific deploy entry.
```

CLI 层 `formatHttpError` 已对 `PREREQUISITE_NOT_SATISFIED` 追加 `[hint]`，与后端透传的 hint 合并展示。

#### 3.0.1A Task Studio 非空任务的一行执行序列

目标：用户明确发布一个已有代码变更的 Task Studio 任务时，由 runner 完成发布管道末环。顺序必须以 `GET /tasks/:tid/pipeline-status` 的 `order` / `complete` 为准，下面是执行语义（**生产库示例**：preview → code-review → deploy；commit disabled → 自动 commit；一切以 pipeline-status 为准）：

1. **定位项目与任务**：确认项目为 `remote`，当前 Task Studio task 已进入 code-producing phase 且 `hasCodeHistory=true`；若项目为 local，返回 §17 的 local 路径，不要伪造 task。
2. **一行启动确定性管道**：`nexus pipeline run <task-id> --target deploy`（或 `POST .../pipeline-runs`）。**禁止** Agent 在 runner 外单独跑审查/commit/deploy/docker。**禁止 `--no-wait`**（交互式）；**禁止**用 `nexus pipeline status` 轮询代替日志流。
3. **Runner 内门控**（生产库示例）：preview（若未完成）→ code-review → 修复 critical/high fixable findings（默认 3 轮）→ commit disabled 时自动 commit/建分支 → deploy 最新分支。
4. **续传流式日志（必做，不得用 status 固定等待代替）**：默认 wait 下 CLI 消费 `GET .../pipeline-runs/<run-id>/logs` SSE（聚合 root + child，含 deploy `building`/`build-failure`/`runtime`/`runtime-anomaly`）；连接最长 5 分钟，断线后 `?afterId=<id>` 重连。`phase=waiting_child` 仅表示子 op 进行中。**运行态日志流（02-28 §16.2/§16.3）**：健康检查（`verifying`）期 `runtime` 步骤实时推送 POD 日志块（ccloud `app logs` 快照 + `stdoutEnable=false` 时 ES 兜底），`runtime-anomaly` 在 600s `CCLOUD_HEALTH_TIMEOUT` **之前**浮现 crash-loop `[hint]`；命中 crashLoop 时 runner **主动中止**健康等待并提前触发 `selfHeal(kind:"runtime")`（`self-healing` 步骤随即出现），无需盲等 600s。失败时按 `[hint]` 有界自修复。日志事件须按结构化字段（`status`/`step`/`reason`）匹配，禁止裸字符串匹配 `failed`（会误伤文件名/步骤名）；规则见 [`references/monitoring-guide.md`](references/monitoring-guide.md)。
   **重连进行中 run**：若用 `--no-wait` 启动、CLI 中断后重连、或想 attach 一个已在跑的 run，用 `nexus pipeline logs <runId> --task-id <tid> --follow`（对称 `preview logs`）——包装同一 SSE 端点，`--follow` 跨 5min 服务端 cap 重连至终态，`--afterId <id>` 从断点续传，`--ndjson` 供机器消费。
5. **发布部署**：runner 完成 deploy 后输出 code-review、构建、routing、verifying 与 canary 状态；仅 admin 可取消 run 或使用紧急覆盖，RBAC 由服务端强制。
6. **生产地址收尾**：部署终态成功后执行 `nexus project show <slug>` 或 `GET /api/v1/projects/:id`，输出 `ccloudAppUrl`（或 deploy `resultPayload.appUrl`）；`externalUrl` 是 InsForge BaaS 数据面，不能冒充应用生产地址。

失败处理原则：`PREREQUISITE_NOT_SATISFIED` 回到 `pipeline-status` 补前置；`code-review` findings 不能被 `--force` 绕过；`CCLOUD_BUILD_FAILED` / `CCLOUD_HEALTH_TIMEOUT` 进入 §17.3 自修复；预算耗尽或不可修复时 fail-fast 并展示 `[hint]`。

#### 3.0.1 Task Studio 任务发布调度策略

当用户明确说“发布这个 Task Studio 任务”时：先确认项目为 `remote` 且任务已有持久化代码活动，再按 §0.2 运行 `nexus pipeline run <task-id> --target deploy`。普通“部署当前项目到生产”统一走 policy-aware `nexus deploy`。

**子节点流程对照（Runner 真源，Agent 勿手操拆步）：**

| 子节点                    | 原有流程            | Runner / CP 实现                                            | Agent 职责                                                               |
| ------------------------- | ------------------- | ----------------------------------------------------------- | ------------------------------------------------------------------------ |
| `preview`                 | E2B 沙箱预览        | `startPreviewOperation`；`dependsOn` 门控                   | 仅当 runner 触发且失败时按 hint 自修复                                   |
| `code-review`             | 全量 diff 审查      | `startCodeReviewOperation` + `forceFullAudit`               | 不手跑审查；等 runner 产出 findings                                      |
| review-fix                | 修复高风险          | `startCodeReviewFixOperation`（仅 critical/high fixable）   | 不扩大 scope；fix 后 runner 强制复审                                     |
| `commit` disabled         | 自动提交/建分支     | `awaitAutoCommitWhenStageDisabled` → `maybeAutoStartCommit` | 禁止手点 commit 面板                                                     |
| deploy preparing          | Dockerfile 合规预检 | `checkProjectDockerfile`（03-06 §5.4.3）                    | 预检失败只修 Dockerfile + push，禁止本地 docker build                    |
| deploy building→verifying | 鲸云 6 步 SSE       | `runDeployAgent` / `startDeployOperation`                   | 读 `ccloudAppUrl` / `resultPayload.appUrl` 终态；构建失败走 §17.3 自修复 |

Runner 会按快照自动跑 enabled 阶段；`commit` disabled 时 review-clean 后 **自动 commit/建分支** 再 deploy。缺阶段时 runner/门控会返回 `[hint]`，按 hint 修复后 **重跑 pipeline run**（新 idempotency key），不要改用 Docker/K8s 旁路。

#### 3.0.2 admin `--force` 紧急绕过（仅限运维热修）

```bash
# 紧急热修场景：已确认前置未跑也不能等（生产事故、安全补丁）
nexus project deploy <slug> --platform-version <ver> --force
```

- `--force` 仅 **admin**（RBAC `requireProjectRole(..., "admin")`）可用；普通 member 传了也被 403/404 拦掉。
- UI 侧对应 `?force=true` query；versioned `/deployments` 路由对应 body `{ force: true }`。
- 绕过**不留隐蔽后门**——每次 `--force` 走正常 audit_log，留下"谁在何时强绕管道"的痕迹。
- **NEVER** 把 `--force` 当日常发布捷径。它只用于：① 生产事故热修、② 安全补丁、③ 前置阶段卡死但代码已审过的紧急上线。常规迭代请走完整管道。

### 3.1 触发部署（控制面 6 步编排，异步）

```bash
# 管道前置已满足的标准发布
nexus project deploy <slug> --platform-version <ver>

# 看历史 / 回滚
nexus project deploy-history <slug>
nexus project deploy-rollback <slug> --deployment-id <deployment-id> --yes
```

> `nexus project deploy --platform-version` 专用于 InsForge 平台版本。普通 app-source 以当前 source policy 对应的 `nexus deploy` operation SSE 终态为准；明确的 Task app-pipeline 以 `nexus pipeline run <task-id> --target deploy` 的 logs SSE 终态为准。

### 3.2 升级到新平台版本

```bash
nexus upgrade dry-run <slug>                   # --to 缺省 → 自动取 latest published 版本做兼容性预检
nexus upgrade run <slug> --to <ver>            # 实际升级（含自动备份）
nexus upgrade history <slug>                   # 查看升级历史
nexus upgrade rollback <slug> --to <ver> --yes # 回滚到目标版本（破坏性操作）
```

### 3.3 备份 / 还原（升级前主动 snapshot）

```bash
nexus backup create <slug> --label pre-upgrade-$(date +%Y%m%d)
nexus backup list <slug>
nexus backup restore <slug> --from <backup-id> --confirm RESTORE  # 整体替换，不可回退
nexus backup export <slug> <backup-id> --to ./backup.tar.gz
```

### 3.4 域名 / 凭据

```bash
nexus domain add <slug> app.example.com
nexus domain verify <slug> app.example.com
nexus domain set-primary <slug> app.example.com

nexus credential rotate-apikey <slug> --confirm <slug>
```

### 3.4 输出生产访问地址（deploy 终态后必做）

部署终态（source deploy 或 Task Studio pipeline 的 SSE `done { status: "succeeded" }`）后，**必须**向用户输出生产应用地址。deploy 的首次 `202` 响应只有 `{ operationId, logsUrl }`；最终地址取 SSE done result 或项目详情。

```bash
# 终态后二次确认三类地址
curl -H "Authorization: Bearer $TOKEN" https://control.gz.cvte.cn/api/v1/projects/<project-id>
nexus project show <slug>
```

**地址语义不可混用：**

- `ccloudAppUrl` / SSE `result.appUrl` = **生产应用地址**，形如 `https://{slug}.{APPS_BASE_DOMAIN}`，写入 `projects.ccloud_app_url`。
- `externalUrl` = InsForge / BaaS **服务地址**，写入 `projects.external_url`；不是鲸云生产应用地址。
- `activePreviewUrl` = E2B **预览地址**；不是生产地址。
- 若 deploy 已成功但 `ccloudAppUrl` 为空，**不要**臆造 URL；检查 SSE `routing`/`done`、`nexus project show` 与 `routing.APPS_BASE_DOMAIN` 配置。

### 3.5 项目环境变量（两套系统，不要混用）

项目有**两套独立的环境变量存储**，写入位置不同、用途不同、互不同步：

| 系统                    | 写入方式                                                                     | 存储位置                            | 用途                                         | 控制面板 UI 可见 |
| ----------------------- | ---------------------------------------------------------------------------- | ----------------------------------- | -------------------------------------------- | ---------------- |
| **控制面项目环境变量**  | 控制面板 UI `/projects/:slug/secrets` 或 `PUT /api/v1/projects/:id/env-vars` | 控制面 DB `projects.config.envVars` | 预览部署 / 正式部署 / 容器运行时自动注入     | ✅ 是            |
| **BaaS 数据面 secrets** | `nexus secret add KEY=VALUE`                                                 | BaaS 项目 DB `system.secrets`       | Edge Function 运行时读取（`Deno.env.get()`） | ❌ 否            |

#### 强制规则

- **MUST** 项目应用的环境变量（`DATABASE_URL`、`REDIS_*`、`PORTAL_*`、业务配置等）通过**控制面板 UI** `/projects/:slug/secrets` 页面管理，或调用 `PUT /api/v1/projects/:id/env-vars` 批量写入
- **MUST** 仅当项目使用 Edge Function 且函数代码需要 `Deno.env.get("KEY")` 读取时，才用 `nexus secret add KEY=VALUE` 写入 BaaS 数据面
- **NEVER** 用 `nexus secret add` 管理项目应用环境变量——写入的数据**不会**出现在控制面板 UI，也**不会**被预览部署 / 正式部署 / 容器运行时注入
- **NEVER** 期望两套系统自动同步——它们存储在不同数据库、使用不同加密密钥、由不同 API 管理

#### 控制面项目环境变量 API

```bash
# 读取（需 member 权限）
curl -H "Authorization: Bearer $TOKEN" \
  https://control.gz.cvte.cn/api/v1/projects/<project-id>/env-vars

# 批量写入（需 admin 权限，全量覆盖式）
curl -X PUT -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  https://control.gz.cvte.cn/api/v1/projects/<project-id>/env-vars \
  -d '{"envVars": [
    {"key": "DATABASE_URL", "value": "postgresql://...", "sensitive": true},
    {"key": "APP_ENV", "value": "production", "sensitive": false}
  ]}'
```

**保留前缀**：`INSFORGE_`、`POSTGRES_`、`JWT_`、`S3_`、`PGRST_`、`CONTROL_PLANE_`、`E2B_` 开头的 Key 被平台保留，PUT 时会被校验拦截。如果用户应用确实需要 `S3_*` 或 `JWT_*` 变量，需通过全局系统设置 `edge_functions.shared_env` 推送，或联系运维在平台侧注入。

#### 预览发布自动提取 `.env.*` → 项目环境变量

`nexus preview create` / `nexus preview push`（含 Task Studio 预览阶段、`--source .` 上传归档）后，控制面**自动**从上传的 tar.gz 归档中提取根级 `.env*` 文件，解析后映射到**控制面项目环境变量**（`projects.config.envVars`，即 `/projects/:slug/secrets` 页面）——**不是** BaaS `system.secrets`。该能力让预览/部署容器自动获得项目环境变量，无需逐条手录。

- **识别范围**：根级 `.env*` glob 匹配（`.env`、`.env.local`、`.env.development`、`.env.production`、`.env.preview`、`.env.development.local`、`.env.test` 等）；**排除** `.env.example` / `.env.sample` / `.env.template` / `*.example` 模板文件（占位值不导入）与 `.envrc`（direnv，非 dotenv）。深路径（如 `vendor/pkg/.env`）不提取。symlink 条目不跟随、不崩溃。
- **优先级**：dotenv 约定 `.env` < `.env.[mode]` < `.env.local` < `.env.[mode].local`，last-write-wins 合并。
- **写入语义**：新 key 直接写入（`sensitive=true`）；已存在且值不同的 key 生成**待审冲突**行，需在 `/projects/:slug/secrets` 页面 apply / dismiss（不静默覆盖用户已配值）。
- **过滤**：保留前缀（`INSFORGE_` 等 7 个）、platform-managed（`PORT`、`ACCESS_API_KEY`、`*_INSFORGE_BASE_URL` 等）、dangerous-runtime（`NODE_OPTIONS`、`*_PROXY`、`LD_PRELOAD` 等）键被跳过，不导入。
- **异步**：preview create/push 返回 202 后非阻塞 staging（archive 落 S3 + `project_env_var_imports` 行）→ 异步 worker 解析写入；secrets 页面 KPI 区显示「待审冲突数」「最近导入状态」。失败（如归档损坏）记 `failed` + `errorCode`，不阻塞预览本身。
- **部署侧不重复提取**：`deploy` 仅消费已沉淀在 `projects.config.envVars` 的值（`buildEnvJson` 解密注入），不从代码仓库二次提取；若项目从未跑过 preview 直接 deploy，`.env.*` 不会被自动导入——需先跑预览或在 secrets 页面手动配置。

> 与手动 `PUT /env-vars` 的区别：自动提取只新增 key 或生成冲突，**永不静默覆盖**既有值；手动 PUT 是全量覆盖（带 revision CAS）。两者都写入同一 `projects.config.envVars`，预览/部署/容器运行时自动注入。

#### BaaS 数据面 secrets（仅用于 Edge Function）

```bash
nexus secret add API_KEY=xxx        # 写入 BaaS system.secrets，仅 Edge Function 可读
nexus secret list                   # 列出 BaaS 数据面 secrets
nexus secret remove API_KEY --yes   # 删除 BaaS 数据面 secret
```

---

## 4. 版本/兼容性：固定第一方坐标与 capability gate

当前平台路径固定使用 `@insforge-nexus/cli@0.2.13-nexus.18` 和 canonical CVTE Artifactory。shim 不解析 `@latest`，也不接受 `NEXUS_CLI_VERSION` 覆盖；版本升级由平台统一发布并同步 Control Plane 元数据。

### 4.1 服务端旧 / CLI 新（`SERVER_TOO_OLD`）

```
✗ Command `nexus shared-service rotate-key` requires control-plane >= 0.7.0
  Current control-plane: 0.6.3 (https://control.gz.cvte.cn)
  当前平台不提供用户侧版本 override；请升级 Control Plane，或联系运维核对发布矩阵。
```

→ 找运维升级 control-plane。不要使用 `NEXUS_CLI_VERSION` 覆盖或切换到社区包；平台支持版本由 Control Plane 统一发布。

### 4.2 服务端新 / CLI 旧（`CLI_TOO_OLD`，`min_cli_version` 反向门禁）

→ 当前 shim 已固定为 `0.2.13-nexus.18`；如果有旧 link.json 残留报 `CONFIG_INVALID: link.json is missing cli_registry`，**重跑** `nexus link`。

### 4.3 CI / 灰度 / 离线复现

```bash
# 平台固定坐标（无需环境变量覆盖）
nexus project deploy <slug> --platform-version <ver>

# 跳过 .insforge-nexus/bin shim（外部 self-hoster / 纯 npx 习惯用户）
nexus link --no-shim ...
```

---

## 5. 故障恢复

### 5.1 `command not found: nexus`

PATH 没指向 `.insforge-nexus/bin/`，且未装全局 bootstrapper。回到 §1.1 任选一行；或重装：

```bash
npm i -g --registry=https://artifactory.gz.cvte.cn/artifactory/api/npm/cvte-npm-registry/ \
        @insforge-nexus/nexus-bootstrap@0.2.13-nexus.18
```

### 5.2 `nexus project show` / `nexus backup list` 报 `missing required argument 'id'`

PATH 上有 shadowing 的旧全局 `nexus`（pre-rev.9 装的 `@insforge-nexus/cli@0.1.57.x`）。

```bash
which nexus                                                # 应是 .insforge-nexus/bin/nexus 或 nexus-bootstrap
# 旧 CLI 的位置参数 <id> 必填；新 CLI 已从 link.json 取
```

→ 重跑 `nexus link`（默认会 uninstall 旧全局 + 装 bootstrapper）；或手动：

```bash
npm uninstall -g @insforge-nexus/cli
npm install -g --registry=https://artifactory.gz.cvte.cn/artifactory/api/npm/cvte-npm-registry/ \
                @insforge-nexus/nexus-bootstrap@0.2.13-nexus.18
```

### 5.3 `CONFIG_INVALID: link.json is missing cli_registry`

旧 link.json schema。`nexus link` 重生成（不向后兼容是设计选择）。

### 5.4 `nexus link` 未传 `--control-plane-url` 收到 hint

CLI 已自动从 `<api_base_url>/api/metadata` 取 `control_plane.url`。如果 control-plane 与 BaaS 不同 host 但 metadata 没暴露，需要显式 `--control-plane-url <url>` 重 link，否则 `project/backup/admin/...` 命令会打到错误 host（症状：HTML 404，见 §5.5）。

### 5.5 控制面命令报 `<pre>Cannot GET /api/v1/...</pre>` HTML 404

请求被发到 BaaS Express 而非 control-plane。CLI 会输出三行修复指引；按其执行 `nexus link --control-plane-url <correct-url>` 重 link。

### 5.6 `preview push` / `files patch` HTTP 500 / `INTERNAL_ERROR` / `aborted due to timeout`

CLI ≥ 0.2.0-nexus.x 会把服务端 envelope 的 `details.stage` + `details.cause` 打到 stderr；按 stage 分诊：

#### 5.6.1 `stage=wait-for-port` + `cause` 含 `Missing script: "dev"` / `Cannot find module` / `Failed to resolve`

→ **用户应用问题**，与控制面无关。`--source <dir>` 不是单一可跑应用（参 §2.1 前置条件表），或缺依赖、framework 不匹配。先在本地验证通过再 retry（Node: `npm run dev`、Python: `python3 main.py`、Go: `go run .`）。**不要**重试 / 切沙箱 / 报控制面故障。

#### 5.6.2 `stage=install-deps` / `extract` + 具体错误详情

CLI ≥ 0.2.0-nexus.x 的 SSE 错误帧 `done { status: "failed", error }` 包含服务端 stderr 详情（不再是仅 `exit status 1`）。常见关键词与修正见 §2.1.1 install-deps 分诊表。

**私有包 `@insforge-nexus/sdk` 解析失败**：2026-05-06 起所有 Node.js E2B 模板已预装该包到全局 npm 缓存，`npm install --prefer-offline` 自动从缓存安装无需联网。如果仍失败：

- 模板未重建 → 联系运维 rebuild 模板镜像（`deploy/e2b-templates/build-all.sh`）
- 私有包版本过新（模板缓存的版本滞后）→ 运维同步更新模板 `package.json` 中的版本号并 rebuild
- 沙箱出网全阻断（连 npmjs.org 缓存也不可用）→ 运维检查 `SANDBOX_INTERNAL_HOSTS_MAP` 是否覆盖了所需的 registry IP

#### 5.6.3 `stage=sandbox.create` + 429 / pool exhausted / concurrent sandbox

→ E2B 沙箱**瞬时池饱和**（错误码 `PREVIEW_SANDBOX_POOL_EXHAUSTED`）。等 30s 重试；持续出现联系运维扩容集群。**不要**与下方 5.6.3a 的组织配额触顶混淆。

#### 5.6.3a `PREVIEW_QUOTA_EXCEEDED` / 组织沙箱运行时配额触顶

→ 月度沙箱 vCPU·时已达套餐上限（错误码 `PREVIEW_QUOTA_EXCEEDED`）。**不要**盲目重试或仅删 preview 碰运气。

- **控制台**：打开 `/settings/usage` → 「申请扩容」→ 资源选「沙箱运行时（vCPU·hour）」
- **CLI**：`nexus org quota request --resource sandbox_runtime_hours --value <target>`
- 服务端 `error.message` 已内嵌 `[hint] Open /settings/usage …`；Agent 直接引导用户走扩容闭环，勿转报控制面故障

#### 5.6.3b `QUOTA_EXCEEDED` / 组织项目数或其它容量触顶

→ 项目数、存储等组织级限额触顶（如 `POST /api/v1/projects` 返回 403）。

- **控制台**：`/settings/usage` → 「申请扩容」
- **CLI**：`nexus org quota request`（`nexus org quota show` 查看当前用量）
- 所有 UI / CLI / SDK 消费方统一以 `/settings/usage` 为扩容入口（见 `02-04-billing-capacity.md` §6.1）

#### 5.6.4 `stage=sandbox.create` + template fetch / registry timeout

→ 模板镜像拉取失败（错误码 `PREVIEW_TEMPLATE_FETCH_FAILED`）。E2B 私有 registry 瞬时故障，重试一次；持续出现检查 E2B 集群 registry 状态。

#### 5.6.5 `stage=write-files` + archive too large

→ 上传包超限。`nexus preview create --source` 会自动排除 `node_modules/.git/dist/build/.next` 常见大目录；如仍超限检查 `.gitignore` 或加 `.nexusignore` 精简。

### 5.7 Vite: `Failed to resolve import "..." Does the file exist?`

沙箱缺该模块——一定是 push 漏了文件或路径写错。

- 修复：`nexus preview push <sandboxId> .` 整目录覆盖一次。
- 预防：小 feature 尽量复用既有 `src/lib/*` 文件，少新增模块文件，减少"漏一个就炸链路"的面。

### 5.8 改了 `tsconfig*.json` 后看到 `changed tsconfig file detected` + 全量重载

正常，等 Vite 自己重启完。

### 5.9 401 / `AUTH_FAILED` / `MISSING_TOKEN`

```bash
nexus auth login --api-base-url https://control.gz.cvte.cn   # Portal SSO（/cli/sso），自动开浏览器
nexus auth whoami
```

> ⛔ **一次性验证码（device-code）流程已下线**：`https://<control-plane>/cli/auth?user_code=…` 打开的是 Nexus Copilot 窗口，不能完成 CLI 授权。CLI 登录统一走 Portal SSO 的 `/cli/sso?login_id=…`；服务端对 `mode:"device"` 请求也只返回 Portal SSO 链接。不要再引导用户打开 `/cli/auth` 或输入人工验证码。

或检查 `~/.nexus/config.toml` 的 default profile 是否被覆写；非 TTY/CI 必须显式 `NEXUS_TOKEN=<bearer>` 注入。

### 5.10 `LOGS_AWS_NOT_CONFIGURED` 500（`nexus logs <stream>`）

self-host 实例 AWS 凭据失效但 BaaS 选了 CloudWatch provider。让 ops 在 system-settings 设 `LOGS_PROVIDER=local`，或清掉 stale `AWS_ACCESS_KEY_ID/AWS_SECRET_ACCESS_KEY`。

### 5.11 `npx`/`npm` 阶段 `E401`（`npm error code E401`，`nexus link` 尚未执行）

症状：跑长 npx 接入命令直接报 `npm error code E401 / Incorrect or missing password / your saved credentials are probably out of date`，`nexus` 二进制**根本没启动**。这是 **npm 拉包层**的认证失败，不是 nexus CLI/API 的 401（后者见 §5.9）。

根因：`~/.npmrc` 给 `@insforge-nexus` scope 配了一条**已过期/被吊销**的 `_authToken`。npm 把失效 token 作为 Bearer 发出，Artifactory 直接返 401、**不会回退匿名读取**——即使 `cvte-npm-registry` 本身支持匿名读取。

> scope 优先级陷阱：`~/.npmrc` 的 `@insforge-nexus:registry=…/cvte-npm-registry/` 必须固定为平台 virtual registry；它会**覆盖**命令行 `--registry`，防止 scoped 包漂移到 hosted 或社区仓，所以 scoped 包本身始终走 `cvte-npm-registry`；`--registry` 只管 unscoped 的传递依赖。

定位（不动 `~/.npmrc` 即可对照复现）：

```bash
# A) 带当前 ~/.npmrc → 复现 E401
npm view @insforge-nexus/cli version \
  --registry=https://artifactory.gz.cvte.cn/artifactory/api/npm/cvte-npm-registry/

# B) 绕过 ~/.npmrc → 成功（证明 token 是元凶）
npm view @insforge-nexus/cli version \
  --registry=https://artifactory.gz.cvte.cn/artifactory/api/npm/cvte-npm-registry/ \
  --userconfig=/dev/null
```

修复（任选其一）：

```bash
# 方案 A（最省事）——删掉 ~/.npmrc 里失效的 _authToken 行，回落匿名读取
#   两个仓都匿名可读；发布用 CVTE_NPM_TOKEN 走独立临时 npmrc，不受影响

# 方案 B ——重新登录刷新 token
npm login --registry=https://artifactory.gz.cvte.cn/artifactory/api/npm/cvte-npm-registry/
```

> 顺带：`./deploy/release.sh --publish …` 启动期会自检此情形并 `warn`（不阻断发布），看到该 warn 就是这条病因。

---

## 6. CI / Agent 接入要点

```bash
# 1) link 用 --no-global-sync + --no-shim（容器内不需要 shim、跳全局同步）
NEXUS_LINK_SKIP_GLOBAL_SYNC=1 \
npx --registry=https://artifactory.gz.cvte.cn/artifactory/api/npm/cvte-npm-registry/ \
    -p @insforge-nexus/cli@0.2.13-nexus.18 \
    nexus link --project-id $PROJECT_ID --api-base-url $API_BASE_URL --api-key $API_KEY \
               --control-plane-url ${CONTROL_PLANE_URL:-https://control.gz.cvte.cn} \
               --no-shim --no-global-sync --no-report

# 2) 使用平台固定版本，输出 JSON 喂下游
# Node.js:
npx --registry=https://artifactory.gz.cvte.cn/artifactory/api/npm/cvte-npm-registry/ -p @insforge-nexus/cli@0.2.13-nexus.18 nexus preview create \
    --source . --framework react --timeout 360 --output json | jq -r '.sandboxId' > .sandbox-id
# Python:
npx --registry=https://artifactory.gz.cvte.cn/artifactory/api/npm/cvte-npm-registry/ -p @insforge-nexus/cli@0.2.13-nexus.18 nexus preview create \
    --source . --framework python --timeout 360 --output json | jq -r '.sandboxId' > .sandbox-id
# Go:
npx --registry=https://artifactory.gz.cvte.cn/artifactory/api/npm/cvte-npm-registry/ -p @insforge-nexus/cli@0.2.13-nexus.18 nexus preview create \
    --source . --framework go --timeout 360 --output json | jq -r '.sandboxId' > .sandbox-id

# 3) 异步任务等待
nexus task wait $(cat .task-id) --timeout 5m
```

要点：

- `--no-shim` + `--no-global-sync` 双关 → CI 容器不污染、纯 npx 形态。
- 始终 `--output json`；解析用 `jq`，不要正则 table 输出。
- 异步部署/升级/还原必须 `nexus task wait`，否则下游步骤拿到 `queued` 就跑容易飘。
- 每条命令都使用固定的第一方包坐标和 canonical registry；不要设置 `NEXUS_CLI_VERSION`，平台 shim 会拒绝任意版本覆盖。

---

## 7. 验收清单

### 7.1 首次接入

- [ ] `npx … nexus link …` 一次成功；stderr 无未读警告
- [ ] `.insforge-nexus/link.json` 含 `cli_registry` 字段，`.insforge-nexus/bin/nexus` 可执行
- [ ] `which nexus` 指向 `.insforge-nexus/bin/nexus` 或全局 bootstrapper（不是旧 `@insforge-nexus/cli`）
- [ ] `nexus current` 显示正确 project_id；`nexus metadata` 200

### 7.2 沙箱 dev-loop

- [ ] 本地验证通过（Node: `npm run build` / Python: `pip install -r requirements.txt && python3 main.py` / Go: `go build .`）
- [ ] `nexus preview create --source .` 返回 `sandboxId` + `previewUrl`（Python/Go 需显式 `--framework`）
- [ ] 浏览器打开 `previewUrl`，关键路由烟雾测试通过
- [ ] 任一文件改动 → `nexus preview push <sandboxId> .` → 浏览器手动刷新可见

### 7.3 应用生产发布

- [ ] 发布前已按 `project-sync` 收敛本地修改与远端/在线变更；工作树 clean，且当前 `HEAD` 与 `origin/main` 一致
- [ ] 已按 [`references/public-auth-admission.md`](references/public-auth-admission.md) 完成同步后认证准入；`unavailable`、待审批或 exact binding 不一致时停止
- [ ] 普通应用源码发布使用当前 source policy 对应的 `nexus deploy`，并保持 deploy SSE 到 succeeded 终态
- [ ] 只有发布已有代码历史的非空 Task Studio task 时才使用 `nexus pipeline run --target deploy`；启动前同样通过仓库同步门禁
- [ ] `nexus project show` 显示预期 `ccloudAppUrl`；需要核对 BaaS 数据面时另行检查 `externalUrl`，不能将其当作应用生产地址
- [ ] 关键路由 / 数据面（`nexus db tables` / `nexus storage` / `nexus functions invoke`）正常

---

## 8. 不在范围 / 反模式

- ❌ **`@insforge/cli`**（社区版）— 不要在 Nexus 控制面 / 预览上用；upstream-guard 会拒绝。
- ❌ **`api.insforge.dev`** SaaS 端点 — Nexus 默认拒绝，除非 `--allow-saas`。
- ❌ **`fetch-docs` / `download-template` / `create-deployment`**（社区 MCP 工具）— Nexus `nexus mcp serve` 不暴露这些。
- ❌ **手写 `scripts/preview-sync-batch.mjs` 风格的逐文件 PATCH 循环** — 用 `nexus preview push` 一行解决。
- ❌ **预览创建失败后无条件重试 `preview create`** — 每次失败都会遗留 `error` 沙箱占用配额；先读 SSE error 定位根因，**install/dev 命令需修正时在原沙箱恢复——`nexus preview retry <sandboxId> --install-cmd "…"`（error 态）/`nexus preview reinstall <sandboxId> --install-cmd "…"`（active 态），不得新建沙箱**；retry/reinstall 同沙箱恢复**不计入** circuit breaker；累计 ≥ 3 次 **create** 失败必须停止并报告用户。
- ❌ **忽略已有活跃沙箱直接 `preview create` 新建** — 日常迭代应复用最近活跃沙箱（`push`），新建仅限首次发布或需要切换框架/环境的场景。**管道预览阶段已默认复用优先**（control-plane 在 `startPreviewOperation` 内自动 push 到活跃沙箱，13-13 §6.1.3）；仅当用户显式 `forceCreate` 或无活跃沙箱时才新建。交互式 dev-loop 场景 Agent 仍须按 §2.0 决策树自行复用——复用 = 已分享的预览链接（previewUrl）保持不变，新建会换链接使旧分享失效。
- ❌ **find-and-replace 跨多文件** — 控制面侧用 `gitnexus_rename`；CLI 侧不存在等价工具，只在单文件内做。
- ❌ **跳过 `nexus task wait` 的异步部署链路** — 所有写操作 saga 都是异步的，`queued` 不代表完成。
- ❌ **用 docker build / K8s / Jenkins 旁路应用发布** — local / remote 普通应用源码发布都必须走 policy-aware `nexus deploy`；Dockerfile 是受控构建输入，不是发布入口
- ❌ **把 `nexus project deploy` 当应用源码发布** — 它只承载 platform-ops；普通源码用当前 source policy 对应的 `nexus deploy`，明确发布非空 Task 才使用 pipeline。`--force` 不能绕过 readiness/dependsOn。

---

---

## 9. 通用约定（命令签名 / 退出码 / 全局 flag）

```
nexus <group> <verb> [target] [--flags]
```

- 全局 flags：`--profile <name>`、`--api-base-url`、`--api-key`、`--output json|yaml|table`、`--watch`、`--yes`、`--allow-saas`、`--quiet`、`--debug`。
- 异步操作返回 `{ "task_id": "...", "status": "queued" }`，配合 `nexus task wait <id> --timeout 5m` 阻塞至终态。
- 退出码：`0` 成功；`10` SaaS 隔离阻断；`20` 鉴权失败；`30` 参数/配置校验失败；`40` 网络/超时；`50` API 错误；`60` 用户取消。
- 危险操作默认要求确认；不同命令必须使用各自声明的确认参数：
  - 支持 `--yes`：`project delete <slug>` / `backup delete` / `upgrade rollback`；非 TTY 必须显式传入，缺失时返回 `CONFIG_INVALID` / exit 30。
  - typed confirmation：`backup restore --confirm RESTORE`；`domain remove --confirm <fqdn>`；`credential rotate-* --confirm <slug>`；`admin encryption-rotate --confirm ROTATE-ENCRYPTION`；`admin upgrade-campaigns abort/retry --confirm <id>`。这些操作不接受 `--yes` 替代。
  - `admin shared-services restart` 当前直接执行且无确认 flag；调用前必须明确目标服务，不能虚构 `--yes`。
- 写请求自动注入 `X-Client: nexus-cli/<version>` / `X-Request-Id: <uuid-v4>` / `X-Cli-Profile` / `X-Cli-OS`，命中 control-plane `audit_log.source='cli'`；本地可选 `~/.nexus/history.jsonl` 仅记录 `cmd/exit/request_id/duration_ms`，**不**记参数与响应体。

---

## 10. 命令矩阵速查（按 group）

> 每条命令对齐一个原子 REST endpoint 或 saga；签名一旦发布即为契约。本表是 Nexus 0.2.13-nexus.18 的稳定切面，新增/废弃命令以本 skill 后续 bump 为准。

### 10.1 认证与配置（`auth` / `config`）

| 命令                                                           | 端点 / 行为                                                                                                                                           |
| -------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------- |
| `nexus auth login --api-base-url <cp-url>`                     | `POST /api/v1/auth/cli/start` → Portal SSO（`/cli/sso?login_id=…`）→ 轮询 `cli/poll` 拿 `nx_*` 写 keychain；**永远连自托管 control-plane**，不指向 `api.insforge.dev`。一次性验证码流程已下线，`/cli/auth?user_code=…` 不可用 |
| `nexus auth logout` / `whoami`                                 | 删 profile token / `GET /api/v1/auth/me`                                                                                                              |
| `nexus auth token create --scope <s> --name <n> --expires 90d` | `POST /api/v1/auth/tokens`，scope ∈ `tenant.read/write/admin` / `platform.admin`                                                                      |
| `nexus auth token list / revoke <id>`                          | PAT 管理（落 `api_keys` 表，`source=cli-pat` 审计）                                                                                                   |
| `nexus config set <k> <v>` / `use-profile <name>` / `show`     | 写/切换/展示 `~/.nexus/config.toml`（脱敏）；`NEXUS_CONFIG_PATH` env 可重定向路径                                                                     |

### 10.2 组织与项目生命周期（`org` / `project`）

| 命令                                                                                                                                | 端点                                                                                                                                    |
| ----------------------------------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------- |
| `nexus org list / create / show / members add / members remove / quota show / quota request`                                        | `GET/POST /api/v1/organizations[/...]`；`org create` 是公开自助注册端点（admin 密码 ≥ 8 字符）                                          |
| `nexus project list / create / show / provision-status / retry-provision / pause / resume / delete --yes / activities / containers` | `/api/v1/projects[/...]`；create 触发 6 步编排（见 §13）                                                                                |
| `nexus project deploy <slug> --platform-version <v>` / `deploy-history` / `deploy-rollback --to <id>`                               | `/api/v1/projects/[id]/deployments[*]`                                                                                                  |
| `nexus upgrade run <slug> --to <ver>` / `upgrade dry-run [--to <ver>]` / `upgrade history` / `upgrade rollback --to <ver> --yes`    | `/api/v1/projects/[id]/upgrade[*]`；`dry-run --to` 缺省时 CLI 调 `/versions?limit=1` 取 latest published                                |
| `nexus version list / show / self-check`                                                                                            | `/api/v1/versions[*]` + BaaS `/api/metadata`；self-check 比对 `cli.version` vs PACKAGE_VERSION，drift → stderr `WARN cli-version-drift` |

### 10.3 备份 / 域名 / 密钥 / 环境变量（`backup` / `domain` / `secret` / `credential`）

| 命令                                                                                                 | 端点                                     | 说明                                                                                             |
| ---------------------------------------------------------------------------------------------------- | ---------------------------------------- | ------------------------------------------------------------------------------------------------ |
| `nexus backup list/create/show/restore/delete/export <slug>` + `backup schedule set/show --cron <c>` | `/api/v1/projects/[id]/backups[*]`       | export 走预签名 URL 流式下载                                                                     |
| `nexus domain list/add/verify/status/remove/set-primary <slug> [<fqdn>]`                             | `/api/v1/projects/[id]/domains[*]`       | —                                                                                                |
| `nexus secret list / add KEY=VALUE / remove KEY --yes`                                               | BaaS `/api/secrets[*]`                   | ⚠️ 写入 **BaaS 数据面** `system.secrets`，仅 Edge Function 可读；**不是**项目环境变量（见 §3.4） |
| `nexus credential rotate-apikey/rotate-jwt <slug> --confirm <slug>` / `credential show <slug>`       | `/api/v1/projects/[id]/credentials[*]`   | —                                                                                                |
| （控制面板 UI）`/projects/:slug/secrets` 页面                                                        | `GET/PUT /api/v1/projects/[id]/env-vars` | 项目级环境变量，预览 / 部署 / 容器运行时自动注入（见 §3.4）                                      |

### 10.4 数据面（`db` / `storage` / `functions` / `logs` / `current` / `metadata`）

| 命令                                                        | 端点 / 备注                                                                                                                                            |
| ----------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------ |
| `nexus db tables` / `db query --sql "..." [--unrestricted]` | BaaS `GET /api/database/tables` / `POST /api/database/advance/rawsql[/unrestricted]`                                                                   |
| `nexus db import <file> [--table <t>]`                      | `POST /api/database/advance/import`（multipart：`file` + 可选 `table`）                                                                                |
| `nexus storage upload <file> --bucket <b> [--key <k>]`      | `PUT /api/storage/buckets/:bucket/objects/:key`（multipart `file`）；`--bucket` **必填**                                                               |
| `nexus storage download <bucket> <obj> --to <path>`         | `GET .../objects/:key`，原始字节流                                                                                                                     |
| `nexus functions invoke <name> --data <json>`               | `POST /functions/:name`（无 `/api` 前缀，由 Deno-runtime 反代）；命中 Deno 根 `{service:"deno"}` 时改抛 `NOT_FOUND` 提示先 `functions list` / 部署函数 |
| `nexus logs <stream> [--limit N] [--before <iso>]`          | `GET /api/logs/:stream`；`insforge.logs` / `postgres.logs` 等；`--tail` 已废弃，仅作 `--limit` 别名                                                    |
| `nexus current`                                             | 本地读 `.insforge-nexus/link.json`，**不**发请求                                                                                                       |
| `nexus metadata`                                            | BaaS `GET /api/metadata`，schema 元数据                                                                                                                |

### 10.5 平台管理（`admin`，需 `px_` 平台管理员 token）

> ⚠️ **Capability gate**：下表标注 `(requires control-plane >= X.Y.0)` 的命令在旧版控制面会返回 404 / `SERVER_TOO_OLD`（参 §11.1）；自查阶段用 `nexus admin --help` 看实际可用切面，或先 `nexus version self-check` 比对服务端 `cli.version` 与 capability 矩阵，不要把"旧版没该命令"误判为运维故障。

| 命令                                                                                                            | 端点                                                                                                                                                    |
| --------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `nexus admin system-settings list/get <k>/set <k> <v>/apply --to <slug?>`                                       | `/api/v1/admin/system-settings[*]`                                                                                                                      |
| `nexus admin task-queue list / retry <id>`                                                                      | `/api/v1/admin/task-queue[*]`                                                                                                                           |
| `nexus admin shared-services list / restart <name>`                                                             | `/api/v1/admin/shared-services[*]` (requires control-plane >= 0.7.0; pre-0.7 returns 404)                                                               |
| `nexus admin model-gateway routes` / `smtp test --to <email>` / `encryption-rotate --confirm ROTATE-ENCRYPTION` | 各 `/api/v1/admin/...`                                                                                                                                  |
| `nexus admin terminal grant <slug> --user <id>`                                                                 | `POST /api/v1/admin/terminal/grant`                                                                                                                     |
| `nexus admin db-roles repair [--slug <s...>] [--dry-run]`                                                       | `POST /api/v1/admin/db-roles/repair`；缺省修全部 active 项目                                                                                            |
| `nexus admin operations list / cancel <id>`                                                                     | 跨实例 saga 列表与取消 (requires control-plane >= 0.7.0; pre-0.7 returns 404)                                                                           |
| `nexus admin upgrade-campaigns list/create/show/pause/resume/abort/items/retry`                                 | abort 强制 `--confirm <id>`，retry 同样；`create --to <ver> [--projects <csv>] [--strategy ...]` (requires control-plane >= 0.7.0; pre-0.7 returns 404) |
| `nexus admin quota-requests list [--status .../approve <id>/deny <id> --reason <text>`                          | deny 必填 `--reason`（写 `decisionNote` 入审计）                                                                                                        |
| `nexus admin obs overview/trends --metric <m>/alerts [--severity .../logs search ...`                           | metric ∈ {deployments,backups,upgrades}；logs search `--limit ≤500` 客户端强制                                                                          |
| `nexus admin projects list [--state ...] [--org <slug>] / show <id>`                                            | 跨租户视图（与 `nexus project list` 仅当前 org 区分）                                                                                                   |

### 10.6 任务 / 审计 / Webhook / Preview / MCP

| 命令                                                                                                           | 端点                                                                                                                                                                                                                                                                             |
| -------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `nexus task show <id>` / `wait <id> --timeout 5m` / `cancel <id>`                                              | `/api/v1/tasks[*]`                                                                                                                                                                                                                                                               |
| `nexus audit query --project <s> --since 7d`                                                                   | `/api/v1/audit-log`                                                                                                                                                                                                                                                              |
| `nexus webhook list/add/test <slug>`                                                                           | `/api/v1/webhooks[*]`                                                                                                                                                                                                                                                            |
| `nexus preview create [<slug>] [--source <dir>] [--framework <fw>] [--branch <b>] [--timeout <m>]`             | `POST /api/v1/projects/[id]/previews`；`--framework` 缺省按 `<cwd>/package.json` 推断 Node.js 框架（next/nuxt/vue/svelte/react/express），或从 `requirements.txt`/`pyproject.toml` 推断 `python`，从 `go.mod` 推断 `go`；`--timeout` 仅接受 `15/30/60/120/240/360/720/1440` 分钟 |
| `nexus preview list <slug>`                                                                                    | `GET .../previews`                                                                                                                                                                                                                                                               |
| `nexus preview update [<slug>] <sandboxId> [--state running\|paused\|active] [--timeout <m>]`                  | `PATCH .../previews/:sandboxId`（`--state` → body `{action: pause\|resume}`）                                                                                                                                                                                                    |
| `nexus preview reinstall <sandboxId> [--install-cmd …] [--dev-cmd …]`                                          | 沙箱内重装依赖 + 重启 dev server，幂等；`--install-cmd`/`--dev-cmd` 覆盖用于切换 registry/包管理器（同沙箱恢复，不新建）                                                                                                                                                         |
| `nexus preview retry [<slug>] <sandboxId> [--install-cmd …] [--dev-cmd …]`                                     | `PATCH .../previews/:sandboxId` `{action:"retry", installCmd?, devCmd?}`；在 **同一 error 态沙箱** 上重连保留的 VM 重跑 install→start→wait-for-port，**不新建沙箱**；返回 202+operationId，`nexus preview logs <id> --follow` 跟踪                                               |
| `nexus preview push [<slug>] <sandboxId> <dir>`                                                                | `PATCH .../previews/:sandboxId/files`，整目录 tar 后批量推送（事务）                                                                                                                                                                                                             |
| `nexus preview files patch [<slug>] <sandboxId> --file <path> --content @local.txt`                            | 同上 endpoint，单文件热更（`@` 前缀读本地 UTF-8）                                                                                                                                                                                                                                |
| `nexus preview logs [<slug>] <sandboxId> [--follow] [--max-duration <s>]`                                      | `GET .../previews/:sandboxId/logs` SSE；不带 `--follow` 排空 tail 后退出，服务端单连接 5min 上限                                                                                                                                                                                 |
| `nexus preview delete <id> --yes`（顶层）/ `nexus preview delete <slug> <sandboxId> --yes`（项目作用域，推荐） | `DELETE /api/v1/previews/[id]` 或 `.../projects/[id]/previews/:sandboxId`                                                                                                                                                                                                        |
| `nexus project deploy [projectId] [--platform-version <v>] [--force]`                                          | `POST /api/v1/projects/[id]/deployments`；平台运维入口，不是应用源码发布；`--platform-version` 是 InsForge 平台版本                                                                                                                                                              |
| `nexus mcp install --client claude-code` / `uninstall` / `status` / `serve`                                    | 本地 MCP client 配置；`mcp install` 强制读 `.insforge-nexus/link.json`，拒 `--env` 旁路                                                                                                                                                                                          |

> 上述命令在 control-plane / preview 路径上都受 §11 capability gate 保护——CLI 固定为 `0.2.13-nexus.18`，由服务端版本决定可用性。

---

## 11. 版本兼容（固定第一方版本 / capability gate / 反向门禁）

CLI shim 始终执行 `npx --registry=https://artifactory.gz.cvte.cn/artifactory/api/npm/cvte-npm-registry/ -p @insforge-nexus/cli@0.2.13-nexus.18`。`link.json::cli_registry` 只能保存 canonical registry；非 canonical 值会 fail-closed。用户侧不允许 `@latest`、社区包或 `NEXUS_CLI_VERSION` override；升级由平台 release pipeline 原子同步。

### 11.1 CLI 新 / 服务端旧 → `SERVER_TOO_OLD`

`requireServerCapability({ controlPlane: '>=X.Y.Z', reason: ... })` 在每个命令 `.action()` 入口拦截。首次调用时 `GET /api/v1/meta/version` 拉服务端版本，缓存 60 秒到 `~/.nexus/cache/server-version-<sha1(host)>.json`（`NEXUS_CAPABILITY_CACHE_DIR` env 可重定向），semver 比较不通过即抛：

```
✗ Command `nexus shared-service rotate-key` requires control-plane >= 0.7.0
  Current control-plane: 0.6.3 (https://control.gz.cvte.cn)
  This CLI version (0.1.58-nexus.20) was built against newer server APIs.
  Ask your ops team to upgrade control-plane, then re-run this command.
  当前平台不提供用户侧版本 override；请升级 Control Plane，或联系运维核对发布矩阵。
```

→ 找运维升级 Control Plane；CI、灰度和离线复现也必须使用平台固定坐标，不得切换到社区源或任意旧版本。

> incident-driven 落地：第一波给 `preview update --state active` / `preview reinstall` / `preview push` / `preview logs` 加了 gate（`PREVIEW_API_MIN_CP >= 0.1.0`），后续依赖新 CP API 的命令按需补全。

### 11.2 服务端新 / CLI 旧 → `CLI_TOO_OLD`（反向门禁）

`/api/v1/meta/version` 响应若含 `min_cli_version`（由 ops 在 `/admin/system-settings → agent_integration.min_cli_version` 配置），CLI 启动期校验 `current_cli_version >= min_cli_version`，否则同款人话错误。

→ **别 pin 旧版本**，让 shim 拉 latest 即可。如果 `link.json` 是旧 schema 报 `CONFIG_INVALID: link.json is missing cli_registry` —— **重跑** `nexus link`（设计选择，不向后兼容）。

### 11.3 发布通道（dist-tag 二段切流）

`@insforge-nexus/cli` 与 `@insforge-nexus/nexus-bootstrap` 同 `dist-tag` 发布到 CVTE Artifactory hosted 仓 `https://artifactory.gz.cvte.cn/artifactory/api/npm/npm-local/`；用户安装必须使用虚拟拉取仓 `https://artifactory.gz.cvte.cn/artifactory/api/npm/cvte-npm-registry/`：

| dist-tag          | 含义                           | 用途                                                              |
| ----------------- | ------------------------------ | ----------------------------------------------------------------- |
| `rc`              | 内部灰度，先发到 rc            | 仅供发布流水线和内部验证；用户路径仍固定版本                      |
| `latest`          | 发布运维 tag（非用户解析入口） | 仅由 release pipeline 做二段切流；shim 和用户安装命令不解析该 tag |
| `canary` / `beta` | 临时 channel                   | 仅供发布流水线；不得出现在用户 snippet、shim 或生产技能指引       |

CI 矩阵 `ubuntu/macos/windows × node20` 跑两包全量 vitest（含 `core/shim.test.ts` POSIX/Windows 生成断言、`find-link.test.ts` win32 选 `.cmd`）。

---

## 12. Token / 安全模型

| Token        | 前缀  | 主体       | 适用命令                                                                                                                                       | 存储                                    | 来源                                                                                                                       |
| ------------ | ----- | ---------- | ---------------------------------------------------------------------------------------------------------------------------------------------- | --------------------------------------- | -------------------------------------------------------------------------------------------------------------------------- |
| 项目 API Key | `ik_` | 单项目     | `db / storage / functions / logs / secret / current / metadata / link` + **tenant 作用域 ops**（含 `project show`、`pipeline run`、`preview`） | `.insforge-nexus/link.json` 或 keychain | `POST /api/v1/projects` 创建项目时自动签发；**`nexus pipeline run` 不需要 `nx_` 租户 PAT**                                 |
| 租户 PAT     | `nx_` | 租户用户   | `org / project / backup / domain / upgrade / preview / webhook / audit`                                                                        | keychain                                | `nexus auth login`（Portal SSO）→ `POST /api/v1/auth/cli/approve` 同步落 `api_keys`（`scopes=['tenant.write']`、30 天滑窗） |
| 平台管理员   | `px_` | 平台管理员 | `admin/*` + 所有租户命令                                                                                                                       | keychain（独立 admin profile）          | `/admin/system-settings → 管理 CLI` 自助签发，落 `platform_admin_tokens`；校验时优先查该表，未命中 fallback 到 `api_keys`  |

校验逻辑：服务端按 token 前缀（`nx_`/`ik_`/`px_`）路由到对应验证器，sha256 比对 `api_keys.key_hash`；`px_` 强制 `isPlatformAdmin=true` + `role='platform_admin'`。scope-guard 对 `tenant` scope 同时接受三种前缀。

凭据保护：首选系统 keychain（macOS Keychain / Linux Secret Service / Windows Credential Manager）；fallback `~/.nexus/credentials.json`（chmod 0600）。SaaS 隔离：默认拒绝出站到 `*.insforge.dev`，命中退出码 10 + `SAAS_BLOCKED`，绕过用 `--allow-saas` 并写审计行。

---

## 13. Preview 沙箱守卫（你应该知道）

control-plane 在收到 `nexus preview create --source` 上传的 archive 时执行下列守卫——任意一个不过整包拒收：

| 守卫                        | 含义                                                                                                                      | 对你的影响                                                   |
| --------------------------- | ------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------ |
| `safeSandboxFilePath`       | 解压前对每个 entry 路径规范化 + 拒绝 `..` / 绝对路径 / 符号链接外逃                                                       | archive 不能含 `../etc/passwd` 这类 entry                    |
| `extractArchive` size cap   | 解压总大小 / 单文件大小上限（`preview.source_archive_max_bytes` 系统设置，默认 2 GiB）                                    | 大包先 prune（`node_modules` / `.git` / `dist`）再压缩       |
| 沙箱出网 allowlist          | 出网 IP 白名单由 `SANDBOX_INTERNAL_HOSTS_MAP` 的 IP 自动派生 `/32` CIDR（单 IP 精确放行，不开放子网范围）。缺省 allow-all | 配置内网域名映射（`host:ip`）即自动放行对应 IP，无需额外配置 |
| npm `--prefer-offline` 缓存 | 模板镜像已预装 `@insforge-nexus/sdk` 到全局 npm cache                                                                     | 私有包无需联网拉取；新版本需运维 rebuild 模板更新缓存        |
| `/etc/hosts` 注入守卫       | 阻止 archive 替换 sandbox `/etc/hosts` 劫持解析；内部域名由 `SANDBOX_INTERNAL_HOSTS_MAP` 解析                             | 内网域名需配置 `host:ip` 映射才能解析                        |
| Webhook SSRF guard          | preview 回调 control-plane 走单独 SSRF 校验                                                                               | 不要在 preview 里直连内网 IP / metadata 服务                 |

Preview 与 production 的本质差异：

- baseUrl 是一次性的（`https://<sandboxId>.<preview-domain>`），sandbox 销毁即失效——**不要**写进 `.insforge-nexus/link.json`
- 数据面是 ephemeral Postgres / 只读 snapshot，不要写线上不可丢失的数据
- preview 与 production 通常发独立 anonKey，跨环境不复用

---

## 14. InsForge 后端 provision 6 步（首次开通，`nexus project create/deploy` 触发）

`nexus project create` 与 `nexus project deploy` 异步触发 control-plane 端的统一编排（`task_queue` SKIP LOCKED + 回滚 saga）。CLI 只 enqueue + 通过 `nexus task wait` 监听，但你需要知道每步失败时去哪查日志：

| Step                   | 动作                                                                                                              | 失败回滚                  | 出错查                            |
| ---------------------- | ----------------------------------------------------------------------------------------------------------------- | ------------------------- | --------------------------------- |
| 1. `generate_secrets`  | 在 API 层生成密钥并加密入 `projects.api_key_enc` / `jwt_secret_enc`，Worker 解密透传                              | 无需回滚                  | `audit_log`                       |
| 2. `create_database`   | `CREATE ROLE user_<slug>` + `CREATE DATABASE insforge_<slug>` + GRANT                                             | DROP DATABASE + DROP ROLE | `postgres.logs`                   |
| 3. `initialize_schema` | 执行平台基线 schema（`auth/storage/realtime` 内置表），写 `_realtime` publication                                 | DROP SCHEMA cascade       | `task_queue.logs`                 |
| 4. `provision_storage` | 在 MinIO/S3 上建 bucket、初始化 `public/avatars` 等默认对象空间                                                   | 删 bucket + 对象          | `shared-services list → minio`    |
| 5. `provision_deno`    | 把 platform_functions 全局函数库 distribute 到该项目的 deno-runtime sandbox                                       | 删函数 + 卸载 sandbox     | `nexus logs deno.<slug>`          |
| 6. `start_container`   | `ProjectRuntime` 启 InsForge 后端 + PostgREST 容器（docker / k8s 由 `PROJECT_RUNTIME_MODE` 决定）+ 等待 `/health` | stop + remove container   | `nexus project containers <slug>` |

观察手段：

```bash
nexus project provision-status <slug>   # step + 进度
nexus project activities <slug>         # 操作流水（含每步耗时与失败原因）
nexus project containers <slug>         # 当前容器/Pod 状态
nexus task wait <task-id> --timeout 5m  # 阻塞至终态
```

任一步失败后服务端自动跑反向回滚，CLI 侧只会看到 `task` 终态 `failed` + `error.stage`；**不要**手动 `nexus project delete --yes` 兜底，先 `nexus project retry-provision <slug>`，retry 用同一份已生成密钥继续而不会重复触发 step 1。

### 14.1 ccloud deploy 6 步（项目代码上生产，对齐 13-14 §5.4.2 / 03-08 §18.9.2）

把**用户项目代码**部署到鲸云生产（区别于 §14 的 InsForge 后端 provision）走 control-plane `runDeployAgent`，SSE `event` 帧的 `step` 字段即以下 6 步（前端 `DeployLogConsole` 据此渲染粗粒度指示器）：

| Step（SSE `step`）           | 动作                                                                       | 失败查                                            |
| ---------------------------- | -------------------------------------------------------------------------- | ------------------------------------------------- |
| `preparing`                  | 解析配置 + **Dockerfile 合规预检**（`checkProjectDockerfile`，见 §14.1.1） | `CCLOUD_BUILD_FAILED` + `[hint]`（Dockerfile 类） |
| `creating-app`               | 鲸云 app / app-version 创建                                                | `audit_log` + ccloud app create 返回              |
| `building` / `pushing-image` | 触发鲸云 CI 构建镜像并推送                                                 | `build log` 完整日志 + `diagnoseCcloudBuildLog`   |
| `deploying`                  | 部署 app-version 到集群                                                    | ccloud app detail                                 |
| `routing`                    | 绑负载均衡 + 切流量（首次 `app traffic 100`；重发布 / canary 见 03-08 §5） | ccloud lb list-l5                                 |
| `verifying`                  | `waitForHealthy` 健康检查                                                  | ccloud app detail readyReplicas                   |

#### 14.1.1 部署准备：Dockerfile 合规预检（03-06 §5.4.3 · 不可省略）

`runDeployAgent` 的 **`preparing`** 步在触发鲸云 CI **之前**强制执行（控制面服务端，非 Agent 本地）：

```text
preparing
  → reconcileBindings
  → fetchRepositoryFile(gitlabUrl, branch, "Dockerfile")   # 若仓库根存在
  → checkProjectDockerfile(content, { framework, prodCmd, runCommand })
  → 失败：CCLOUD_BUILD_FAILED + [hint]（fail-fast，不进入 building）
  → 有 Dockerfile：docker build -f Dockerfile 直用（全框架，hasCommittedDockerfile 穿线 appendDirectDockerPush，2026-07-31）
  → 无 Dockerfile：appendDirectDockerPush 自动生成合规模板（react/vue/svelte serve+/opt/node；Python/Go/Rust 强制覆盖 Dockerfile-jenkins-local 绕过 ccloud 损坏的 cat<<EOF）
```

**规则摘要**（`dockerfile-preflight.ts`）：jenkins `ENTRYPOINT []`、`/tmp/node`→`/opt/node` 快照、SPA 禁止 prod-only deps + `vite preview`、`sh -lc` 嵌套引号、`serve` 未安装、**`dockerfile/external-base-image`（`FROM` 必须用内部 CVTE 镜像 `registry.gz.cvte.cn`/`artifactory.gz.cvte.cn`，禁止 `python:3.11.0`/`node:20-alpine`/`debian:bookworm-slim` 等公网 base——鲸云 CI 无法拉取，白名单来自系统设置 `deploy.allowed_base_image_registries`）**、**`dockerfile/base-image-runtime-unsupported`（同家族 `FROM` 的语言运行时版本必须落在平台窗口内，见下节）**。

#### 14.1.1.1 基础镜像运行时窗口（03-06 §15 · 低于下界 = 阻断，高于上界 = 告警）

`FROM` 的语言运行时版本必须落在平台窗口内。窗口与 L1（构建镜像选择）、L2（声明版本门）**共用同一真源 `FRAMEWORK_RUNTIME_CONSTRAINTS`**（`control-plane/src/lib/preview/preview-shared.ts`）；下表仅为其可读快照，冲突时以代码与 `preparing` 的 `[hint]` 为准：

| 运行时 | 窗口（含端点） | 平台首选 | 低于下界                                                                  | 高于上界 |
| ------ | -------------- | -------- | ------------------------------------------------------------------------- | -------- |
| Node   | 18–24          | 20       | **error**（npm 6 无法解析 lockfileVersion 3 锁文件；平台模板需 Node 18+） | warning  |
| Python | 3.11–3.12      | 3.11     | **error**                                                                 | warning  |
| Go     | 1.22–1.24      | 1.22     | **error**                                                                 | warning  |
| Rust   | 1.77–1.93      | 1.93     | **error**                                                                 | warning  |

- 判定范围：**与项目框架同家族**的 `FROM`（Node 项目判 node 镜像、Python 项目判 python 镜像；Python 项目里的 node 构建阶段不判）；对**所有阶段**生效（含 `FROM … AS builder`）——Node <18 的构建阶段同样会因锁文件结构解析失败而炸。
- 不可判定即放过：镜像 tag 不以数字开头（`latest` / `debian12-multi` / `bookworm`）、非运行时家族（`nginx` / `debian` / `scratch`）、框架无窗口时均不判定，不做猜测。
- **MUST** 用户仓库根 `Dockerfile` 每个同家族 `FROM` 都落在窗口内；越界时按 `preparing` 的 `[hint]`（含窗口与平台配置的基础镜像）改回窗口内版本，再重跑原发布命令。
- **MUST** 发布前主动核对**仓库内其它构建脚本与 Dockerfile**（`build.sh`、`Dockerfile.*`、`docker/` 下的 Dockerfile、`projects.config.buildCommand` 覆盖）不引入窗口外基础镜像——发布流程只抓取仓库根 `Dockerfile`，其余文件不进入服务端预检，靠 Agent 侧发现即停下修复。
- **NEVER** 为"先把构建跑起来"而使用低于下界的基础镜像（Node 10/14、Python 3.7/3.8、Go 1.16、Rust 1.60 等），也 **NEVER** 用本地 `docker build` 绕过预检。
- **NEVER** 猜测或机械拼接 tag 来"凑"窗口；基础镜像必须取自 `ccloud-cli build-template types` 的 `validBaseImage` 或系统设置 `deploy.app_type_mapping[framework].baseImage`（后者由 `[hint]` 直接给出）。

**镜像存在性与可见性**：域名白名单及 Node/Python 版本检查不证明完整镜像存在；基础镜像必须使用经实际构建身份验证的完整 registry/repository:tag，不得猜测 namespace 或机械拼接公共 tag。Portal Node 接受明确的 Debian 12 标签 `debian12` / `debian12-multi`（bookworm 别名），保持 Node >=22.13、已知仓库名和 Python donor COPY/RUN 契约；不自动接受拼错/自定义发行版标签。CI 的 repository/manifest/pull-access 错误有具体诊断，最多一次现有环境类自愈尝试；只允许有证据的引用修正，不降级 Portal Node 或绕过认证。见[原生镜像配方](references/portal-sso-same-origin.md#302-原生-docker-配方)。

**Agent 职责（在线 pipeline）：**

- **MUST NOT** 用本地 `docker build` / Dockerfile 构建来「代替」此预检——预检只在 CP `preparing` 发生。
- **MUST** 消费当前发布类型对应的日志：普通源码发布查看 deploy SSE，非空 Task Studio task 查看 pipeline `logsUrl` SSE；若 `preparing` / `CCLOUD_BUILD_FAILED` 的 `[hint]` 指向 Dockerfile，按 **`ccloud-build-template`** 技能修复仓库根 `Dockerfile` + 对齐 `prodCmd`，再重跑原命令。
- **NEVER** 因预检失败改走 `nexus project deploy`、Jenkins 或 K8s 旁路；也不得伪造空 Task Studio task。

> 技术真源：`docs/technical/control-plane/03-delivery/03-06-ccloud-deploy-integration.md` §5.4.3；案例 `docs/fixes/2026-07-13-wjdc-deploy-dockerfile-runtime-base.md`。

> 这 6 步与 §14 的 provision 6 步是**两套独立编排**：§14 是 InsForge 后端容器首次开通（`generate_secrets → … → start_container`），本节是用户项目代码每次上鲸云生产。任一步失败后的自修复见 §17.3。

---

## 15. 服务集成快速指南（`nexus integrate` + 自然语言调度）

> 一键为项目生成 BaaS 服务的 SDK 集成脚手架。对应系统设置 `/admin/system-settings#agent_integration` 的 `coding.quick_actions` 快捷操作——其 `promptTemplate` 是**已充分验证**的集成提示词。本节把这些提示词的关键事实 inline 进来，使你能**直接从用户自然语言**（"加个登录"、"接入 AI"、"做文件上传"）调度对应能力，无需先拉取 `coding.quick_actions` 配置。
>
> 调度优先级：
>
> 1. **先脚手架**：`nexus integrate run <service> --framework <fw>` 生成 `src/lib/insforge.ts` + env（见 §15.2）。
> 2. **再按已验证要点写业务**：照 §15.8 对应能力的 endpoint / SDK 调用 / 必避陷阱实现，**不要**自行猜路径（Portal/storage/functions 路径有硬性约定，猜错直接 404）。
> 3. 全程遵守通用铁律：**绝不硬编码 API URL / key**；每次调用都查 `{ data, error }`；SDK 单例放 `src/lib/insforge.ts`。

### 15.0 自然语言意图 → 快捷操作映射

用户用自然语言描述需求时，按下表匹配到快捷操作（= 系统设置面板上的按钮），再跳到 §15.8 对应锚点取已验证要点。

| 用户自然语言（命中关键词）                        | 快捷操作（按钮）            | `service`                   | 已验证要点锚点 |
| ------------------------------------------------- | --------------------------- | --------------------------- | -------------- |
| "加登录页" / "做个登录" / "用户认证" / "注册"     | 添加登录页面 / Add login    | `auth`                      | §15.8.1        |
| "OAuth" / "第三方登录" / "SSO" / "用门户登录"     | OAuth 登录 / OAuth login    | `auth`                      | §15.8.2        |
| "建数据表" / "做 CRUD" / "增删改查" / "列表页"    | 创建数据表 / Create table   | `database`                  | §15.8.3        |
| "调存储过程" / "用 RPC" / "聚合统计" / "批量更新" | 调用存储过程 / Call DB func | `database`                  | §15.8.4        |
| "接 AI 对话" / "加聊天" / "流式输出" / "对话框"   | 接入 AI 对话 / Add AI chat  | `ai`                        | §15.8.5        |
| "语义搜索" / "向量搜索" / "embedding" / "相似度"  | AI 向量搜索 / Vector search | `ai` + `database`           | §15.8.6        |
| "文件上传" / "加附件" / "图片上传" / "下载文件"   | 添加文件上传 / File upload  | `storage`                   | §15.8.7        |
| "实时更新" / "在线推送" / "聊天室" / "订阅变更"   | 添加实时更新 / Realtime     | `realtime`(+`database`)     | §15.8.8        |
| "云函数" / "Serverless" / "边缘函数" / "后端逻辑" | 创建云函数 / Cloud function | `functions`                 | §15.8.9        |
| "React 集成" / "用 hooks" / "Provider"            | React 集成 / React          | `auth` + `realtime`         | §15.8.10       |
| "Next.js SSR" / "App Router" / "服务端组件"       | Next.js SSR 集成            | `auth` + `database`         | §15.8.11       |
| "全功能页" / "多服务组合" / "认证+数据+存储一起"  | 多服务组合 / Multi-service  | `auth`+`database`+`storage` | §15.8.12       |
| （无法归类的通用需求，兜底）                      | 通用快捷操作 / General      | —                           | §15.8.3 通用   |

> 命中多个 service 时（如"带登录的实时聊天室"），按 §15.4 依赖顺序分别 `nexus integrate run` 每个服务，再组合实现（§15.8.12 给了组合 checklist）。

### 15.1 决策树

```
用户说"接入认证" / "加登录" / "添加文件上传" / "接入 AI" / "加实时" / "加数据库"
  ↓
1. 确认项目已 link：`nexus current`（应打印 project_id + masked api_key）
2. 探测框架：读 package.json → react/nextjs/vue/svelte/express/python/go/rust
3. 选择服务：
   - 登录/注册/OAuth/SSO → auth
   - CRUD/数据表/查询 → database
   - 文件上传/下载/存储 → storage
   - 实时推送/频道/在线状态 → realtime（前置：database）
   - Serverless/边缘函数 → functions
   - AI 对话/补全/向量搜索 → ai
4. 执行：`nexus integrate run <service> --framework <fw>`
5. 检查生成物：src/lib/insforge.ts + .env
6. 按终端输出的 prompt template 实现业务逻辑
```

### 15.2 命令签名

```bash
# 集成指定服务
nexus integrate run <service> --framework <fw> [--dry-run] [--output json|yaml|table]
# service: auth | database | storage | realtime | functions | ai
# framework: react | nextjs | vue | svelte | express | python | go | rust

# 查看可用服务
nexus integrate list

# 检查已集成状态
nexus integrate status
```

### 15.3 生成产物

| 文件                  | 内容                                          | 策略                    |
| --------------------- | --------------------------------------------- | ----------------------- |
| `src/lib/insforge.ts` | `createClient` + 服务 export                  | 追加 export，不覆盖已有 |
| `.env` / `.env.local` | `*_INSFORGE_BASE_URL` + `*_INSFORGE_ANON_KEY` | 追加 key，不重复        |

> **Portal SSO 浏览器项目的生成后校正**：`nexus integrate run auth` 生成的公开 `*_INSFORGE_BASE_URL` 只能视为上游接入线索，不能直接作为生产浏览器 `baseUrl`。若应用与数据面不同源，把上游 URL 移到服务端私有变量，浏览器改用 `window.location.origin`，并完成 §16.4 的代理与验收。

### 15.4 服务依赖

- `realtime` → 必须先集成 `database`（频道事件源自数据库表变更）
- `ai`（向量搜索）→ 同时需要 `database`（pgvector 列）
- 其余服务互相独立

### 15.5 多服务组合流程

```bash
nexus integrate run auth --framework react
nexus integrate run database --framework react
nexus integrate run storage --framework react
nexus integrate run realtime --framework react
nexus integrate run ai --framework react
```

### 15.6 MCP 工具

AI Agent 可直接调用 `project_integrate` MCP 工具（与 `nexus integrate run` 等效）：

```
Tool: project_integrate
Input: { service: "auth", framework: "react" }
Output: { scaffold, sdk, prompt, cli } 结构化数据
```

### 15.7 故障恢复

| 症状                                   | 原因              | 修复                                                           |
| -------------------------------------- | ----------------- | -------------------------------------------------------------- |
| `Unknown service`                      | service 拼写错误  | 使用 `nexus integrate list` 确认可选值                         |
| `NOT_LINKED`                           | 项目未 link       | `nexus link --project-id ... --api-base-url ... --api-key ...` |
| `NOT_READY`                            | 项目未配置完成    | 等待配置或联系管理员                                           |
| `src/lib/insforge.ts already contains` | 服务已集成        | 无需重复集成，直接按 prompt 实现业务逻辑                       |
| 环境变量未追加                         | key 已存在于 .env | 手动检查值是否正确                                             |

### 15.8 已验证集成要点（`coding.quick_actions` 预设提示词）

> 以下为系统设置 `coding.quick_actions` 中 13 个预设快捷操作 `promptTemplate` 的**已充分验证**精炼版。`⚠️` 标记的是高频踩坑点（路径/对象名错了直接 404 或静默失败），**逐字遵守**。所有能力共用 SDK 单例：
>
> ```ts
> // src/lib/insforge.ts
> import { createClient } from "@insforge-nexus/sdk";
> export default createClient({
>   // 浏览器统一走应用同源代理；Nexus 上游地址仅供服务端使用。
>   baseUrl: window.location.origin,
>   anonKey: import.meta.env.VITE_INSFORGE_ANON_KEY,
> });
> ```
>
> 前置：`.insforge-nexus/link.json` 必须存在（否则先 `nexus link`）。全部调用都检查 `{ data, error }`，失败展示 `error.message`，**绝不**手动管理 localStorage token / 硬编码 URL/key。

#### 15.8.1 添加登录页面（`auth`）

- ⚠️ **SDK 真实签名**：`signInWithOAuth({ provider, redirectTo, skipBrowserRedirect })` —— `redirectTo` 是**顶层字段**，**没有** `options:` 包装（历史文档曾写成 `options: { redirectTo }`，这会让 `redirect_uri` 被静默丢弃 → 后端 400 → 按钮无反应）。详见 §15.9
- Portal SSO（首选，平台预配置，**无需** client ID/secret）：
  ```ts
  const { data, error } = await client.auth.signInWithOAuth({
    provider: "portal",
    redirectTo: window.location.origin + "/auth/callback",
    skipBrowserRedirect: true, // 返回 {data:{url}}，由调用方跳转 + 处理错误
  });
  if (error) {
    toast.error(error.message);
    return;
  }
  if (data?.url) window.location.href = data.url;
  ```
- ⚠️ 正确端点是 `/api/auth/oauth/portal`，**不是** `/api/auth/oauth/custom/portal`
- ⚠️ **绝不**在前端手动拼 Portal OAuth authorize URL——后端处理 `client_id` / `redirect_uri` / **CSRF state（签名 JWT）** / token 交换，客户端**不需要**生成或校验 `state`
- 邮箱密码回退：`client.auth.signInWithPassword({ email, password })`、`client.auth.signUp({ email, password })`
- 回调路由 `/auth/callback`：SDK 在 `createClient()` 时自动 `detectAuthCallback` 读 URL 的 `insforge_code` → 兑换 session。回调页**不要**手写 `code`/`access_token`/`state` 解析；读 `?error=`（后端失败时回传）并用 `getCurrentUser()` 确认：
  ```ts
  useEffect(() => {
    const errParam = new URLSearchParams(window.location.search).get("error");
    if (errParam) {
      setError(decodeURIComponent(errParam));
      return;
    }
    client.auth.getCurrentUser().then(({ data, error }) => {
      if (error) {
        setError(error.message);
        return;
      }
      if (data.user) navigate("/dashboard");
      else setError("Login failed");
    });
  }, []);
  ```
- AuthContext：包裹 app 提供 `{ user, loading, login, logout }`
- ProtectedRoute：`const { data: { user }, error } = await client.auth.getCurrentUser();`；先处理 `error`，无 `user` 再跳 `/login`（⚠️ SDK Auth 类**没有** `getSession`/`onAuthStateChange`）；登出 `client.auth.signOut()`

#### 15.8.2 OAuth 登录（`auth`）

- 同 §15.8.1 的 Portal SSO 要点：顶层 `redirectTo` + `skipBrowserRedirect: true` + `{data,error}` + `data.url` 跳转；端点 `/api/auth/oauth/portal`；禁手拼 authorize URL（如 `home.cvte.com/portal/oauth2/authorize`）
- 切换其他 provider：把 `provider` 换成 `'google'` / `'github'`（同一签名）
- PKCE 由 SDK 内部处理（生成 `code_verifier` 存 sessionStorage、计算 `code_challenge`、回调时自动兑换）——前端**无需**手写 PKCE
- 回调 `/auth/callback`：依赖 SDK 自动兑换 `insforge_code` + `getCurrentUser()` 确认（**不要** `getSession()`/`onAuthStateChange`，SDK 无此方法）；登出后跳 landing

#### 15.8.3 创建数据表 / 通用 CRUD（`database`）

- 建表（CLI 或 MCP）：`nexus db query --sql "CREATE TABLE items (id UUID PRIMARY KEY DEFAULT gen_random_uuid(), title TEXT NOT NULL, status TEXT DEFAULT 'active', created_at TIMESTAMPTZ DEFAULT now(), updated_at TIMESTAMPTZ DEFAULT now());"`；或写迁移文件 `nexus db push ./migrations`；`nexus db tables` 验证
- CRUD：
  - List：`client.db.from('items').select('*').order('created_at', { ascending: false })`
  - Create：`client.db.from('items').insert({ title, status }).select()`
  - Update：`client.db.from('items').update({ title }).eq('id', id).select()`
  - Delete：`client.db.from('items').delete().eq('id', id)`
  - 过滤 `.eq()` / `.ilike()` / `.gte()` / `.lte()`；分页 `.range(from, to)`
- 通用兜底（"随便加个功能"）：新建页面 + 表单，用 `client.db` 创建并列出记录即可

#### 15.8.4 调用存储过程 / RPC（`database`）

- 建函数：`nexus db query --sql "CREATE OR REPLACE FUNCTION get_stats(p_year int, p_month int) RETURNS TABLE(category text, count bigint) LANGUAGE sql AS $$ SELECT category, count(*) FROM items WHERE extract(year from created_at)=p_year AND extract(month from created_at)=p_month GROUP BY category; $$;"`
- 调用：`client.db.rpc('fn_name', { params })`
  - 聚合：`client.db.rpc('get_stats', { p_year: 2026, p_month: 5 })`
  - 搜索：`client.db.rpc('search_posts', { query: 'kw', limit_count: 20 })`
  - 批量：`client.db.rpc('bulk_update_status', { ids: [1,2,3], new_status: 'active' })`
- 需原子性/性能时优先 RPC 而非多次链式查询

#### 15.8.5 接入 AI 对话（`ai`，SSE 流式）

- ⚠️ 端点 `POST ${baseUrl}/api/ai/chat/completion`，body `{ messages: [{role,content}], stream: true, temperature: 0.7 }`
- 解析 SSE：`reader = response.body.getReader()`，逐行解码 `data: {...}`；`delta = parsed.chunk || parsed.content`；`parsed.done` 表示结束；`parsed.error` 表示失败
- 可选模型选择器：`GET /api/ai/models/available`
- UI：消息气泡（user/assistant）、自动滚动、输入框 + 发送；请求前 append user 消息，流式增量 append assistant 消息；首 token 前显示 loading；用 `AbortController` 处理取消/卸载

#### 15.8.6 AI 向量搜索（`ai` + `database`，pgvector）

- 建库：
  - `nexus db query --sql "CREATE EXTENSION IF NOT EXISTS vector;"`
  - `nexus db query --sql "ALTER TABLE documents ADD COLUMN IF NOT EXISTS embedding vector(1536);"`
  - `nexus db query --sql "CREATE INDEX IF NOT EXISTS idx_docs_embedding ON documents USING hnsw (embedding vector_cosine_ops);"`
  - `match_documents(query_embedding vector(1536), match_threshold float, match_count int)`，返回 `1-(embedding <=> query_embedding) as similarity`
- 搜索流：`const { data: embedding } = await client.ai.embed(queryText)` → `client.db.rpc('match_documents', { query_embedding: embedding, match_threshold: 0.7, match_count: 10 })`
- UI：按 similarity 降序展示；embed + query 双阶段 loading 与错误处理

#### 15.8.7 添加文件上传（`storage`）

- 建桶：`nexus storage bucket create uploads --public`；`nexus storage bucket list` 验证
- ⚠️ InsForge 存储 API 前缀是 `/api/storage/`，**绝不**用 Supabase 风格 `/storage/v1/object/`（404）
- 操作：
  - Upload：`client.storage.from('uploads').upload(uniqueKey, file, { contentType: file.type })`（`uniqueKey` 形如 `${Date.now()}-${file.name}`，加时间戳前缀避免碰撞）
  - List：`client.storage.from('uploads').list(prefix, { limit: 100 })`
  - Download：`client.storage.from('uploads').download(filePath)`
  - 公链：`client.storage.from('uploads').getPublicUrl(filePath)`
  - Delete：`client.storage.from('uploads').remove([filePath])`
  - 直传备选：`PUT /api/storage/buckets/{bucket}/objects/{path}`（FormData body）
- 路径加 userId/时间戳前缀避免碰撞；UI 拖拽区或 `<input type="file">` + 进度

#### 15.8.8 添加实时更新（`realtime`，前置 `database`）

- 初载 + 实时合并模式：
  1. `const { data } = await client.db.from('messages').select('*').order('created_at')`
  2. `const channel = client.realtime.channel('room1')`；`channel.on('INSERT', p => addItem(p.new))`；`.on('UPDATE', p => updateItem(p.new))`；`.on('DELETE', p => removeItem(p.old))`；`channel.subscribe()`
  3. 事件到达时响应式更新本地 state（用函数式更新避免 stale closure）
- ⚠️ 组件卸载/清理时 `channel.unsubscribe()`，否则内存泄漏

#### 15.8.9 创建云函数（`functions`，Deno runtime）

- 写函数 `functions/my-func/index.ts`：`export default async function handler(req: Request): Promise<Response> { const body = await req.json(); return new Response(JSON.stringify({ result: 'ok' }), { headers: { 'Content-Type': 'application/json' } }); }`；secret 用 `Deno.env.get('KEY')`
- 部署：`nexus functions deploy my-func ./functions/my-func --entry index.ts`；`nexus functions list` 验证
- 前端调用：`const { data, error } = await client.functions.invoke('my-func', { body: { key: value } })`
- ⚠️ SDK 发到 `${baseUrl}/functions/my-func`（顶层路径）；InsForge 边缘函数 invoke 路径是 `/functions/:slug`，**绝不**用 Supabase 风格 `/functions/v1/:slug`（404）
- 函数跑在服务端：适合放 secret / 外部 API 调用 / 重计算

#### 15.8.10 React 集成（`@insforge-nexus/react`）

- 安装：`@insforge-nexus/react`（+ `@insforge-nexus/sdk` peer dep）
- 包裹根：`import { NexusProvider } from '@insforge-nexus/react'; <NexusProvider client={client}>...</NexusProvider>`
- Hooks（仅在 Provider 树内有效）：`useUser()` 取用户；`const { signOut } = useAuth()`；`useSubscription('channel', { event: 'INSERT', table: 'messages' }, payload => {...})`
- SSR/Next.js 改用 §15.8.11 的 Next.js preset

#### 15.8.11 Next.js SSR 集成（`@insforge-nexus/nextjs`，App Router）

- 安装：`@insforge-nexus/nextjs`（+ `@insforge-nexus/sdk` peer dep）；env：`.env.local` 设 `NEXT_PUBLIC_NEXUS_URL` + `NEXT_PUBLIC_NEXUS_ANON_KEY`
- 三种 client：
  - Server Component：`createServerClient({ cookies })`——服务端取数不暴露 key
  - Client Component：`createBrowserClient()`——表单/realtime/上传等交互
  - Middleware（`middleware.ts` 鉴权）：`createMiddlewareClient()` 查 session，未登录重定向
- ⚠️ **绝不**在 `'use client'` 文件里 import `createServerClient`，反之亦然；server action 可用 `createServerClient` 做变更

#### 15.8.12 多服务组合（`auth` + `database` + `storage`）

按依赖顺序分别 `nexus integrate run`，再按 checklist 组合：

1. Auth：load 时解构 `const { data: { user }, error } = await client.auth.getCurrentUser()`；先处理 `error`，无 `user` 跳登录
2. Database：`client.db.from('posts').select('*, profiles(*)')`（join 取关联用户）
3. Storage：`client.storage.from('attachments').upload(path, file)`
4. 组合：先 upload 拿 file URL → 再 insert DB 行写入该 URL
5. RLS：SDK 自动带 JWT；配 Row-Level Security 让用户只见自己的数据
6. 错误/乐观更新：每次查 `{ data, error }` 弹 toast；本地 state 先更新失败回滚
7. Loading：加载用 skeleton，mutation 时禁用按钮
8. Vite dev 代理：`vite.config.ts` 把 `/api` 与 `/functions` 代理到 InsForge host

---

## 16. Portal SSO 正确姿势与开箱即用验证（§15.9 → §16）

> 本节是 Portal SSO 集成的**唯一权威配方**。历史文档（§15.8 旧版、部分外部报告）曾误用 `signInWithOAuth({ options: { redirectTo } })` 与 `onAuthStateChange`/`getSession`，这些是**杜撰的 API**，会让登录静默失败。SDK 真相锚点：`@insforge-nexus/sdk` 的 `vendor/package/dist/index.d.ts`（Auth 类公开面）+ 数据面 `insforge/backend/src/api/routes/auth/oauth.routes.ts`（`insforge_code` 回调 + 服务端签名 JWT state）。

### 16.1 SDK Auth 真实公开面（勿用杜撰 API）

| 方法                                                               | 说明                                                                                 |
| ------------------------------------------------------------------ | ------------------------------------------------------------------------------------ |
| `signInWithOAuth({ provider, redirectTo?, skipBrowserRedirect? })` | `redirectTo` **顶层**；`skipBrowserRedirect:true` → 返回 `{data:{url}}` 由调用方跳转 |
| `signInWithPassword` / `signUp` / `signOut`                        | 邮箱密码 + 登出                                                                      |
| `getCurrentUser()`                                                 | **async**，取当前用户（用于会话确认/守卫）                                           |
| `exchangeOAuthCode(code, codeVerifier?)`                           | SDK 在 init 时自动调用，处理 `insforge_code`                                         |

**不存在**：`getSession()`（在内部 `TokenManager` 上，非 `client.auth`）、`onAuthStateChange()`、`signInWithOAuth` 的 `options:` 包装。

### 16.2 正确配方（三段，直接照抄）

> **`AUTH_OAUTH_CONFIG_ERROR` 排障约束**：此错误表示项目数据面未能解析完整 Portal OAuth 凭据，不是前端 SDK 签名错误。不要改写登录页，也不要直接要求平台管理员介入。先由组织 owner/admin 从组织切换器进入 **Portal OAuth**（`/settings/oauth`），执行“应用 Portal OAuth 到项目”并等待项目重启后重试；只有该页面提示平台凭据缺失时，才升级给平台管理员。应用回调域还必须同时加入 CORS origin 与 Auth redirect allowlist，两者互不替代。

```ts
// ① 登录按钮 —— 调用方控制跳转 + 错误处理
const handlePortalSso = async () => {
  const { data, error } = await client.auth.signInWithOAuth({
    provider: "portal",
    redirectTo: window.location.origin + "/auth/callback",
    skipBrowserRedirect: true,
  });
  if (error) {
    toast.error(error.message || "OAuth login failed");
    return;
  }
  if (data?.url) window.location.href = data.url;
};

// ② 回调页 /auth/callback —— SDK 在 createClient() 时已自动兑换 insforge_code
useEffect(() => {
  const errParam = new URLSearchParams(window.location.search).get("error");
  if (errParam) {
    setError(decodeURIComponent(errParam));
    return;
  }
  client.auth.getCurrentUser().then(({ data, error }) => {
    if (error) {
      setError(error.message);
      return;
    }
    if (data.user) navigate("/dashboard");
    else setError("Login failed");
  });
}, []);

// ③ 路由守卫
const {
  data: { user },
  error,
} = await client.auth.getCurrentUser();
if (error) throw error;
if (!user) navigate("/login");
```

### 16.3 三大陷阱（集成失败 99% 命中这里）

| 陷阱             | 错误写法                                                                    | 正确写法                                                               | 症状                                            |
| ---------------- | --------------------------------------------------------------------------- | ---------------------------------------------------------------------- | ----------------------------------------------- |
| ① options 包装   | `signInWithOAuth({ provider, options: { redirectTo } })`                    | `signInWithOAuth({ provider, redirectTo, skipBrowserRedirect: true })` | `redirect_uri` 丢失 → 后端 400 → **按钮无反应** |
| ② 手写回调解析   | `params.get('code')` / `params.get('access_token')` / `params.get('state')` | 依赖 SDK 自动兑换 `insforge_code` + `getCurrentUser()`                 | **"No authorization code received"**            |
| ③ 客户端 state   | `sessionStorage.setItem('oauth_state', ...)` + 回调比对                     | 不生成（后端签名 JWT state 承担 CSRF）                                 | 冗余；与 SDK 流程冲突                           |
| 附：不存在的 API | `client.auth.onAuthStateChange(...)` / `client.auth.getSession()`           | `client.auth.getCurrentUser()`                                         | **TypeError** / undefined                       |

> 注意：control-plane 自己的 `/login` + `/oauth/callback`（管理员 SSO 登录）**确实**用客户端 sessionStorage state——那是**另一条流**，项目级 SDK 集成不要照搬。

### 16.4 浏览器数据面同源门禁（Portal SSO 必做）

> **MUST read** [`references/portal-sso-same-origin.md`](references/portal-sso-same-origin.md)。OAuth 能回调不代表会话可持续；浏览器 refresh Cookie 架构必须同时验收。
> 发布前是否需要认证处置、申请静态豁免或选择本节托管 SSO，仅按 [`references/public-auth-admission.md`](references/public-auth-admission.md)；不要复制门禁流程，也不要转去通用 Portal SSO 的 CAS/IAC/Client Secret 配方。

- 浏览器 SDK `baseUrl` 必须使用 `window.location.origin`（应用公开 origin）；Nexus 数据面上游地址只保存在服务端。
- 当应用域与数据面域不同源时，应用服务必须同源代理 `/api/auth/*`、`/api/database/*`、`/functions/*`；只代理 callback 或只加 CORS/`credentials: include` 不算完成。
- `/api/auth/refresh` 若出现 `Sec-Fetch-Site: cross-site`、`Sec-Fetch-Storage-Access: none`、Cookie 缺失与 401/反复登录，优先判定为跨站 refresh cookie 未发送。
- 代理必须透传 Cookie/CSRF，清理上游 `Set-Cookie` 的外部 `Domain`，保留 `HttpOnly`/`Secure`/`SameSite`，且禁止向浏览器暴露管理 API Key、service-role key 或 Portal secret。
- 默认 CSP 使用 `connect-src 'self'`；确需第三方连接时仅加精确 allowlist，不得重新放开数据面直连旁路。
- 发布完成判定必须覆盖：应用健康、同源 `/api/auth/public-config`、回调后刷新不掉线、Portal-only 配置、身份/UUID 映射、database/functions smoke test。首次复验可清除新旧两域 Cookie 或使用无痕窗口。
- 灰度/健康等待的 CLI 超时式提示不是最终失败结论；先核验 operation 最终状态与生产端点，再决定是否重试。

### 16.5 验证集成结果 —— `nexus integrate verify`

集成完成后，跑一次静态审计确认没有反模式残留（纯本地，无网络）：

```bash
nexus integrate verify --output json
```

报告 `{ ok, checks: [link, sdk-init, env], findings: [...] }`。`ok:false` 时退出码 30 + `[hint]` 修复指令。findings 的 `rule` 字段对应 §16.3 陷阱（`wrong-signature-options-wrapper` / `manual-callback-parse` / `client-side-state` / `nonexistent-onauthstatechange` / `nonexistent-getsession` / `missing-skip-browser-redirect`）。

`ok:true` 对 Portal SSO 同源架构只是必要条件，不是充分条件；当前静态审计不能替代 §16.4/对应 reference 的运行时 Cookie、代理路径和生产登录闭环检查。

### 16.6 自修复 —— `nexus integrate doctor`

检测到反模式后，用 doctor 自动修复（C1 签名重写 + C3 注释掉 `onAuthStateChange`），语义复杂的（回调手写解析、客户端 state）只给 guidance：

```bash
nexus integrate doctor              # dry-run 预览
nexus integrate doctor --apply      # 落盘（每文件 .bak 备份，幂等）
nexus integrate verify              # 再验一次，应 ok:true
```

### 16.7 开箱即用 checklist

- [ ] `src/lib/insforge.ts` 用 `createClient({ baseUrl, anonKey })` 初始化（`nexus integrate run auth`）
- [ ] 浏览器 `baseUrl` 为应用公开 origin，生产存在 `/api/auth/*`、`/api/database/*`、`/functions/*` 同源代理
- [ ] `/api/auth/refresh` 同源携带 Cookie；`Set-Cookie` 已清理外部 `Domain` 且保留安全属性
- [ ] 登录按钮：顶层 `redirectTo` + `skipBrowserRedirect: true` + `{data,error}` + `data.url` 跳转
- [ ] `/auth/callback` 页：**不**手写 `code`/`state` 解析；`getCurrentUser()` 确认 + 导航
- [ ] 路由守卫用 `getCurrentUser()`，**不用** `getSession`/`onAuthStateChange`
- [ ] **不**生成客户端 `oauth_state`（后端签名 JWT state）
- [ ] `nexus integrate verify` → `ok:true`
- [ ] `nexus integrate doctor --apply` 后再 verify 仍 `ok:true`（幂等）

---

## 17. Agent 交付编排（source deploy / Task Studio / platform ops）

> **统一生产发布 playbook**：**MUST read** `references/deploy-production.md`。普通应用源码发布适用于 `codingMode=local` 与 `codingMode=remote`。

### 17.1 普通应用源码发布

```bash
# 远程 main 手工分支
nexus project update [projectId] --deploy-branch main --deploy-branch-mode manual
nexus deploy [projectId]

# auto / 未配置 snapshot
nexus deploy [projectId] --source .
```

- CLI 先 GET 项目配置；manual 只接受可选 `--force-rebuild`，显式 `--source` / `--branch` / `--framework` / `--prod-cmd` 必须拒绝。
- 不得要求 `codingMode=local`，也不得要求 remote 项目 convert-to-local；`codingMode` 只选择本机 Agent 或在线 Agent coding 处理自修复。
- manual 失败不得自动修改或重包本地源码；修复远程 `main` 后重新执行 project-sync，并在当前 branch/SHA/fingerprint/provenance 上重做 auth status/review，再运行同一 `nexus deploy [projectId]`。
- auto/未配置的 `MISSING_PROD_CMD` / `INVALID_DEPLOY_PROFILE` / `CCLOUD_BUILD_FAILED` 保持 snapshot self-heal：`diagnoseCcloudBuildLog` 产出结构化 `[hint]`，`buildFixPrompt` 交给本机 Agent 修复后重新 pack/upload；源码变化后先重新同步和 auth 验证，再重跑同一 source deploy。manual 不进入该本地自愈链。
- 默认消费 logs SSE 到终态；断线用 `?afterId=<id>` 续传，禁止 `--no-wait` 或固定状态轮询。

### 17.2 Task Studio 任务发布（仅非空任务）

```bash
nexus pipeline run [task-id] --target deploy --project <projectId>
nexus pipeline release [task-id] --project <projectId>
```

- 仅当 task `status=accepted|published`、`hasCodeHistory=true` 且 Agent 可达时使用；当前目录源码发布不得制造空 task。
- runner 以创建 run 时的 `coding.pipeline_stages` 快照执行，真实依赖以 `dependsOn` 闭包为准。
- deploy 由 Control Plane 内的 `runDeployAgent` 执行；CCloud token/PAT 不下发 Agent Pod。

### 17.3 编码模式转换与同步边界

- `/sync`、Git push 与 `/convert` 负责代码/记忆同步及编码模式切换，不等于生产发布。
- local→remote 必须先 `/sync` + 本机 push，再 `/convert target=remote`；无仓库时 `422 GITLAB_REQUIRED` 防止 clone 空仓。
- 用户在项目创建、项目设置或 local→remote 对话框中新填仓库地址时，只接受完整 HTTPS GitLab URL；不要填写 `git@host:group/repo.git` 或 `ssh://...`。未修改的历史 HTTP(S) 绑定仍由部署兼容链读取，不要求为了其他设置变更而迁移。
- 转换只在用户明确需要 Task Studio 在线编码链路时使用，不是普通应用源码发布前置。

### 17.4 平台运维边界

```bash
nexus project deploy [projectId] --platform-version <version>
```

`nexus project deploy --platform-version` 仅用于 InsForge 平台版本部署/升级，不是应用源码发布。`nexus project deploy --version` 中的裸 `--version` 只打印 CLI 自身版本并零 API 调用。

### 17.5 完成判定

- 不可修复或预算耗尽时 fail-fast，保留错误码、operationId/runId 与脱敏 `[hint]`；禁止无变化无限重试。
- 只有对应 deploy/pipeline 达到 succeeded、生产 URL 已回写且健康检查通过，才报告发布成功。
- 一句话：普通应用源码发布由项目 source policy 决定 manual branch 或 snapshot；`codingMode` 只选择 self-heal executor；Task Studio pipeline 只发布有代码历史的非空 task。

---

## 18. CCloud 发布排障（跨层诊断）

> **全文已提取到 [`references/ccloud-release-triage.md`](references/ccloud-release-triage.md)**
> （分层定位 / 证据脱敏 / 源码身份核对 / npm·构建诊断 / 桥接错误当外层包装 / 权限矩阵 / 生产验收）。
> Agent 处理 ccloud 发布失败、`GitLab archive download failed (HTTP 406)`、`CCLOUD_BUILD_FAILED`、发布后 `unknown`、`请求Gitlab仓库不存在` 时直接读 reference 文件。

**核心原则**：E2B 预览沙箱与 CCloud 生产发布是两套独立系统，互不证明。`GitLab archive download failed (HTTP 406)` 是**桥接层瞬时错误，非根因**--代码侧已加固（`materializeGitlabWorktree` 单次有界重试 + 按状态码分流的 `[hint]`）；先按 reference §5.1 用 `nexus project show`（`ccloudVersionId` / `ccloudAppUrl`）+ ccloud 构建状态验证实际发布是否已成功，再决定是否重试，绝不猜测式重复部署。

**用户自有仓库边界（2026-08-31）**：`agi-vibe` 只用于项目未绑定仓库时的自动建仓；已有 `gitlabUrl` 必须保持用户配置优先。新建/设置/转换的新输入只接受完整 HTTPS URL（拒绝 SSH、HTTP、内嵌凭据、query/fragment）；存量未修改的 HTTP(S) 绑定继续兼容。Control Plane 用用户 PAT 做 GitLab API/push/member grant，但不会把 PAT 传给 CCloud；build-template 参数仍在仓库与平台受管 GitLab 同源且无显式端口时，把权威 HTTP(S) URL 派生为 `git@host:path.git`，由鲸云受管 `gitlab-robot` SSH 身份拉取；外部实例/显式端口保持规范化 HTTP(S)。若受管仓库成员已是 Reporter+ 仍报无权限，先核对模板 detail 中的 SSH URL，再排查鲸云侧 SSH key/pull credential。
