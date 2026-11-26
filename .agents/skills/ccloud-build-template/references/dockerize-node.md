# Node 项目 Dockerize 到 ccloud（产镜像部署）

> **参照实例**：`insforge-nexus-cpgw`（已实证可部署，运行镜像 `insforge-nexus-cpgw:04b49dc`）。
> **命令基础**：构建/部署命令见 `build-template.md` 与 `../ccloud-delivery/references/delivery.md`（已 live-verified，本文不重复）。

## 1. 适用场景

新 Node 项目首次部署，control-plane deploy 报：

- `CCLOUD_IMAGE_NOT_PUSHED` —— "ccloud build produced no image and the push-image step is disabled"
- `CCLOUD_PUSH_IMAGE_PARAMS_MISSING` —— "push-image parameters not registered (lastParamFound=false)"

或 `ccloud-cli build history` 显示最新 task 的 `taskName` 为「Npm Js 构建(无镜像)」、`state=成功` 但无 `imageTag`。

**当前实证根因**：ccloud 的 `NpmJsBuild` 可出现“构建成功但 `build status` 返回 `image:null`”的无镜像结果；仓库根 `Dockerfile` 不能作为稳定绕过路径。若 build-command 本身没有 `docker build && docker push`，control-plane 随后只能走 `pushImageIfNeeded`；当 ccloud app 未注册 `image-push-parameter` 或 `deploy.push_image_enabled` 未按环境开启时，就会在推镜像阶段失败。

## 2. 原理（Dockerize 路径 vs 老路）

| 路径                                       | build 产物                                                                     | 部署镜像来源                                                                                                 | 是否需 push-image                                              |
| ------------------------------------------ | ------------------------------------------------------------------------------ | ------------------------------------------------------------------------------------------------------------ | -------------------------------------------------------------- |
| 当前 `NpmJsBuild` 常见路径                 | tar 包，`build status.image=null`                                              | 需单独 `build push-image` 推镜像；如果 CCloud 页面镜像标签列表为“暂无数据”，说明源 registry 也没有可推送 tag | 是，必须先注册 `image-push-parameter`，且源镜像 tag 已真实存在 |
| `node_build_command_pushes_image` 直推路径 | build-command 自行 `docker build && docker push`，但 `build status.image=null` | build 命令已推 `<registry>/insforge/<slug>:<git-sha-7>`；control-plane 直接使用短 SHA tag                    | 否，默认开启；显式设 `false` 才回退                            |
| 未来 image-producing buildType             | `build status.image.imageTag`                                                  | build 直接返回可部署镜像                                                                                     | 否，`pushImageIfNeeded` 会直接复用 `built.imageTag`            |

当前 Node/NpmJsBuild 场景不要假设仓库根 `Dockerfile` 一定会产出 imageTag。默认直推路径会让 build-command 显式执行 `docker build` / `docker push`，并在仓库缺少 `Dockerfile` 时生成最小运行镜像；`build status.image=null` 仍是预期现象，control-plane 使用 git 短 SHA tag 创建应用版本。

## 3. 标准流程（参照 insforge-nexus-cpgw，已实证）

### 3.1 build template 配置（ccloud console 或 CLI）

`ccloud-cli build-template create` 关键参数（参照 cpgw tpl 13995 实证值）：

| 字段              | 值                                                                                                                                                                                                                                                  |
| ----------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `--build-name`    | `NpmJsBuild`（Node tar 构建类型；当前实证可能成功但 `image:null`，不要假设它识别 Dockerfile 后必产镜像）                                                                                                                                            |
| `--build-image`   | `registry.gz.cvte.cn/ccloud/jenkins-jnlp-node:18.16.1`（Node 18 构建镜像）                                                                                                                                                                          |
| `--base-image`    | Node 运行时基础镜像（从 `build-template types` 的 `validBaseImage.registryUrl` 选；cpgw 实证可跑）                                                                                                                                                  |
| `--architectures` | `amd64`                                                                                                                                                                                                                                             |
| `--branch`        | 项目默认分支（如 `main`）                                                                                                                                                                                                                           |
| `--build-command` | 默认直推路径：普通命令（有编译 → `npm ci && npm run build`；纯运行时 → `npm ci`）后追加缺省 Dockerfile 生成逻辑、`SHORT_SHA=$(git rev-parse --short HEAD)`、`docker build -t registry.gz.cvte.cn/insforge/<slug>:${SHORT_SHA} .`、`docker push ...` |
| `--image-repo`    | `insforge`（**组织统一仓库名**）                                                                                                                                                                                                                    |
| `--image-name`    | 应用 slug（= ccloud 应用标识，如 `aijsjyfx` / `insforge-nexus-cpgw`）                                                                                                                                                                               |

> 创建前必须先跑 `ccloud-cli build-template types`（见 `build-template.md`），从返回值选 `buildName`/`taskCode`/`buildImage`/`baseImage`。`NpmJsBuild` 的 `taskCode` 见 types 返回。

### 3.2 镜像命名规范（自动，无需手输 tag）

完整镜像路径：`<registry>/insforge/<slug>:<git-sha-7>`

- **仓库名（imageRepo）**：`insforge`（组织统一，cpgw 实证）
- **镜像名（imageName）**：= ccloud 应用标识 = 项目 app slug（如 `insforge-nexus-cpgw`、`aijsjyfx`）
- **tag**：build 自动派生为 git commit SHA 短 7 位（如 `04b49dc`，cpgw 实证）

ccloud 应用 setting（console → 应用 → 设置 → 基础信息）需对齐：

- **镜像仓库名** = `insforge`
- **应用标识** = app slug（同时是镜像名）

### 3.3 Dockerfile 仅作为运行镜像模板

`dockerize-node.Dockerfile` 可作为未来 image-producing buildType 或人工镜像构建的运行镜像模板；它不是当前 `NpmJsBuild` 绕过 push-image 的充分条件。复制到项目仓库根时，按项目实际调整：

- **入口命令**：`CMD ["node", "<entry>"]` 对齐项目 `prodCmd`（如 `node index.js` / `node dist/main.js`）
- **端口**：`ENV PORT` / `EXPOSE` 对齐项目监听端口（InsForge Node 默认 3000）
- **编译步骤**：有 TypeScript/前端构建时，builder 阶段取消 `RUN npm run build` 注释（与 build template 的 `--build-command` 一致）

### 3.4 触发 build + 验证

```bash
# 触发（或在 ccloud console 应用行点 build）
ccloud-cli build trigger-build --app-id <appId> --branch <branch> --tpl-id <tplId>

# 轮询到终态
ccloud-cli build status --task-id <taskId>
# Node 默认直推路径下 data.image.imageTag 可为空；以 docker push 的 <git-sha-7> tag 创建版本
```

## 4. 验证清单

| 检查             | 命令                                                              | 期望                                                                                                    |
| ---------------- | ----------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------- |
| build 产镜像     | `ccloud-cli build history --app-id <appId> --size 1`              | 最新 task `state=成功` 后继续查 `ccloud-cli build status --task-id <id>`；若 `image:null`，说明未产镜像 |
| 集群有可部署 tag | `ccloud-cli app images --app-id <appId> --cluster-id <clusterId>` | 返回 `<slug>:<sha>` tag 列表                                                                            |
| 运行中容器镜像   | ccloud console 应用详情 → 容器表「镜像信息」列                    | `<slug>:<git-sha-7>`（如 `insforge-nexus-cpgw:04b49dc`）                                                |

`imageTag` 非空 → control-plane deploy 会自动使用该镜像；Node 默认直推路径下 `image:null` → 使用 git 短 SHA tag。只有显式关闭 `deploy.node_build_command_pushes_image` 后，才需要确认 `image-push-parameter` 并走 push-image。

## 5. 失败排查矩阵

| 现象                                                       | 根因                                                                                                    | 修复                                                                                                                                             |
| ---------------------------------------------------------- | ------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------ |
| build history 仍「Npm Js 构建(无镜像)」+ 无 imageTag       | Node 默认直推路径下这是预期形态；如果仍报 `CCLOUD_IMAGE_NOT_PUSHED`，通常是模板尚未更新或配置被显式关闭 | 重跑 deploy 让 `ensureBuildTemplate` 更新 build-command；确认 `deploy.node_build_command_pushes_image=true`，再查 build log 是否有 `docker push` |
| build 失败（state≠成功）                                   | 构建命令错（如漏 `npm run build`）/ 依赖装不上 / 编译错                                                 | `ccloud-cli build log --task-id <id>` 看日志，修 `package.json` / build-command                                                                  |
| imageTag 产出但 control-plane 仍报 CCLOUD_IMAGE_NOT_PUSHED | control-plane 读 `built.imageTag` 的字段路径与 ccloud 返回不匹配（少数 ccloud 版本字段嵌套差异）        | 看 `pushImageIfNeeded`（`ccloud-deploy.ts`）的 `extractImageTag` 是否取到；通常 Dockerize 后此分支不触发                                         |
| `lastParamFound=false`                                     | app 未注册 push-image 参数，`build push-image` 无法运行                                                 | 在 ccloud console 完成 `image-push-parameter` 注册后重试；若页面镜像标签列表为“暂无数据”，先切换到产镜像 buildType 或人工推送源镜像 tag          |

## 6. 关键环境项清单（避免遗漏）

部署一个新 Node 项目到 ccloud，按序确认：

- [ ] ccloud 应用已创建，应用标识 = 项目 slug
- [ ] 应用 setting：镜像仓库名 = `insforge`
- [ ] build template：`NpmJsBuild` + `jenkins-jnlp-node:18.16.1` + `--image-repo insforge` + `--image-name <slug>`
- [ ] build-command 与项目实际匹配（有编译 → `npm ci && npm run build`；纯运行时 → `npm ci`）
- [ ] 若使用 Dockerfile，`CMD` 对齐 `prodCmd`、`EXPOSE` 对齐监听端口
- [ ] 直推路径：确认 `deploy.node_build_command_pushes_image=true`（默认），build log 出现 `Successfully tagged <registry>/insforge/<slug>:<sha>` 与 `docker push`
- [ ] 普通路径：触发 build → 检查 `data.image.imageTag`；若为空，确认 `image-push-parameter` 已注册
- [ ] CCloud 页面“推送镜像”能在镜像标签列表中查到目标 tag；若显示“暂无数据”，说明源镜像不存在，不能仅靠注册参数闭环
- [ ] `deploy.push_image_enabled` 仅在 push-image 参数已注册且源镜像 tag 存在后开启
- [ ] control-plane 项目 DB：`ccloud_app_id` / `ccloud_tpl_id` / `prod_cmd` 已填

## 7. 运行时基座约束（jenkins-jnlp-node · wjdc 实证 2026-07-13）

鲸云 `validBaseImage` 常提供 `jenkins-jnlp-node`（构建镜像与运行时基座同源）。该镜像**适合 CI 构建**，作为**生产运行时**有 3 个硬约束：

| 约束                          | 现象                                                                              | 修复                                                                          |
| ----------------------------- | --------------------------------------------------------------------------------- | ----------------------------------------------------------------------------- |
| **ENTRYPOINT=jenkins-agent**  | `serve: Syntax error: Unterminated quoted string` / CMD 被 agent 包装             | Dockerfile 写 `ENTRYPOINT []`，CMD 用 exec 数组                               |
| **`/tmp/node` 临时目录**      | `exec: "/tmp/node/bin/serve": stat ... no such file or directory`（ExitCode 128） | `npm install -g` 后 `cp -a /tmp/node /opt/node`，`ENV PATH=/opt/node/bin:...` |
| **Vite SPA + prod deps only** | `npm not found` / vite 不在镜像                                                   | 用 `serve -s dist` 静态托管；`prodCmd`=`serve -s dist -l <port>`              |

**control-plane 防护（部署准备阶段）**：

- `runDeployAgent` **preparing** 步经 GitLab API 读取仓库根 `Dockerfile`（若存在），调用 `checkProjectDockerfile`（`dockerfile-preflight.ts`）在触发 CI **之前** fail-fast，避免反复构建。
- 项目**无** Dockerfile 时，`appendDirectDockerPush` 为 react/vue/svelte 自动生成 `serve` + `/opt/node` + `ENTRYPOINT []` 模板（与 `dockerize-node.Dockerfile` 对齐）。
- 运行态崩溃日志命中 `/tmp/node` 时，`ccloud-runtime-diagnostics.ts` 规则 `runtime/tmp-node-missing` 给出同修复 hint。

**推荐模板**：`references/dockerize-node.Dockerfile`（多阶段 build + serve 运行时）。

**长期建议**：验证通过后可将运行时 stage 换为 `node:18-alpine` + `serve` 或 nginx，彻底避开 jenkins agent 语义。
