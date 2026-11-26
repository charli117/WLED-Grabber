---
name: ccloud-resource-query
description: Use when querying or diagnosing MySQL, EdgeMySQL, Oceanbase, PolarDB, Redis, RocketMQ, or another resource explicitly managed by CCloud or discovered from .ccloud.yml. 当用户要查询或诊断由鲸云管理或从 .ccloud.yml 发现的 MySQL、EdgeMySQL、Oceanbase、PolarDB、Redis、RocketMQ 等资源时使用。
metadata:
  author: tangzhenhuang
  version: 2.0.8
---

# ccloud-resource-query

**REQUIRED SUB-SKILL:** 使用 `ccloud-cli` 的通用目标选择、安全和输出协议。

## 独立执行约束

即使根 Skill 未同时加载，也必须遵守：ID 只取用户明确输入、`config show` 或前序 action 返回，多候选时先询问；`search` 属于可提供稳定 ID 的前序 action；危险操作先单独确认并传 `--yes`；写请求不得重放；metadata 与 `--args-file` YAML 使用 lowerCamelCase，CLI flags 使用 kebab-case；可选列表只用参数文件中的 YAML `[]` 清空。

快捷查询只做查询和诊断，不做写入、删除、DDL 或状态改变。

## 快速决策

- 能确定资源类型时先从 `.ccloud.yml` 或 `config show` 读取对应 `resources`；无法确定时按 `ccloud-search` 的有限类型枚举流程搜索，不要求用户先判断 MySQL 与 EdgeMySQL。
- 当前目录确实是目标 Git 仓库且需要刷新仓库关联信息时，说明写入后执行 `config init`；非 Git 目录跳过 init。
- 配置不存在或未命中时先确认 `clusterId`，再用资源名称、identity、host 或描述执行 `search resource`。只说“内网”且无法唯一映射时询问具体集群，不得猜测数字 ID。
- 资源候选不唯一时，让用户选择资源类型、psdcloudId、clusterId、resourceId、名称、连接标识。
- SQL/Redis/RocketMQ 命令必须经过只读检查，再执行 `resource query`。
- `data.querySuccess == false` 即业务失败，即使进程退出码为 0 也不能说查询成功。

## 命令参考

执行前按需读取 `references/resource-query.md`。
