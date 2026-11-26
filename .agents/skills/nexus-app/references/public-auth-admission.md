# 公网认证发布准入（唯一流程）

> **源码状态（北京时间2026-09-22核对）：2026-09-20本地候选已随后续提交进入当前 `main`（本轮固定HEAD `4f3670105`）。CLI/运行时制品和线上验收需独立证据，不得据此宣称已发布。** 本文只定义 `nexus-app` 的发布前 auth admission 流程；不得据此宣称新 CLI capability 已上线。平台 SSO 以 `nexus-app` §16 与 `docs/technical/control-plane/01-infrastructure/01-06-public-application-access-and-auth-boundary.md` 的托管 OAuth 为权威；平台托管配置提供应用所需凭据，不进入通用 Portal SSO 的 CAS/IAC 配方。

## 1. 顺序与判定边界

1. 每次 app-source / app-pipeline 发布先完整通过 `project-sync`。
2. 若本次使用远程 `main` 手工发布源，先执行 `nexus project update [id] --deploy-branch main --deploy-branch-mode manual`；该配置变化会改变 `runtimeFingerprint`，因此必须在配置后重新读取 status/review。
3. 在配置后的精确 branch/source 上执行 auth admission；它只判定“本次发布是否需要认证处置”，不是 SSO 完整性判定。
4. `data.admission.decision=disabled` 时只表示认证发布门禁关闭，OAuth callback 继承、普通 build/source/port/health 与业务安全检查仍独立执行。
5. `static_no_auth` 仅在当前 branch/source/runtime exact binding 有效时允许继续普通发布流程。
6. `authentication_required` 才进入下述安全二选一。已经按 §16/01-06 完整接入并可验证的 SSO，直接完成既有验证与发布门禁，无需反复弹同一选择。
7. API config/provenance 读取失败必须返回并按 `{ enabled: null, decision: "unavailable" }` 处理；旧服务缺少 `data.admission` 或 decision 未知时同样视为 unavailable，不可猜成 `false`，不得继续发布。

发布来源查询使用 `GET /api/v1/projects/:id/deploy/bridge`，仅返回 `{data:{deployBranchMode:'manual'|'auto',deployBranch:string|null}}`；同 POST 的 project admin RBAC 与共享配置读取 helper，不读密钥、不获取可能解密 API Key 的完整项目详情。这个 GET 只决定发布来源，不替代 public-auth status/review，也不放宽 POST/service 两次权威配置校验。manual 的 `sourceLifecycle:'preserve-configured-branch'` 只跳过发布后分支 promotion/cleanup；branch/SHA/fingerprint/provenance 准入与修复后重新同步、认证验证不变。

OAuth callback 继承与 auth admission 门禁分离：一个状态不能推出另一个状态，关闭或开启 OAuth 继承也不能绕过 admission。

## 2. CLI 能力发现与只读状态

先使用项目 shim，并在任何请求或源码修改前验证当前平台固定版本提供的命令：

```bash
export PATH="$PWD/.insforge-nexus/bin:$PATH"
nexus project public-auth --help
nexus project public-auth status --help
nexus project public-auth branches --help
nexus project public-auth request --help
```

旧安装若缺少命令，遵守 Control Plane 的平台固定版本/升级 policy 后重新验证 `--help`；不得任意安装 latest tag，不得绕过项目 credential 使用裸 HTTP 请求，也不得假造 capability 已发布。能力仍缺失时停止本次发布并报告本地候选/外部未发布状态。

CLI 合同：

```text
nexus project public-auth status [id] [--branch B] --output json
nexus project public-auth branches [id]
nexus project public-auth request [id] --branch B --reason R --expected-source-sha SHA --expected-runtime-fingerprint FP --attest-no-authentication --attest-no-private-dependencies
```

- `status` 保留原 GET JSON envelope，并读取 `data.current`、`data.evaluation`、`data.request`、`data.canRequest`。申请分支权威来自同一响应的 `data.deployBranch.stable` 与 `data.deployBranch.branch`，不是 `branches` 列表的排序或保护属性。
- 新增 `data.admission = { enabled: boolean | null, decision: "disabled" | "static_no_auth" | "authentication_required" | "unavailable" }`。
- `branches` 读取同一路由的 `view=branches`，使用 `data.branches[].name/default/protected/committedAt`；这是只读事实，不由模型猜测。
- `request` 调用原 POST request + notification；它只创建申请，绝不是批准。

## 3. 需要处置时的安全二选一

当且仅当最新 status 为 `authentication_required` 且现有 SSO 尚未完整可验证时，真实使用宿主可用的结构化提问工具 `AskUserQuestion`、`AskQuestion` 或 `request_user_input`，只提供两个选项：

1. **申请公共认证豁免**
2. **集成CVTE Portal SSO**

这是安全处置选择，不是更换 deploy 入口，也不问“改选部署目标”或“选择部署方式”。取消、超时、空答复、未知值或工具异常时不得自动选择，必须停止并等待用户明确答复。若宿主无结构化提问工具，只发送单轮明确文本列出上述两项，然后等待；不得在同一轮假定答案并继续。

## 4. 选择“申请公共认证豁免”

### 4.1 冻结真实分支与用途

- 先读取 status 的 `data.deployBranch.stable`；仅为 `true` 且 `data.deployBranch.branch=B` 时，当前已配置的稳定 manual 分支 `B` 才是申请来源；同时保留原有 `data.canRequest`、快照、用途与用户声明条件。不得猜测 `main`，也不以 `default && protected`、最近提交或列表成员身份代替该权威。
- 再读取真实分支列表确认 `B` 存在，并使用 `status --branch B` 重新核验配置及精确来源。其他分支仅用于只读查看，不得把查看结果直接转为 request。auto、未配置、临时分支、缺少稳定性字段或列表中不存在 `B` 时均不得发送 request；若用户明确改选发布策略，沿既有设置流程完成后重新读取，不自动改写配置来满足豁免。
- `nexus deploy --source . --branch ...` 只属于 auto snapshot 的 unique `deploy/*` 诊断 label，不是构建审批 branch，绝不能拿它固定豁免来源。
- 结合应用描述、当前代码、依赖、运行命令与访问路径核验真实用途。只有无需登录、无私密数据/服务依赖的纯静态公开应用可申请；Vite/SPA、框架、文件后缀、缺少某个 auth 依赖或历史描述都不能自动放行。
- 发现动态鉴权、refresh/session、受保护 Database/Functions/Storage/Realtime、私密 upstream、服务端密钥或其他私密依赖时，不得虚假声明为静态，返回 SSO 路径。

### 4.2 用户理由与双声明

- 理由必须由用户填写，长度 `20..2000`；模型不编造或代写理由。
- 用户必须亲自确认 `no-authentication` 与 `no-private-dependencies` 两项声明；模型不代勾、不从“看起来静态”推断同意。
- 任一声明不明确、源码证据冲突或用途未知时停止，不发送 request。

### 4.3 精确 snapshot 请求

1. 对已配置的稳定 manual 分支 `B` 重新执行 `status --branch B`，再次核对 `data.deployBranch.stable=true`、`data.deployBranch.branch=B`，以及本地提交与远端所选分支提交一致；任一变化停止，不沿用先前读回。
2. 只使用响应中的精确 `sourceSha` 与 `runtimeFingerprint` 发送一次 request；绝不能自动改用 `latest`、当前最新分支或另一个 snapshot。
3. 成功后展示 `data.request.id`、实际 `data.request.status`（通常为 `pending`）、`data.request.notificationStatus`（`pending|sent|failed`）和 `data.notification.{ok,code}`，并暂停本次发布，等待独立 Platform Admin 审批。通知未知/失败不撤销申请，也不自动重发。
4. `pending`、邮件已发送或 HTTP 201 都不是豁免，更不是批准。
5. POST 失败或 timeout 时先用 GET status 读回并按 request/source/fingerprint 去重；不盲目重试 POST，避免重复申请与通知。

批准后必须重新执行 `project-sync`，重新读取当前 source policy 对应的 branch/snapshot status，并要求 `evaluation.valid=true` 且 branch、`sourceSha`、`runtimeFingerprint`、provenance 与批准记录 exact binding 一致。任何配置变化都会使旧 fingerprint 失效；任何不一致都停止发布，不得自动换 `latest`、另一分支或另一 snapshot。manual 必须保持获批的 `manual+B` 配置（`manual+main` 仅是 `B=main` 的实例），再 review/status，最后只运行 `nexus deploy [id]`；auto snapshot 的 `deploy/*` label 仍不是审批来源修复手段。

## 5. 选择“集成CVTE Portal SSO”

纯静态审批会在申请/批准时对固定提交执行有界源码矛盾检查；发现认证调用/鉴权守卫/四路由代理即拒绝，读源失败不得批准。无命中不替代管理员人工核验；旧审批缺源码检查证据或分支/运行配置变化仍无效，不得手改 config 复活。`nexus project show` 可查看服务端既有准入/有效性投影，但不证明 SSO 或生产发布就绪。

### 5.1 只使用现有 scaffold 与共享核心

先读取当前源码/帮助，再使用真实命令：

```text
nexus integrate run auth --framework <fw> --project <id> --dry-run
nexus integrate verify
nexus integrate doctor [--apply]
```

不要推荐任何未由当前源码与 `--help` 证实的 audit 子命令。先 dry-run 审查平台 scaffold；需要落盘时复用现有 scaffold、共享 API 与四路由代理核心，不手写第二套 OAuth。发现缺失或不完整时只修业务接线，保留当前 WIP，不覆盖已有业务实现、`insforge-app.mjs`、native manifest、Dockerfile 或业务 session 路由。

### 5.2 框架与 canonical host matrix

以 01-06 的实际 `SUPPORTED_FRAMEWORKS`/穷举 host mode 为准，不凭名称猜兼容：

| 项目识别                                        | canonical host mode     | 要求                                                                                              |
| ----------------------------------------------- | ----------------------- | ------------------------------------------------------------------------------------------------- |
| Next / Next.js                                  | `nextjs-route-handlers` | 使用生成的 route handlers 与现有 Next health 契约                                                 |
| React / Vue / Svelte / Refine（常见 Vite 构建） | `node-static-server`    | 固定服务 `dist/`，认证与 `/healthz` 优先；Vite 不是免认证证据                                     |
| Node / Express                                  | `node-app-server`       | 复用根 `insforge-app.mjs` 业务 handler，不自行 `listen()`                                         |
| Python / Rust / Go                              | `native-process-server` | Node 网关持有 OAuth；原生进程仅经固定 loopback HTTP 承载业务                                      |
| Astro / Nuxt / HTML / 泛 Vite 标签              | 不静默新增枚举          | 先由实际源码与 CLI 解析为上述受支持 framework/host；无法落入 01-06 穷举枚举时停止，不自制 adapter |

所有 host 必须复用四条精确 auth route：`GET /api/auth/public-config`、`GET /api/auth/oauth/portal`、`POST /api/auth/oauth/exchange`、`POST /api/auth/logout`；拒绝通配 `/api/auth/*` 与应用侧 `/api/auth/oauth/portal/callback`。

### 5.3 代码、镜像与会话验收

- 浏览器配置保持同源，`baseUrl=window.location.origin`；私有 upstream 只在服务端。
- Node/native 检查实际最终镜像 `RUN`、`COPY`、canonical `PORT`、`/healthz` 与启动命令；原生 3001 只用于 loopback，不是公网端口。
- 现有业务 session 路由、回调与授权逻辑必须继承，不把参考项目路由强制复制到所有项目。
- 最终验证覆盖 redirect allowlist、CSRF、Cookie 安全属性、refresh、登出和身份/权限边界。
- `scaffoldReady` 不等于 `productionReady`；runtime-readback、首页 200 或静态 verify 也不等于生产 SSO 完整。

完成修改后按顺序：本地 tests/build → 再次 `project-sync` 收敛 → 按当前 source policy 重新 status/review → 通过对应 deploy 入口并消费 SSE 到终态 → 实际公网浏览器验证登录、刷新、用户 UUID 映射与业务 session。manual 失败只修复远程 branch 后重走同步与 auth，不自动改本地重包。任何 Portal、DNS/TLS、Apply、真实浏览器、业务 session 或外部发布未验证项都显式标为 **OPEN**，不得用本地候选证据关闭。
