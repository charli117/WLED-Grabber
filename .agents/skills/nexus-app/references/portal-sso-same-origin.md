# Portal SSO 浏览器同源数据面契约

> **2026-09-17 v1.8 发布准入（本地验证通过，未发布）**：`PORTAL_APP_OAUTH_ENABLED` 只控制平台 callback 继承与 Apply；独立 `deploy.public_auth_gate_enabled` 默认 `true`，决定 GitLab 源码部署是否必须满足本契约或持有精确 revision 的 Platform Admin `static_no_auth` 人工豁免。不得从 OAuth 开关推导门禁，不自动迁移生产值；详见[增量记录](../../../../docs/fixes/2026-09-17-public-auth-gate-and-static-exemption.md)。
> **2026-09-18 流程收敛（本地候选，未发布）**：发布前认证处置、结构化二选一、豁免申请与 exact binding 只遵循 [`public-auth-admission.md`](public-auth-admission.md)（canonical path: `references/public-auth-admission.md`）。本文件只保留 §16/01-06 托管 OAuth 的同源实现与验收；admission 与 OAuth callback 继承互相独立。

> **2026-09-20 共享核心扩展（本地候选，未提交、未发布）**：`PORTAL_PROXY_ROUTES` 在原同源四路由之外补入 `POST /api/auth/refresh`、`GET /api/auth/sessions/current`、`POST /api/auth/sessions/current`，共 7 组 method/path。依据是**可证的必要性**（01-06 §8.1 要求「只在目标 SDK/Network 证明必要后补充」）：上游 refresh cookie 的形状为 `insforge_refresh_token=…; Path=/api/auth`（见 §1 与 `public-auth-integration.test.ts` 的 cookie 用例），浏览器只会在 `/api/auth` 前缀下携带它；这 3 组一旦被网关 404，应用既无法按本文 §2 完成同源续期（`https://<app-public-origin>/api/auth/refresh`），也无法在 OAuth 回调后读取会话。命中该必要性的实例：`bom-diff-analyzer` 的浏览器客户端在启动与 401 重试时经官方 SDK 调用 `GET /api/auth/sessions/current` 与 `POST /api/auth/refresh`（`client/auth-client.js` 的 `inspectSession`/`refreshAccessToken` + SDK `getCurrentUser`/`refreshSession`）；应用侧代理已按同一 7 组 method/path 实现并通过回归。Next.js 的 Route Handler 生成按路径合并多方法（一个 path 一个 `route.ts`）。其余 `/api/auth/*`、通配匹配、Database、Functions 与 WebSocket 仍不在该生成白名单。

> **2026-09-17 v1.6 边界（历史）**：仓库生成器以 `src/lib/insforge-portal-auth-proxy.mjs` 复用同一共享核心；Next.js 保持 Route Handlers；React/Vue/Svelte/Refine 使用 Node 静态宿主；Node/Express 使用应用宿主；Python/Go/Rust 使用共享 native process supervisor。`/api/auth/oauth/portal/callback`、通配 `/api/auth/*`、Database、Functions 与 WebSocket 不在该生成白名单。本地适配回归已通过，生产验收仍独立进行；结果始终不得标记 `productionReady: true`。

> 该骨架的 `sessionMode` 固定为 `bff-handshake`，独立浏览器客户端明确设置 `autoRefreshToken: false`；这是代码合同，不是 BFF session 实现。共享核心现覆盖登录握手与会话读取/续期，但业务数据面能力（Database、Functions、Storage、AI、Realtime）与会话授权仍由项目另行实现、审计并验收，不能复用或扩称这些路由骨架。

本文区分平台生成的 Portal 登录握手代理与项目自行维护的长期数据面代理，避免把两者混成一个自动准入合同。

## 1. 架构结论（MUST）

平台生成的浏览器认证客户端必须以**应用公开 origin**作为 `baseUrl`，并只调用以下精确路由（登录握手 + 同源会话读取/续期）。若项目还需要 Database、Functions、Storage、AI 或 Realtime，则由项目另行实现、审计并验收对应同源能力；这些能力不会因存在共享核心骨架而自动获准。

- `GET /api/auth/public-config`
- `GET /api/auth/oauth/portal`
- `POST /api/auth/oauth/exchange`
- `POST /api/auth/logout`
- `POST /api/auth/refresh`
- `GET /api/auth/sessions/current`
- `POST /api/auth/sessions/current`

后三组与 refresh cookie 的作用域 `Path=/api/auth` 对齐：浏览器只在该前缀下携带 cookie，因此续期与会话读取必须由同源网关转发，改由其它命名空间（如 `/api/session/*`）承载会因拿不到 cookie 而必然失败。

需要长期 refresh 的项目仍必须保证浏览器请求形如：

```text
https://<app-public-origin>/api/auth/refresh
```

而不是：

```text
https://<nexus-data-plane-origin>/api/auth/refresh
```

平台共享核心（登录握手 + 同源会话读取/续期）的浏览器配置示例：

```ts
import { createClient } from "@insforge-nexus/sdk";

export const client = createClient({
  baseUrl: window.location.origin,
  anonKey: import.meta.env.VITE_INSFORGE_ANON_KEY,
  autoRefreshToken: false, // 平台默认骨架只承载 BFF handshake
  telemetry: false,
});
```

- `window.location.origin` 是浏览器侧地址。
- `src/lib/insforge-browser-auth.ts` 是独立浏览器认证客户端；Node/Express 通用后端 client 不因本集成而改写。
- Nexus 上游地址只能保存在服务端 `INSFORGE_BASE_URL`，不得进入 `VITE_*` bundle。
- Vite 的 `/api`、`/functions` dev proxy 只覆盖开发环境；生产部署必须存在等价的服务端/边缘代理。
- 明确无需登录且经验证应用描述、源码、运行时一致的纯静态应用可免登录；Vite/SPA 拓扑、源码 flag 或缺少 auth 依赖均不是自动豁免证据。存在 Auth/refresh/受认证 Database/Functions 证据的应用仍走本契约。

## 2. 为什么跨站刷新会形成登录循环

典型网络证据：

```text
Request URL: https://<nexus-data-plane-origin>/api/auth/refresh
Sec-Fetch-Site: cross-site
Sec-Fetch-Storage-Access: none
Cookie: <missing>
```

请求可能仍携带 CSRF header，但这不代表会话完整。若浏览器没有发送 Nexus 的 HttpOnly refresh cookie，刷新接口会返回 `401 Unauthorized`；应用随后把用户送回 Portal 登录，形成循环。

优先按以下顺序判断：

1. OAuth 回调已经成功，但随后 `/api/auth/refresh` 401：先查同源/Cookie，不要重写 OAuth state 或 callback 解析。
2. `Sec-Fetch-Site: cross-site`：浏览器仍在直连数据面域名。
3. `Sec-Fetch-Storage-Access: none` 且 request headers 中无 Cookie：跨站 refresh cookie 未发送。
4. CSRF header 存在但 Cookie 缺失：这是“不完整的刷新请求”，不是 CSRF 已正确完成的证据。
5. `/api/auth/oauth/portal` 直接报 `AUTH_OAUTH_CONFIG_ERROR`：这是项目 Portal OAuth 配置问题，按主 `SKILL.md` 的配置同步流程处理，不要误判为本节问题。

## 3. 代理行为契约（MUST）

平台生成代理必须使用受支持的精确骨架；自定义等价代理不会自动获得生产准入，也不能以项目例外或扩大代理前缀绕过 preflight。若项目另行实现长期数据面代理，仍必须满足下列安全要求。

### 3.0 生成文件与宿主

- 共享核心：`src/lib/insforge-portal-auth-proxy.mjs`。
- Node 适配：`src/lib/insforge-portal-auth-node.mjs`；根入口：`insforge-portal-server.mjs`。
- 宿主映射：Next.js → `nextjs-route-handlers`；React/Vue/Svelte/Refine → `node-static-server`；Node/Express → `node-app-server`；Python/Go/Rust → `native-process-server`。映射对 `SUPPORTED_FRAMEWORKS` + Refine 穷举，新增框架必须显式选择模式。
- 原生适配：`src/lib/insforge-portal-auth-native.mjs`；仍由同一根入口启动。它只监督固定 loopback 普通 HTTP 应用并复用 Node auth adapter，不是 Python/Go/Rust 三套 OAuth 实现。
- React/Vue/Svelte/Refine 使用 `node-static-server`，认证与 `/healthz` 优先，再可选调用仓库所有者的 `insforge-app.mjs`，最后提供固定 `dist/` SPA。可选模块缺失时允许静态回退；模块存在但加载/执行失败时 fail closed。
- Node/Express 使用 `node-app-server`，并要求 `insforge-app.mjs` 存在。两种模式的默认导出均接收 `(req, res, next)`：handler 可发送/结束 Node response，或调用 Express 风格 `next()` 进入安全静态回退；用户模块不得自行 `listen()`。该 seam 只提供应用实现 BFF session/API 的扩展路径，不生成 session。
- 生成器不覆盖 `insforge-app.mjs`、业务入口、原生 manifest 或 Dockerfile。Python/Go/Rust 保持原生应用源码/二进制，不要求 npm/package.json；平台只生成 auth core、Node adapter、native supervisor 和根入口。
- 原生应用拥有 `insforge-native-app.json`，格式为 `{ "command": ["argv", "..."], "healthPath": "/healthz" }`。命令不经 shell；应用必须使用 supervisor 提供的 `HOST=127.0.0.1`、`PORT=3001`（以及 `UVICORN_HOST/PORT`），不得 wildcard bind。直接运行入口时公开网关 `PORT` 缺省 8080；生产 CCloud 自动注入 frozen canonical port，3001 不得作为公网端口。只有应用健康路径 2xx 后才打开 ingress。退出、signal、超时和监听失败均清理进程组。
- 原生业务请求只转发到 `127.0.0.1:3001`：来访 forwarding/hop-by-hop headers 被清理并重建可信公开 origin；保留 refresh Cookie 不转发/不接受业务覆盖；WebSocket 明确 426。该桥不提供数据库 generic upstream，也不注入 identity、session 或 asserted authorization。
- 所有非 Next 模式保留 `runtime-mount` pending gate；Node/Express 另有 `application-handler`，Python/Go/Rust 另有 `native-application`。dry-run 的 `reason` 汇总启动命令、所需环境变量与 BFF/session 边界。

### 3.0.1 原生 manifest 与启动示例

Python/uvicorn 必须由模块读取 supervisor 注入的 `UVICORN_HOST/UVICORN_PORT`：

```json
{
  "command": ["python3", "-m", "uvicorn", "main:app"],
  "healthPath": "/healthz"
}
```

Gunicorn 使用直接 argv，明确绑定固定 loopback：

```json
{
  "command": [
    "python3",
    "-m",
    "gunicorn",
    "--bind",
    "127.0.0.1:3001",
    "main:app"
  ],
  "healthPath": "/healthz"
}
```

Go/Rust 通常使用：

```json
{ "command": ["/app/insforge-native-app"], "healthPath": "/healthz" }
```

### 3.0.2 原生 Docker 配方

以下是结构配方，不是可直接构建或已镜像的目录清单，也不是生成器强制创建的文件。必须先确定**完整且实际可拉取的 `registry/repository:tag`**，再替换 `VERIFIED_*_IMAGE`；仅处于 `allowedBaseImageRegistries` 内不代表仓库或 tag 存在。可从 `ccloud-cli build-template types` 的 `validBaseImage.registryUrl` / 管理员配置查找候选，再用实际构建身份核验 manifest/拉取权限；目录缺项不等于镜像不存在。不得把 Docker Hub tag 机械拼接到私有 registry，也不得猜测 `ccloud/node` 与 `library/node` 可互换。

- `VERIFIED_NODE_BOOKWORM_IMAGE`：满足既有已知 Node 仓库名准入、Node 22.13+、Debian bookworm（Debian 12）；源码准入接受 `-bookworm[-slim]` 和明确的 `-debian12[-multi]` 后缀，其他拼写仍需独立能力验证。Python donor 还须包含 `/usr/local/bin/node`。`node:22.13.1-bookworm-slim` 只是版本/发行版形状示例，**不证明任何私有同名镜像存在**。
- `VERIFIED_PYTHON_BOOKWORM_IMAGE`：符合准入的 Python 3.11/3.12 `slim-bookworm` 镜像；Go/Rust builder 也须分别选择实际存在的完整镜像。
- 没有满足约束的已发布镜像时，交由 registry 管理方提供/镜像化，不降级到 Node 18、Alpine 或关闭认证来绕过。
- Nexus 的 Dockerfile 预检只校验 registry/运行时源码形状，不证明镜像可拉取；由实际 CI 身份确认。控制面匿名 401/403/404 可能与构建身份不同，不能据此阻断或宣称不存在；不向用户指定 registry 转发平台凭据。

Python：

```dockerfile
FROM <VERIFIED_NODE_BOOKWORM_IMAGE> AS portal-node
FROM <VERIFIED_PYTHON_BOOKWORM_IMAGE>
RUN apt-get update && apt-get install -y --no-install-recommends libstdc++6 \
 && rm -rf /var/lib/apt/lists/*
COPY --from=portal-node /usr/local/bin/node /usr/local/bin/node
RUN node --version
WORKDIR /app
COPY . .
RUN pip install --no-cache-dir -r requirements.txt
RUN test -x /usr/local/bin/python3
CMD ["node", "insforge-portal-server.mjs"]
```

Go：

```dockerfile
FROM <VERIFIED_GO_BUILDER_IMAGE> AS build
WORKDIR /app
COPY . .
RUN CGO_ENABLED=0 go build -o /app/insforge-native-app ./cmd/server
FROM <VERIFIED_NODE_BOOKWORM_IMAGE>
WORKDIR /app
COPY . .
COPY --from=build /app/insforge-native-app /app/insforge-native-app
RUN test -x /app/insforge-native-app
CMD ["node", "insforge-portal-server.mjs"]
```

Rust：

```dockerfile
FROM <VERIFIED_RUST_BUILDER_IMAGE> AS build
ARG APP_BIN=REPLACE_WITH_CARGO_BIN_NAME
WORKDIR /app
COPY . .
RUN cargo build --release --bin "$APP_BIN" \
 && cp "target/release/$APP_BIN" /app/insforge-native-app
FROM <VERIFIED_NODE_BOOKWORM_IMAGE>
RUN apt-get update && apt-get install -y --no-install-recommends libstdc++6 \
 && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY . .
COPY --from=build /app/insforge-native-app /app/insforge-native-app
RUN test -x /app/insforge-native-app
CMD ["node", "insforge-portal-server.mjs"]
```

Python final 限定 3.11/3.12 `slim-bookworm`，复制 Node 后必须独立 `RUN node --version`；Go/Rust final 使用 Node 22.13+ bookworm，并在全部 COPY 后独立 `RUN test -x /app/insforge-native-app`。Rust `APP_BIN` 必须由项目作者替换为真实 Cargo `--bin` 名称，平台不自动推断。

### 3.0.3 CCloud 生产端口与健康检查

- `runDeployAgent` 记录已通过准入的 gateway mode，并传给 `ensureAppVersion`；普通非 gateway 部署不改变。
- `ensureAppVersion` 复用 `resolveCanonicalPort` 的冻结 app/LB 快照，把有效 `PORT=<canonicalPort>` 覆盖写入既有 `0600 --env-vars-file`。禁止把该值拼进 argv、依赖源码 flag 或让项目 env 覆盖它。
- baseline env hash 使用同一有效 gateway env，包含实际注入的 `PORT`。
- Node 静态/应用宿主与 native gateway 的 CCloud health check 强制 HTTP `/healthz`，端口同 canonical port；Next.js 保持现有 health path。
- `8080` 仅为直接运行生成入口时的默认值；生产不按框架默认端口推断。原生内部 3001 保留，源码准入与 preparing 阶段都拒绝 public canonical port 3001。

### 3.1 请求转发

- 保留 HTTP method、path、query、request body 与 content type。
- 设置受信任的 `X-Forwarded-Host` / `X-Forwarded-Proto`，使上游生成的 callback、绝对 URL 与 Secure Cookie 判断仍以应用公开 origin/HTTPS 为准。
- 上游若返回指向数据面域名的绝对 `Location`，必须在确认属于允许的 OAuth/业务跳转后改写为应用 origin；不得把任意外部 Location 静默带回浏览器。
- 不要原样转发应用的整个 `Cookie` header；只提取并转发预期的 `insforge_refresh_token`。其他应用 Cookie 不得发送给数据面。
- 单独透传 `X-CSRF-Token`、`Authorization`（若请求本身携带）及必要的协商头。
- `/functions/*` 若使用流式响应，代理不得缓冲或改写流语义。
- 平台生成 allowlist 只能是上述精确路由（登录握手 + 同源会话读取/续期）。项目自有长期代理若确需 Database、Functions、Storage 或 AI，必须按实际能力逐项审计；禁止把整个 `/api/*`（尤其 admin/control 路由）无差别暴露，也不能把自有扩展写成平台自动准入能力。
- Realtime 还需代理 Socket.IO 的 `/socket.io/*` 并支持 WebSocket upgrade；只配置普通 HTTP 代理不算完成。
- 不得把浏览器 path 改成 Supabase 风格 `/functions/v1/*`。
- 代理上游地址从服务端配置读取；不得回传到 HTML、JS bundle 或公开配置响应。

### 3.2 响应与 Cookie

- 保留上游 status、body、content type 和必要响应头。
- 响应只允许设置或清除预期的 `insforge_refresh_token`；丢弃其他上游 Cookie，避免覆盖应用自身会话。
- 该 refresh Cookie 若带数据面 `Domain=<nexus-domain>`，必须移除 `Domain`，使其成为应用域的 host-only Cookie。
- 除 `Domain` 清理外，保留 `HttpOnly`、`Secure`、`SameSite`、`Path`、`Max-Age`/`Expires` 等属性；不要把 HttpOnly Cookie 改成前端可读 Cookie。
- 若未来允许多个明确命名的 Cookie，必须逐条过滤和转发，不能用逗号错误拼接。
- 登出或失效 Cookie 的清理响应也必须经过同一 allowlist 与重写，否则旧会话会残留。
- `/api/auth/refresh`、session exchange、logout 等认证响应必须 `no-store`，不得被 CDN、反向代理或 Service Worker 缓存。

### 3.3 凭据边界

- 允许浏览器使用项目公开的 anon key；它不等于管理凭据。
- 禁止向浏览器、`/api/config`、日志或错误消息暴露项目管理 API Key、service-role key、平台 token、Portal client secret 或代理上游私密凭据。
- 不得为了绕过 Cookie 问题把管理 API Key 注入浏览器请求。
- 默认 CSP 使用 `connect-src 'self'`。启用 Realtime 时，再精确加入 `wss://<app-host>`（本地开发才允许对应 `ws://<local-host>`）；确需第三方 API 时也只添加精确 allowlist。禁止 `*`，也不要重新放开 Nexus 数据面域名让 SDK 绕过同源代理。

## 4. 配置契约

浏览器运行时配置必须把 SDK 指向应用公开 origin：

- 若项目有 `/api/config`，其中 `nexusBaseUrl`（或等价字段）必须等于当前应用公开 origin，不能返回 Nexus 数据面 origin。
- React/Vue/Svelte/Refine 的 `VITE_INSFORGE_BASE_URL` 必须是应用公开 origin；Next 使用对应公开前缀。服务端 `INSFORGE_PUBLIC_ORIGIN` 必须是同一经验证 origin，`INSFORGE_BASE_URL` 是固定私有 upstream。
- Node `>=22.13` 入口通过内置 `process.loadEnvFile` 加载打包的非秘密 `.env.production.local`、`.env.production`、`.env.local`、`.env`，已注入运行时变量优先。禁止把 service role、client secret 或其他秘密提交到这些文件。
- 项目 `envVars` 会过滤保留的 `INSFORGE_*`；不要建议在该配置面设置 `INSFORGE_BASE_URL` 或 `INSFORGE_PUBLIC_ORIGIN`。
- 生产启动必须是 `node insforge-portal-server.mjs`，或 npm script 精确映射到该命令。自有 Dockerfile 最终阶段须保守证明 `WORKDIR /app`、`COPY . .` 且未由 `.dockerignore` 排除必需文件；dist-only、生成静态镜像或缺失必需文件会被拒绝，平台不自动覆盖 Dockerfile。
- `redirectTo` 继续使用 `window.location.origin + "/auth/callback"`。
- 应用公开 origin 必须同时加入项目 CORS origin 与 Auth redirect allowlist；两者互不替代。
- 生产 Auth redirect allowlist 必须非空，并优先使用精确的 `https://<app-host>/auth/callback`；通配符只允许用于明确受控的预览域。

发布准入补充：

- 是否需要认证处置、如何申请纯静态豁免以及批准后的 exact binding 复核，统一见 [`public-auth-admission.md`](public-auth-admission.md)；不要在本文件复制或推导另一套流程。
- admission 只做发布处置判定，不证明本节 SSO 已完整；`enabled:null/decision:unavailable` 必须停止，不能猜成关闭。
- 已完整接入且可验证的托管 SSO 继续本节生产验收，无需反复弹认证选择。
- `gate=false` 或有效豁免仍执行普通 build/registry/source/port/health preflight，也不删除 callback/凭据/网关或改变 canonical `PORT`/HTTP health。

## 5. 生产验收清单

**源码准入排障（2026-09-19 本地修复，需平台发布后生效）**：生成器 `pendingGates` 是静态待验收清单，不是项目实时失败；一次 Apply 不会自动清空该清单。按 deploy 错误的 `[deploy/public-auth-…]` pattern 和逐项 `[hint]` 排查。受支持 Node 家族的 `22.13+` Debian 标签可准入；`.dockerignore` 按最后匹配生效，`.env.*` 后 `!.env.production` 可保留非秘密运行配置。不要为此关闭认证门禁、反复试 Dockerfile 变体或请求一次性 bootstrap。源码验证不依赖历史成功部署，且既有旧模板会在构建前更新为使用仓库 Dockerfile，不因模板年龄自动删除绑定。

部署 preflight 前先确认数据面策略 Apply/config 已完成 `runtime-readback`；该证据不是共享核心路由的 live check，也不要求试部署应用。发布后仍至少完成以下检查，全部通过才能报告 Portal SSO 集成完成：

- [ ] 应用健康检查返回 200。
- [ ] 若存在 `/api/config`，返回的浏览器 `nexusBaseUrl` 等于应用公开 origin。
- [ ] 同源 `GET /api/auth/public-config` 返回 200，并确认 Portal SSO 已启用。
- [ ] 生产 Auth redirect allowlist 非空、包含精确 HTTPS callback；来自未授权域名的 callback/redirect 被拒绝。
- [ ] 若产品要求 Portal-only，确认 `portalSsoOnly`（或等价配置）已启用，且邮箱密码入口未意外恢复。
- [ ] 完整走一遍 Portal 登录 → `/auth/callback` → 受保护页面；页面刷新后仍保持登录，不再次跳转。
- [ ] Network 中 `/api/auth/refresh` 的 origin 与页面一致，`Sec-Fetch-Site` 不再是 `cross-site`，且请求携带 refresh Cookie。
- [ ] 刷新响应的 `Set-Cookie` 不含外部数据面 `Domain`；`HttpOnly`、`Secure`、`SameSite` 等安全属性仍在。
- [ ] 通过同源 `/api/database/*` 与 `/functions/*` 做最小 smoke test，确认代理 path、状态码和流式行为未被破坏。
- [ ] 验证 Portal 身份、应用用户 UUID、管理员/角色身份映射与改造前一致；代理改造不得创建重复用户或改变授权主体。
- [ ] 浏览器公开配置、bundle、响应与日志中不存在管理 API Key 或 client secret。
- [ ] CSP 的 `connect-src` 默认保持 `connect-src 'self'`，无通配符或数据面直连旁路；Realtime 仅增加应用域对应的精确 `wss://`。

## 6. 旧 Cookie 与首次复验

架构切换前，浏览器可能同时残留应用域和旧数据面域的 Cookie，导致首次验证仍表现为循环登录或身份混乱。

- 首次复验优先使用无痕窗口。
- 或清除应用公开域与旧 Nexus 数据面域的站点 Cookie 后重新登录。
- 这只是清理历史会话，不是长期修复；若新窗口仍出现 cross-site refresh，继续修复代理/baseUrl，不能要求用户反复清 Cookie。

## 7. 发布结果判定

发布 CLI 在灰度、健康等待或日志流断开时可能返回超时式提示。**超时不等于发布失败**，也不等于发布成功：

1. 先读取 operation/run 的最终状态与后续日志。
2. 再检查生产版本、应用健康 200、`/api/config` 与同源 `/api/auth/public-config`。
3. 只有最终状态和生产验收都证明失败时才重试；禁止仅因等待超时立刻重复发布。
4. 最终状态成功但客户端提示超时时，记录该提示与真实终态，避免误改业务代码。

## 8. 平台真相锚点

在平台仓库内更新此规则时，先核对：

- `insforge/backend/src/api/routes/auth/index.routes.ts`：web refresh 同时依赖 HttpOnly Cookie 与 `X-CSRF-Token`。
- `insforge/backend/src/utils/cookies.ts`：refresh Cookie 的 `HttpOnly`、`Secure`、`SameSite`、`Path` 属性。
- `@insforge-nexus/sdk` 当前发布包的 Auth/TokenManager 实现：浏览器 refresh 请求与 CSRF header 行为。

不要仅依据旧项目报告猜测 SDK 或 Cookie 契约。

## 9. 禁止的“修复”

- 禁止仅把 `credentials: "include"` 加到跨站请求后宣称完成；第三方 Cookie 策略仍可能阻断 HttpOnly refresh cookie。
- 禁止把 refresh token 改存 localStorage/sessionStorage。
- 禁止放宽为 `SameSite=None` 作为默认架构替代品。
- 禁止用 `Access-Control-Allow-Origin: *` + credentials。
- 禁止继续让 SDK 指向数据面域名，同时只代理登录 callback。
- 禁止代理平台管理 API、管理密钥接口或与浏览器业务无关的控制面路由。

### 运行时与 upstream 源码准入补充

- `projects.externalUrl` 经既有 `getProjectForDeploy` → `runDeployAgent` → `checkDeployPreflight.publicAuth.upstreamOrigin` 只读传递；所有框架打包的 `INSFORGE_BASE_URL` 必须与此可信项目数据面 origin 一致，拒绝缺失、第三方地址和应用 origin 自指。不能从源码声明反推可信 upstream。
- Node 源码准入解析最终 `FROM` 与 stage alias，要求明确版本的受支持 Node image（22.13+ 或更高 major）；22 的模糊 major tag、旧版、ARG、仅 digest 和无法识别的自定义 image 不构成版本证明。最终 `WORKDIR /app` 后需有 `COPY . .`，排除必需文件的 Docker context 拒绝。此保守源码检查不是运行中镜像证明，发布后仍需实际路由与会话验收。

- Docker 源码准入仅接受已知 Node 镜像仓库名称（`node`、`library/node`、`ccloud/node`、`ccloud/node-base`、`ccloud/jenkins-jnlp-node`），同时保留既有 registry allowlist；不是 basename 后缀猜测。拒绝 Dockerfile `ENV`/`ARG` 重定义认证 origin 或 Node loader 参数；heredoc/custom escape 因无法保守证明而拒绝，不新增通用 Docker parser。该检查用于已授权项目源码的兼容性/边界预检，不是针对任意恶意项目代码或构建脚本的沙箱、镜像内容证明或远端运行时认证。
- 原生模式还要求 immutable 生成文件、trusted origins、`insforge-native-app.json` schema、精确 Node 启动命令、`/app` 根 context/env/manifest 完整复制、最终应用 executable assertion、canonical public port 非 3001 与所有 stage registry allowlist 同时通过。本地源码与进程回归通过不构成生产可用声明。

### 原生宿主发布接线补充

- 必须提交真正被构建的根 `Dockerfile`，并显式配置 `projects.prodCmd=node insforge-portal-server.mjs`；文档中的镜像片段仅供合并，不是自动识别的备用 Dockerfile。
- 认证预检与构建锁绑定同一个 commit SHA。修改源码或自愈创建新提交后重新部署，以重跑生成物、native manifest、Docker 与客户端准入。
- native 启动预算 10 秒，健康探针超时 750ms，普通 HTTP 超时 30 秒；关停最多等待 5 秒，再 SIGKILL 并等待最多 1 秒。应用应处理 SIGTERM；只有网关的公开 canonical port 可被 LB 暴露，native 回环 3001 保留。
- 编码/大小写认证路径别名不会进入业务应用；合法业务 HTTP 不等于自动登录授权，业务 session/权限仍由应用实现。
