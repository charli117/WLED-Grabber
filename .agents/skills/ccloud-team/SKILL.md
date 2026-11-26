---
name: ccloud-team
description: Use when listing, creating, updating, or deleting CCloud teams, or selecting LDAP organizational units for a CCloud team. 当用户要查看、创建、修改或删除鲸云团队，或为鲸云团队选择 LDAP 组织单元时使用。
metadata:
  author: tangzhenhuang
  version: 2.0.8
---

# ccloud-team

**REQUIRED SUB-SKILL:** 使用 `ccloud-cli` 的通用目标选择、安全和输出协议。

## 独立执行约束

即使根 Skill 未同时加载，也必须遵守：ID 只取用户明确输入、`config show` 或前序 action 返回，多候选时先询问；危险操作先单独确认并传 `--yes`；写请求不得重放；metadata 与 `--args-file` YAML 使用 lowerCamelCase，CLI flags 使用 kebab-case；可选列表只用参数文件中的 YAML `[]` 清空。

团队是后续 project/app/lb 权限和归属的上游对象。创建团队前通常需要先用 `team ldap` 选择组织，再用 `team list` 检查是否已存在。

## 快速决策

- 查团队、按关键词找团队：`team list`。
- 创建团队：先 `team ldap` 取 `orgNameFullPath` 和 `ldapRid`，再 `team create`。
- 更新团队：先 `team list` 定位 `psdcloudId` 和 `teamId`，再 `team update`。
- 删除团队：先 `team list` 确认目标，删除前必须让用户确认。
- 用户后续要创建项目、应用或 LB 时，本 skill 可作为前置，但不要把 project/app/lb 流程写进团队 skill。

## 命令参考

执行前按需读取 `references/team.md`。
