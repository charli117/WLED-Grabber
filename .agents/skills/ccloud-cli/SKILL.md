---
name: ccloud-cli
description: Use when the user explicitly mentions ccloud/鲸云, provides CCloud-specific app, team, project, cluster, or pipeline identifiers or context, or requests CCloud build, deployment, runtime diagnosis, or configuration work in a repository that contains .ccloud.yml. Do not trigger from .ccloud.yml alone, unrelated code or documentation changes, generic release, CI pipeline, Kubernetes, or ordinary database requests. 当用户明确提到 ccloud/鲸云、提供鲸云应用、团队、项目、集群或流水线上下文，或在含 .ccloud.yml 的仓库中请求鲸云构建、部署、运行诊断或配置操作时使用；不能仅因存在 .ccloud.yml，或普通发布、CI 流水线、Kubernetes、数据库请求而触发。
metadata:
  author: tangzhenhuang
  version: 2.0.8
---

# ccloud-cli

`ccloud-cli` 是鲸云平台命令行工具。本 Skill 定义所有 ccloud 领域 Skill 共用的目标选择、安全、配置发现、轮询和输出协议。

## 场景路由

按用户意图读取对应领域 Skill：

| 场景 | 领域 Skill |
|---|---|
| 构建、推镜像、部署、预发、生产发布、切流、回滚 | `ccloud-delivery` |
| 灰度创建、监控、暂停、恢复、推进、取消 | `ccloud-canary` |
| 应用运行状态、依赖、Pod、日志、容器诊断 | `ccloud-runtime-debug` |
| 应用抓包、tcpdump、Wireshark/TShark、DNS/TLS/HTTP 报文诊断 | `ccloud-packet-debug` |
| 应用、构建模板、资源搜索，容器定位、域名反查 | `ccloud-search` |
| 应用负责人、故障联系人、域名或 Pod IP 反查联系人 | `ccloud-app-contact` |
| MySQL、Redis、RocketMQ 等资源只读查询 | `ccloud-resource-query` |
| 应用及应用版本配置管理 | `ccloud-app-manage` |
| 构建模板查询、创建、更新、删除 | `ccloud-build-template` |
| 流水线搜索、摘要、审批、数据库变更、送测发布上下文 | `ccloud-pipeline` |
| 域名、Ingress Class、L5/L4 路由管理 | `ccloud-lb` |
| 项目和环境管理 | `ccloud-project` |
| 团队和 LDAP 组织管理 | `ccloud-team` |

## 前置检查

### ccloud-cli 2.0.4 全局请求超时

所有 resource/action 都可使用全局 `--request-timeout <seconds>`；默认值为 30 秒。仅在已知鲸云 HTTP 请求可能超过 30 秒时显式放宽，例如：

```bash
ccloud-cli --request-timeout 60 search resource --keyword <keyword>
```

该参数只控制单次 CCloud HTTP 请求，不替代构建/灰度/流水线的状态轮询上限，也不得设为无界超时。Control Plane 的托管部署继续由 `ccloudExec(..., timeoutMs)` 约束子进程生命周期；两层超时必须分别诊断，不得混为同一语义。

1. 仅在命令不存在时提示安装，不要在每次任务前执行 `--version`、`update --check` 或强制升级。CLI 的版本提示按其自身机制处理。
2. 未知 resource/action 时先对该命令使用 `--refresh-meta`；只有确认客户端不支持时才建议升级。
3. 返回 `[AUTH_REQUIRED]` 时执行 `auth login`，登录成功后重试原读取或由用户确认过的写操作。
4. 目标发现按两级兜底执行：已有明确稳定 ID 时直接使用；否则先在当前目录的 `.ccloud.yml` 中用 `config show` 查找；未命中时使用对应 `search` action。
5. 只有当前目录确实是目标 Git 代码仓库、且需要写入仓库关联的 app、构建模板或资源时才执行 `config init`；它会创建或刷新 `.ccloud.yml`，执行前说明该写入。非 Git 目录跳过 init，直接搜索；`CONFIG_REPOSITORY_REQUIRED` 也按此处理。
6. 搜索结果只用于当前任务，不写回 `.ccloud.yml`。多候选时展示稳定 ID、名称、集群、团队和环境，让用户选择。
7. 构建、版本、副本、灰度、Pod 和流水线状态必须实时查询，不能从聊天历史推断。

## 参数与返回约定

- metadata 与 `--args-file` YAML 使用 lowerCamelCase（如 `appId`），CLI flags 使用 kebab-case（如 `--app-id`）。
- ID 只取用户明确输入、`config show` 或前序 action 返回；`search` 属于可提供稳定 ID 的前序 action。多候选时让用户选择，不根据名称猜测。字段别名由领域 reference 说明。
- 列表 flags 可用逗号分隔或重复传递；清空可选列表统一使用参数文件中的 YAML `[]`，不要传空字符串。
- reference 只说明会驱动下一步、判断成败或终态、继续轮询或影响用户决策的返回字段。

## Skill 约束与平台约束

- metadata 与 action help 描述平台/API 实际暴露的参数、参数来源和错误响应，执行前应以它们为准。
- 本 bundle 中关于确认、只读、禁止危险命令等要求，是 **Skill 对 Agent 的行为约束**：Agent 必须遵守，但它们不等同于服务端安全保证。
- 直接调用 CLI/API 的客户端未必受这些行为规范保护，不能据此推断 CLI/API 会执行同等校验，也不能依赖后端兜底。

## 参数文件

- 参数少时使用 flags；配置字段多时可用 `--args-file <yaml>`。YAML 顶层 key 使用 metadata 参数名，例如 `appId`，未知 key 会直接报错。
- `yes/json/refreshMeta/help` 等 CLI 控制项不能写进 args-file，必须作为命令行参数。
- `--<arg>-file` 仅在 action help 明确展示时使用。列表文件按非空行读取，字符串读取全文，数字和布尔值 trim 后转换。
- 布尔参数用 `--flag` 设为 true；仅在 help 展示时使用 `--no-flag` 设为 false。显式 CLI 参数覆盖 args-file。

## 安全分级

- 只读 action 直接执行。
- 普通 DEV/FAT 创建或更新，在用户明确提出目标后执行；执行前用一句话说明目标和动作。
- 所有删除、PRO 发布或回滚、流量变更、LB 变更、流水线审批、数据库变更流水线发起、灰度创建/恢复/推进/取消、容器执行都必须展示目标和影响，取得单独确认后使用 `--yes`。
- 用户只说“上线”但没有明确生产环境和目标应用时，不得推断为 PRO。
- 对 Agent 而言，`resource query` 永远只读。即使用户确认，也不得生成或执行写入、删除、DDL 或其他状态改变命令；这不是服务端安全保证。
- 写请求失败或状态读取暂时失败时，不得重放写请求。

## 异步任务

- 构建、推镜像、部署、创建版本和灰度默认前台每 30 秒查询一次；状态变化时报告，状态不变时每 2 分钟给出一次心跳。
- 默认等待上限：build/push 30 分钟，deploy/new version 10 分钟，canary 为预计执行时长加 5 分钟。
- 超时表示任务仍在运行，不等于失败。返回 taskId/jobId 和准确的 status 命令；用户要求后台执行时也采用这个方式，不写仓库状态文件。
- 瞬时状态读取失败时保留任务 ID，并在下一轮继续读取；业务终态失败时输出错误摘要和诊断入口，不自动重试动作。

## 目标与输出

- 多候选时展示稳定 ID、名称、环境和集群，让用户选择；不要靠相似度执行写操作。
- 成功输出 JSON；错误输出通常是 `[ERROR_CODE] message | hint` 文本，先按退出码和错误前缀判断，不要强行解析为 JSON。
- 面向用户的正文只保留决策字段、结论、风险和下一步，不倾倒完整 JSON。完整响应字段说明放在领域 reference。

## 系统命令

```bash
ccloud-cli config init
ccloud-cli config show
ccloud-cli auth login [--key <key>]
ccloud-cli auth logout
ccloud-cli update --check
```
