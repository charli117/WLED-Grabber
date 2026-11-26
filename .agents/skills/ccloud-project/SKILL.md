---
name: ccloud-project
description: Use when listing, creating, or updating CCloud major projects, or listing, creating, updating, and deleting their CCloud environments. 当用户要查看、创建或修改鲸云项目，或查看、创建、修改、删除其鲸云环境时使用。
metadata:
  author: tangzhenhuang
  version: 2.0.8
---

# ccloud-project

**REQUIRED SUB-SKILL:** 使用 `ccloud-cli` 的通用目标选择、安全和输出协议。

## 独立执行约束

即使根 Skill 未同时加载，也必须遵守：ID 只取用户明确输入、`config show` 或前序 action 返回，多候选时先询问；危险操作先单独确认并传 `--yes`；写请求不得重放；metadata 与 `--args-file` YAML 使用 lowerCamelCase，CLI flags 使用 kebab-case；可选列表只用参数文件中的 YAML `[]` 清空。

项目和环境承接团队归属，是创建 app 的前置。缺团队时先用 `ccloud-team` 定位或创建团队。

## 快速决策

- 查项目：`project list`，需要 `psdcloudId` 和 `teamId`。
- 创建项目：先确认团队和默认环境 cluster，再 `project create`。
- 查环境：`project list-env`，需要 `majorProjectId`。
- 创建环境：需要 cluster、环境名、展示名、envType 和 namespace；更新只接受 envName、displayName、deployLabel 的 patch。
- 删除环境：危险操作；`--delete-project` 只在用户明确要求删除最后一个本地环境时使用。

## 命令参考

执行前按需读取 `references/project.md`。
