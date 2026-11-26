---
name: ccloud-runtime-debug
description: Use when inspecting a CCloud app's runtime state, dependencies, Pods, current or historical logs, restarts, or running a constrained one-shot diagnostic command in its container. 当用户要查看鲸云应用运行状态、应用依赖、Pod、当前或历史日志、重启记录，或在容器中执行受限的一次性诊断命令时使用。
metadata:
  author: tangzhenhuang
  version: 2.0.8
---

# ccloud-runtime-debug

**REQUIRED SUB-SKILL:** 使用 `ccloud-cli` 的通用目标选择、安全和输出协议。

## 独立执行约束

即使根 Skill 未同时加载，也必须遵守：ID 只取用户明确输入、`config show` 或前序 action 返回，多候选时先询问；危险操作先单独确认并传 `--yes`；写请求不得重放；metadata 与 `--args-file` YAML 使用 lowerCamelCase，CLI flags 使用 kebab-case；可选列表只用参数文件中的 YAML `[]` 清空。

本 skill 只处理运行态排障。发布、回滚、灰度不在这里执行。

当问题已明确需要网络报文、tcpdump、Wireshark/TShark、DNS/TLS/HTTP 握手、重传或 reset 证据时，转交 `ccloud-packet-debug`，不在本 Skill 重复维护抓包流程。

> 🔒 **Nexus self-heal 信任边界：** Control Plane 先按本 Skill 的只读链路使用绑定
> App ID 收集并截断诊断，再把日志摘录、App ID 和来源交给 self-heal Agent。Agent
> 必须优先分析已提供摘录，不得索取鲸云/Elasticsearch 凭据，也不得从 Agent 容器
> 直接连接鲸云或 Elasticsearch。需要网络报文时仍转交 `ccloud-packet-debug`，但执行
> 凭据与授权边界继续由 Control Plane / 管理员侧掌控。

## 快速决策

- 看当前状态：`app detail`。
- 看 Pod：`app pods`，需要版本过滤时先用 `app detail` 定位 appVersionId。
- 看 Pod 当前日志：先选 Pod，再 `app logs`；日志是快照，不是 streaming。
- 按时间和条件查询历史应用日志：使用 `observe logs`；`query` 只支持受限条件表达式。目标来自跨鲸云搜索时同时传该页的 `psdcloudId`。
- 按应用当前 L5 路由查询 APISIX access log：使用 `observe access-logs`；可用 `domains` 缩小到应用所属域名子集，宽路由重叠时用 `requestPaths` 提供需要校验的精确路径；不能指定日志流。
- 分析应用调用的服务和中间件依赖：使用 `observe dependencies`；先确认 caller/callee 方向和实际查询时间窗口。目标来自跨鲸云搜索时同时传该页的 `psdcloudId`。
- 看崩溃前日志：`app logs --previous`。
- 进容器执行命令：`app exec-in-container`，危险操作；只允许无需 shell 的一次性只读诊断命令。

## 命令参考

执行前按需读取 `references/runtime-debug.md`。
