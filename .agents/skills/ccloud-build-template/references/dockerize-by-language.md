# 多语言 Dockerize 到 ccloud（映射总表）

> **通用流程**（适用场景 / 原理 / 镜像命名 / 验证 / 失败排查）见 `dockerize-node.md`，本文只补**语言特定**配置。
> **命令基础**见 `build-template.md` + `../ccloud-delivery/references/delivery.md`。
> **数据来源**：`deploy.app_type_mapping` / `deploy.build_type_mapping`（system-settings）、§15.4 鲸云构建类型映射、§7.3 构建覆盖度、§15.1 运行时版本（03-06 集成方案）+ cpgw 实证。

## 1. 语言映射总表

| 技术栈                                  | `build_type_mapping` | `app_type_mapping`（`--app-type`） | ccloud `buildType` / taskCode                              | ccloud 构建镜像覆盖度（§7.3）                                        |
| --------------------------------------- | -------------------- | ---------------------------------- | ---------------------------------------------------------- | -------------------------------------------------------------------- |
| Node（nextjs/react/vue/svelte/express） | `nodejs`             | `NodeJs`                           | `BUILD_NPM_JS_IMAGE`（实证，cpgw 用）或 `BUILD_NODE_IMAGE` | Node 8/10/12/14/16/18/20/22/24，含 pnpm/bun/Playwright               |
| Python（fastapi/flask/django）          | `python`             | `Python`                           | `BUILD_PYTHON3_IMAGE`                                      | Python 3.7/3.8/3.9/3.11/3.12、uv、部分 CUDA/Dify/AI；**3.10 需确认** |
| Go                                      | `golang`             | `Golang`                           | `BUILD_GOLANG_IMAGE`                                       | Go 1.12/1.14/1.15/1.17/1.18/1.20/1.22/1.23/1.24                      |
| Rust                                    | `rust`               | `*`（兜底，未映射栈）              | `BUILD_RUST_IMAGE`                                         | Rust 1.77 / 1.93 stable、1.79 nightly、1.88 nightly                         |
| 静态站点 / Nginx                        | —                    | —                                  | `BUILD_NGINX_IMAGE`                                        | 静态站点、Nginx/OpenResty、部分 Node 构建镜像                        |
| Java（spring）                          | —                    | `Java`                             | `BUILD_MAVEN_JAR_IMAGE`                                    | JDK 8/11/17/21，Maven/Gradle                                         |

> **Java 不走 Dockerize**：ccloud `BUILD_MAVEN_JAR_IMAGE` 直接产 jar 镜像，且 `deploy.build_type_mapping` 无 java 映射（control-plane 非主流栈）；spring 项目走 ccloud 原生 Maven 构建即可。

> **`buildImage` / `baseImage` 不写死**：从 `ccloud-cli build-template types` 的 `buildImage.registryUrl` / `validBaseImage.registryUrl` **live 查询**选（ccloud 内网 registry，运维审核）。下方 Dockerfile 模板的 `FROM` 是**示例 base**，实际以 types 返回为准。
>
> - Node 实证（cpgw tpl 13995）：`buildImage = registry.gz.cvte.cn/ccloud/jenkins-jnlp-node:18.16.1`

> **⛔ `FROM` 必须用内部 CVTE 镜像仓库**：鲸云 CI 构建网络**无法拉取公网镜像**（Docker Hub / gcr.io / quay.io 等），`FROM python:3.11.0`、`FROM node:20-alpine`、`FROM debian:bookworm-slim` 等外部 base 会在 CI 构建阶段拉取失败。所有 `FROM` 必须指向 `registry.gz.cvte.cn` 或 `artifactory.gz.cvte.cn`（参照 `deploy/e2b-templates/<stack>/e2b.Dockerfile`）。平台在 deploy preparing 与 scaffold 后校验阶段由 `checkProjectDockerfile` 的 `dockerfile/external-base-image` 规则强制拦截（白名单来自系统设置 `deploy.allowed_base_image_registries`，默认 `.gz.cvte.cn`）；自动生成的 Dockerfile fallback base 也来自 `deploy.app_type_mapping[<stack>].baseImage`（内部镜像，勿配外部）。

> **⛔ `FROM` 的运行时版本必须落在平台窗口内**：Node 18–24、Python 3.11–3.12、Go 1.22–1.24、Rust 1.77–1.93（真源 `FRAMEWORK_RUNTIME_CONSTRAINTS`，03-06 §15）。低于下界（`node:10`/`python:3.7`/`golang:1.16`/`rust:1.60` 等）由 `checkProjectDockerfile` 的 `dockerfile/base-image-runtime-unsupported` 规则在 deploy preparing **阻断**（Node <18 的 npm 6 连 lockfileVersion 3 锁文件都读不了）；高于上界只告警。改 `FROM` 时同时按窗口收敛，改完重跑原发布命令。详见 `nexus-app` skill §14.1.1.1。

## 2. 镜像命名（全语言统一）

`<registry>/insforge/<app-slug>:<git-sha-7>`

- 仓库名 `insforge`（组织统一）
- 镜像名 = ccloud 应用标识 = 项目 slug
- tag = git commit SHA 短 7 位（build 自动派生）

详见 `dockerize-node.md` §3.2。

## 3. build template 配置（全语言通用）

`ccloud-cli build-template create` 关键参数（语言特定值见各语言段）：

| 参数                           | 来源                                                                       |
| ------------------------------ | -------------------------------------------------------------------------- |
| `--build-name` / `--task-code` | 上表 `buildType` 对应的 buildName/taskCode（从 `build-template types` 选） |
| `--build-image`                | `build-template types` → `buildImage.registryUrl`                          |
| `--base-image`                 | `build-template types` → `validBaseImage.registryUrl`                      |
| `--image-repo`                 | `insforge`（统一）                                                         |
| `--image-name`                 | app slug                                                                   |
| `--branch`                     | 项目默认分支                                                               |
| `--architectures`              | `amd64`                                                                    |
| `--build-command`              | 见各语言段                                                                 |

## 4. Node

> **完整流程**见 `dockerize-node.md`（cpgw 实证）。`Dockerfile` 模板见 `dockerize-node.Dockerfile`。

- `--build-name`: `NpmJsBuild`（实证；对应 taskCode `BUILD_NPM_JS_IMAGE`）
- `--build-image`: `registry.gz.cvte.cn/ccloud/jenkins-jnlp-node:18.16.1`（实证）
- `--build-command`: `npm ci && npm run build`（有编译）或 `npm ci`（纯运行时）
- 版本窗口：Node 18+（`engines.node`，Vite/Next 需 18+；ccloud 覆盖到 24）

## 5. Python

- `--build-name`: 从 `build-template types` 选 Python 构建（对应 `BUILD_PYTHON3_IMAGE`）
- `--build-command`: `pip install -r requirements.txt`（或 `uv sync`，若用 uv）
- 版本窗口：Python 3.11/3.12（**3.10 需向 ccloud 团队确认覆盖**）

**Dockerfile 模板**（FastAPI/Flask 通用；实际 `FROM` 以 ccloud `baseImage` 为准）：

```dockerfile
# Python ccloud 部署 Dockerfile 模板（参照 §15.1 python-fastapi 沙箱版本 3.11）
FROM registry.gz.cvte.cn/library/python:3.11-bookworm AS builder
WORKDIR /app
COPY requirements.txt ./
RUN pip install --no-cache-dir -r requirements.txt

FROM registry.gz.cvte.cn/library/python:3.11-bookworm
WORKDIR /app
ENV PYTHONUNBUFFERED=1
COPY --from=builder /usr/local/lib/python3.11/site-packages /usr/local/lib/python3.11/site-packages
COPY --from=builder /usr/local/bin /usr/local/bin
COPY . .
ENV PORT=8000
EXPOSE 8000
# FastAPI 入口（Flask 改为 flask run；Django 改为 gunicorn）
CMD ["uvicorn", "main:app", "--host", "0.0.0.0", "--port", "8000"]
```

> 调整：`COPY requirements.txt` ↔ `pyproject.toml`（uv/poetry）；`CMD` 对齐项目入口（`main:app` / `app:app`）；`PORT` 对齐 ccloud 健康检查端口。

> **CP 自动生成（2026-07-29）：** control-plane 的 `appendDirectDockerPush` Python 分支会自动生成上述 Dockerfile 并写入 `Dockerfile-jenkins-local`（ccloud Python3Build 模板 `cp` 阶段期望的文件名），buildCommand 内 `docker build -f Dockerfile-jenkins-local && docker push <registry>/insforge/<slug>:<git-sha-7>` 直推镜像。这绕过了 ccloud 模板损坏的 `cat <<EOF` 生成（#160，Java 取向 `DOCKER_FILE_CONTENT` + heredoc 损坏）。开关 `deploy.python_build_command_pushes_image`（默认 true）。`FROM` 取 ccloud `build-template types` 的 `validBaseImage.registryUrl`，缺省回退 `deploy.app_type_mapping.python.baseImage`（内部镜像 `registry.gz.cvte.cn/library/python:3.11-bookworm`，**不再硬编码外部 `python:3.11-bookworm`**）。详见 03-06 §5.4.3「Python 直推镜像」。

## 6. Go

- `--build-name`: 从 `build-template types` 选 Go 构建（对应 `BUILD_GOLANG_IMAGE`）
- `--build-command`: `go mod download && go build -o server ./...`（或具体 main 包路径）
- 版本窗口：Go 1.22（§15.1）/ ccloud 覆盖 1.12-1.24

**Dockerfile 模板**（多阶段：builder 编译 → 精简 runtime）：

```dockerfile
# Go ccloud 部署 Dockerfile 模板（参照 §15.1 golang 1.22；FROM 必须用内部镜像）
FROM registry.gz.cvte.cn/library/golang:1.22-bookworm AS builder
WORKDIR /app
COPY go.mod go.sum ./
RUN go mod download
COPY . .
# 编译静态二进制（CGO_DISABLED 适配 alpine/scratch runtime）
RUN CGO_ENABLED=0 go build -ldflags="-s -w" -o server ./cmd/server
#（按项目实际改 main 包路径：./cmd/server / ./ / server/main.go）

FROM registry.gz.cvte.cn/library/golang:1.22-bookworm
WORKDIR /app
COPY --from=builder /app/server /app/server
ENV PORT=8080
EXPOSE 8080
# Go 二进制入口
CMD ["/app/server"]
```

> 调整：`go build` 的 main 包路径；`PORT` 对齐代码监听端口；runtime base 必须同样来自内部仓库（`registry.gz.cvte.cn/library/golang:1.22-bookworm` 保守；若用 `alpine`/`scratch` 需确认内部有对应镜像 + `CGO_ENABLED=0`）。

## 7. Rust

- `--build-name`: 从 `build-template types` 选 Rust 构建（对应 `BUILD_RUST_IMAGE`）
- `--build-command`: `cargo build --release`
- 版本窗口：Rust 1.77–1.93（真源 `FRAMEWORK_RUNTIME_CONSTRAINTS`），平台首选 **1.93**（2026-09-21 起鲸云提供 1.93 构建镜像，与 §15.1 沙箱 base `rust:1.93-amd64` 对齐）；1.79/1.88 为 nightly，生产用 stable

**Dockerfile 模板**（多阶段：builder release 编译 → 精简 runtime）：

```dockerfile
# Rust ccloud 部署 Dockerfile 模板（参照 §15.1 rust-actix 1.93；FROM 必须用内部镜像）
FROM artifactory.gz.cvte.cn/docker/rust/rust:1.93-amd64 AS builder
WORKDIR /app
COPY Cargo.toml Cargo.lock ./
# 预编译依赖（加速增量构建）
RUN mkdir src && echo "fn main() {}" > src/main.rs && cargo build --release && rm -rf src
COPY . .
RUN cargo build --release
#（按项目实际改二进制名：server / app / 项目名）

FROM artifactory.gz.cvte.cn/docker/rust/rust:1.93-amd64
WORKDIR /app
COPY --from=builder /app/target/release/server /app/server
ENV PORT=8080
EXPOSE 8080
# Rust release 二进制入口
CMD ["/app/server"]
```

> 调整：`artifactory.gz.cvte.cn/docker/rust/rust:1.93-amd64`（沙箱 1.93）↔ ccloud stable 1.77（需确认内部仓库有对应 tag）；二进制名（`/target/release/<name>`，来自 `Cargo.toml` `[[bin]]` 或包名）；`PORT` 对齐代码监听；runtime base 必须同样来自内部仓库（若用 `alpine` 需 musl target + 确认内部有镜像）。

## 8. 验证（全语言通用）

```bash
ccloud-cli build history --app-id <appId> --size 1   # 最新 task state=成功 + 产 imageTag
ccloud-cli app images --app-id <appId> --cluster-id <id>  # 列出可部署 tag
```

运行中容器镜像 = `<slug>:<sha>`（ccloud console 应用详情）。详见 `dockerize-node.md` §4。

## 9. 失败排查（语言特定）

| 现象                                     | 语言   | 根因 / 修复                                                                                                                  |
| ---------------------------------------- | ------ | ---------------------------------------------------------------------------------------------------------------------------- |
| `CCLOUD_BUILD_IMAGE_UNAVAILABLE`         | 全部   | ccloud 无该语言/版本的构建镜像（如 Python 3.10、Rust 非 1.77–1.93）。请 ccloud 团队补镜像，或把项目钉到覆盖版本（§7.3） |
| Python build 失败 `ModuleNotFoundError`  | Python | `requirements.txt` 缺依赖，或 `pip install` 在 `--build-command` 漏跑；看 `ccloud-cli build log`                             |
| Go build 失败 `cannot find main package` | Go     | `--build-command` 的 main 包路径错（`./cmd/server` vs `./`）；对齐项目 `main.go` 位置                                        |
| Rust build 失败 `linker not found`       | Rust   | runtime base 缺 gcc/musl；用 `CGO_ENABLED=0` + debian-slim，或换 musl target                                                 |
| Node 仍「无镜像」                        | Node   | 见 `dockerize-node.md` §5                                                                                                    |

> 通用失败排查矩阵（taskName 无镜像 / lastParamFound=false 等）见 `dockerize-node.md` §5。
