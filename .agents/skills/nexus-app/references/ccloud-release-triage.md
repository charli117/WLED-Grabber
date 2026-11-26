# CCloud 发布排障（跨层诊断）

> 从 `docs/tmp/nexus-ccloud-release-triage` 验证技能提炼。发布失败时先按本流程定位故障所在层级，再决定改代码 / 配置 / 基础设施。
>
> **命中**：`GitLab archive download failed (HTTP 406)`、`archive download failed`、ccloud 发布失败、`CCLOUD_BUILD_FAILED`、发布后 `unknown`、`请求Gitlab仓库不存在，或没有权限`。

## 核心原则：两套独立系统

**E2B/Nexus 预览沙箱与 CCloud/鲸云生产发布是两套独立系统。** 预览失败不能证明生产发布会失败；生产构建失败也不能证明由 E2B 导致。不要因为预览 URL 无法访问就新建沙箱或改产品代码。

## 1. 排查前先判定路径

每次排查先明确用户问的是哪一条链路：

| 链路                 | 首先收集的证据                                     | 可以证明                         | 不能证明                      |
| -------------------- | -------------------------------------------------- | -------------------------------- | ----------------------------- |
| E2B / Nexus 预览沙箱 | `nexus preview list --output json`、预览日志       | 沙箱生命周期/健康/URL            | CCloud 部署状态               |
| Nexus 发布入口       | app-source operation SSE 或 Task pipeline logs SSE | 项目模式、入口、阶段/部署操作    | CCloud 构建模板本身是否正确   |
| GitLab 源码          | 远程分支/引用 + 受限项目同步校验                   | 桥接端能取得哪个确切提交         | CCloud 权限或 npm 依赖        |
| CCloud / 鲸云构建    | 结构化构建历史 + 任务状态                          | 安装/构建/镜像/路由/灰度阶段失败 | 浏览器/VPN 对预览 URL 的访问  |
| 生产服务             | `ccloudAppUrl` + 一次 HTTP 健康检查                | 已发布前端的服务状态             | BaaS 端点健康（除非另行检查） |

普通应用源码统一使用 `nexus deploy --source .`；`codingMode` 只选择 self-heal Agent。只有原始意图就是发布非空 Task 时才使用 `nexus pipeline run <task-id> --target deploy`。

## 2. 建立小而安全的证据记录

只记录：`codingMode`、GitLab 仓库 URL + 目标分支/引用、CCloud 应用 ID / 构建模板 ID / 版本 ID / `ccloudAppUrl`、部署阶段 / 操作 ID / 脱敏错误码 + `[hint]`、生产 HTTP 状态码 + 响应耗时。

**绝不能**把 `.insforge-nexus/link.json`、`.npmrc`、Authorization 头、Cookie、令牌、完整 CI/SSE 原始日志复制到对话/工单/提交/技能中。日志暴露凭据或未脱敏制品仓库配置 -> 立即停止传播、限制日志访问、请平台负责人修复脱敏、轮换可能泄露的凭据。

部署命令必须保持连接到最初的流式会话直到该会话退出；不要因另一个状态页较慢或第一次输出暂时不明确就重复发起部署。

## 3.1 CCloud 应用上下文阻断（不可归因于代码）

如果 `trigger-build` 返回 `CCLOUD_APP_CONTEXT_MISMATCH`，或脱敏提示包含 “bound appId is outside the current credential or cluster context”，故障层级是 CCloud 集成身份，不是业务源码、构建命令或 `codingMode`。`ccloudAppId` 已存在但模板/版本/URL 尚为空，通常表示首次发布尚未完成；不要为了填充这些结果字段手工伪造数据库绑定。

- 停止无条件重试和 self-heal；先保留当前 app-source operation 或 Task pipeline run 的独立证据，不要切换入口制造第二条并发发布。
- 将 `nexus project show --output json` 的非敏感绑定字段、operationId、结构化 `requestId`（上游未提供时保持 null）、错误码和 `[hint]` 交给平台运维；不得伪造 requestId。
- 运维先通过 Admin/系统设置核对加密的 `system_settings.deploy.CCLOUD_CLI_TOKEN`（canonical），并在该凭据的 tenant/team/project/cluster 上下文验证 appId 可见。仅当数据库查询成功且 DB 行不存在时，才使用 deployment env 的 `CCLOUD_CLI_TOKEN` / `CCLOUD_API_KEY` 作 bootstrap/migration fallback；数据库行存在、显式为空或解密失败时 fail closed。不要把 K8s Secret 作为默认首选，也不要默认要求重启 Pod。只有同一上下文确认 appId 不存在后才允许清理/重建绑定；修复后按原入口重跑：app-source 继续 `nexus deploy --source .`；原本的非空 Task pipeline 才继续 `nexus pipeline run <task-id> --target deploy`。

## CCloud RELEASE 两版本槽位阻断

出现 `Cannot free a CCloud RELEASE version slot` 或“最多只允许两个上线版本”时，先区分**实时流量状态**与 Nexus 数据库绑定：

1. 运行 `ccloud-cli search app --key-word <appId> --search-type 2`，读取结果中的 `clusterId`。`psdcloudId` 是项目域 ID，不能传给 `--cluster-id`。
2. 用真实集群执行 `ccloud-cli app detail --app-id <appId> --cluster-id <clusterId>`，核对两个 RELEASE 的 `appVersionId` 与 `trafficWeight`。
3. 历史版本的 `ccloudVersionId` 可能在旧实现中于切流前写入，因此不证明它仍承载流量；创建成功、切流失败时，它可能正是 0% 的陈旧绑定。
4. 新版 control-plane 对破坏性清理只使用 `app detail`：删除实时明确为 0% 的 RELEASE（即使它等于历史陈旧绑定），回读确认后把剩余实时版本作为 canary retain；新版本仅在切流成功后写入 DB。detail 不可用、流量字段缺失/未知、两个版本都带流量、删除未生效时均 fail closed。
5. 不要仅根据绑定手工删除版本，也不要把正在承载流量的版本降权或删除；生产写操作仍由平台运维在确认实时权重后执行。

## 3. 核对源码身份与 GitLab 可达性

1. 读本地远程地址 + 当前提交。
2. 与 `nexus project show --output json` 比对。
3. 确认目标远程分支（通常 `main`）存在且包含预期提交。
4. 本地 Git 凭据无法读取/推送仓库 -> **不要**据此认定 Nexus 没有 GitLab 权限（本地终端凭据 / 项目同步受限凭据 / CCloud 归档客户端是彼此独立的访问域，见 §6 权限矩阵）。
5. 项目提供 `project-sync` 流程时走该受限已批准通道；用 `HEAD:main` 普通快进推送，绝不强制推送（除非用户明确授权重写历史）。

迁移过的项目：先确认 Nexus 控制面绑定了正确的应用和模板，才能删除/忽略过时发布描述文件。不要仅因 DB/表单/API 含历史项目名就重命名它们（独立的数据契约迁移）。

## 4. 按依赖顺序诊断 npm 与构建失败

始终定位**最早失败的阶段**。缺少 `dist` 目录通常是下游症状，不是首要原因。

### A. `npm ci` 报 `EUSAGE` / 锁文件缺包 / 同级依赖解析差异

1. 全新临时目录，用与 CI 相同的 Node/npm 大版本 + 解析参数复现。
2. 检查 CI 默认同级依赖解析方式是否与仓库本地 `.npmrc` 不同（本地 `legacy-peer-deps=true` 时务必测试默认/严格模式）。
3. 用 CI 实际解析方式重建锁文件：
   ```bash
   npm install --package-lock-only --ignore-scripts --no-audit --no-fund --legacy-peer-deps=false
   ```
4. 目标模式下重新执行干净 `npm ci` -> 生产构建。
5. 提交修复后的锁文件并 push，再重试部署。

不要为压制锁文件错误把传递依赖（如嵌套 Webpack 辅助包）直接加进 `package.json`--除非应用确实直接导入它，正确修复通常是得到一份与 CI 解析器兼容的完整 `package-lock.json`。

### B. CCloud 报 `COPY dist` 或缺少输出目录

先确认是否真正执行并成功完成了 `npm ci` 和 `npm run build`：

- 依赖安装失败 -> 先修锁文件；`dist` 缺失只是下游症状。
- 安装成功但模板没执行应用构建就复制 `dist` -> 构建模板配置错误。标准前端通常应 `npm ci && npm run build`。
- 模板编辑被拒 -> CCloud RBAC 权限问题（**不证明** GitLab 访问或 Nexus 部署权限缺失）。
- 因模板编辑被拒而需紧急制品绕过 -> 隔离在主工作区外、排除密钥与控制面链接文件、明确记录为临时措施、把模板正常修复列为必需后续项。不要悄悄让构建产物成为永久源码事实来源。

### C. Docker `COPY failed`（build context 缺失文件）

NDJSON 构建日志里 `Step N : COPY <src> <dst>` 紧接 `COPY failed: file not found in build context`（或 `COPY failed: stat ... no such file or directory`），是真根因 —— **不要**被同次 self-heal 期间 GitLab archive HTTP 406 瞬态噪音（§5）掩盖。

- 最常见于平台生成的 Python Dockerfile：模板从 repo root `COPY requirements.txt ./`，但项目源码（含 `requirements.txt`、`main.py`）在 `backend/` 子目录。
- **诊断**：`docker/copy-failed` 规则（commit ff535bc6a）现把 `COPY failed` 升级为专属 `[hint]`（指向 build context 缺失文件 + 子目录修复路径），不再落 `build/unknown`。属 self-healable。
- **修复**：在 repo root 放缺失文件（`requirements.txt` 可镜像子目录，`main.py` 作 shim re-export 子目录 app），或提交自定义 `Dockerfile` 从正确子目录 `COPY`。详见 `deploy-production.md` §3.1。
- 区别于 `ccloud/post-build-stage-failure`（`mv . docker-build-ctx` busy / `cp Dockerfile-jenkins-local` 缺失）—— 那是 ccloud 模板后置阶段缺陷（non-code-fixable），发生在 `docker push` 之后；`COPY failed` 发生在 `docker build` 期间，是仓库布局问题（code-fixable）。

## 5. 桥接错误当外层包装（HTTP 406 / `unknown` 非根因）

**重点**：`GitLab archive download failed (HTTP 406)` 或灰度/路由后出现的 `unknown`，都**不足以单独作为根因结论**。

### 5.1 HTTP 406 的代码侧行为（已加固）

`materializeGitlabWorktree`（deploy 自愈克隆分支时调用，`src/lib/gitlab-provision.ts`）对 HTTP 406 已做加固：

- **单次有界重试**（默认 1s 退避）--406 是 GitLab/nginx 内容协商的瞬时桥接错误，重试常自愈。
- **按状态码分流的 `[hint]`**：
  - `406` -> 诊断性 hint：瞬时桥接错误，非 PAT/分支问题；用 `nexus project show`（`ccloudVersionId` / `ccloudAppUrl`）+ ccloud 构建状态验证实际发布状态；若发布已成功则无需操作。
  - `401/403` -> PAT scope/expired（认证失败，非分支问题）。
  - `404` -> 分支不存在或仓库不可访问（GitLab 对不可访问仓库也返回 404）。
- 即便看到 406，**先验证发布是否已成功**，再决定是否重试。

### 5.2 验证发布实际状态

1. 有受限访问时，用哈希等非敏感比较方式，将桥接快照关键文件（`package.json` / 锁文件 / `.npmrc`）与目标提交比对。
2. 通过已批准 CLI / 项目工具取**结构化** CCloud 构建/任务状态（阶段 / 状态 / 错误码 / 脱敏提示），不要原始构建日志。
3. 判断失败发生在：源码获取 / 依赖安装 / 应用构建 / 模板打包 / 镜像·路由 / 灰度 / 桥接响应本身。
4. **每次重试只改变一个已验证的条件**；绝不猜测式重复部署。

若桥接流以含糊错误结束，再次执行 `nexus project show --output json`：新的 `ccloudVersionId` + 健康项目状态 + `ccloudAppUrl` 的成功 HTTP 检查，可以证明发布已成功--即使桥接响应不完整。

## 5.3 用户自有仓库的 CCloud clone URL 边界

当项目绑定已有 GitLab 仓库时，`projects.gitlabUrl` 是用户权威配置，`agi-vibe` 默认 group 不得覆盖。排查 `请求Gitlab仓库不存在，或没有权限` 时同时核对两种表示：

- Control Plane / GitLab API：新建、设置和 local→remote 新输入必须是 HTTPS URL，例如 `https://gitlab.example/team/repo.git`；SSH/scp-like 地址不作为项目绑定。未修改的历史 HTTP(S) 绑定仍可由兼容链读取；用户 PAT 只用于 API、snapshot push 和成员授权。
- CCloud build-template：当仓库与平台配置的受管 GitLab 同源且无显式端口时，派生无凭据 SSH clone URL，例如 `git@gitlab.example:team/repo.git`，由鲸云受管 `deploy.ccloud_ci_gitlab_user` SSH 身份拉取；外部实例或显式端口保持规范化 HTTP(S)。

CCloud build-template 当前没有用户 PAT/credential 参数，禁止把 PAT 拼入 URL 或 argv。若受管标准端口仓库的 template detail 仍是旧自动仓库或 HTTPS URL，属于模板 source 参数异常；若已是目标 SSH URL 且 `gitlab-robot` 为 Reporter+，再归因于鲸云侧 SSH key/pull credential。外部实例/显式端口使用 HTTPS 属于预期行为。

## 6. 权限矩阵（不要笼统称"权限问题"）

| 能力                          | 常见身份                      | 不能由它推断的能力           |
| ----------------------------- | ----------------------------- | ---------------------------- |
| 本地 `git fetch` / `git push` | 开发者终端凭据                | Nexus 项目同步或 CCloud 访问 |
| 项目 GitLab 同步/快照         | Nexus 受限 GitLab 凭据        | 本地终端 Git 访问            |
| CCloud 源码归档/构建          | CCloud/Nexus 集成身份         | 构建模板编辑权限             |
| CCloud 构建模板更新           | CCloud 编辑者/管理员角色      | GitLab 仓库读取权限          |
| 浏览器访问预览/生产           | VPN / 入口 / SSO / 浏览器会话 | 仅凭部署成功无法推断         |

避免"某一个凭据检查失败 -> 所有平台集成都无权限"的常见误判。

## 7. 用生产验收和诚实交接结束

前端生产发布：从 `nexus project show --output json` 的 `ccloudAppUrl` 取 URL（**不要**把 `externalUrl` BaaS 数据面端点当前端生产 URL，见上文发布路径与证据约束）。对 `ccloudAppUrl` 做一次 HTTP 健康检查，报告：

- 结果：已发布 / 失败 / 仅部分验证；
- 可用时的 CCloud 版本 ID + 生产 URL；
- HTTP 状态码或脱敏连通性结果；
- 若应用启用浏览器 Auth/Portal SSO，必须完成 [`portal-sso-same-origin.md`](portal-sso-same-origin.md) §5；首页健康 200 不能替代 refresh Cookie 与身份映射验收；
- 尚未解决的确切根因 + 负责人（如需管理员更新 CCloud 模板命令）；
- 是否使用了制品绕过方案及为何只是临时措施。

结束前明确区分：

- 尚待独立修复的预览/E2B 问题；
- 已修复的生产阻断问题；
- 已成功发布但仍有待清理配置债务的生产服务。
