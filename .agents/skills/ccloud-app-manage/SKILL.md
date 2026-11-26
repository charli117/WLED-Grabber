---
name: ccloud-app-manage
description: Use when creating, updating, or deleting CCloud apps, listing apps in a CCloud project environment, or reading and changing CCloud app and app version configuration such as log collection, environment variables, health checks, and resource limits. 当用户要创建、更新或删除鲸云应用、列出鲸云项目环境中的应用，或查看和修改日志采集、环境变量、健康检查、资源限制等应用及版本配置时使用。
metadata:
  author: tangzhenhuang
  version: 2.0.8
---

# ccloud-app-manage

**REQUIRED SUB-SKILL:** 使用 `ccloud-cli` 的通用目标选择、安全和输出协议。

## 独立执行约束

即使根 Skill 未同时加载，也必须遵守：ID 只取用户明确输入、`config show` 或前序 action 返回，多候选时先询问；危险操作先单独确认并传 `--yes`；写请求不得重放；metadata 与 `--args-file` YAML 使用 lowerCamelCase，CLI flags 使用 kebab-case；可选列表只用参数文件中的 YAML `[]` 清空。

本 skill 管应用和应用版本配置，不负责构建发布流水线；发布走 `ccloud-delivery`，灰度走 `ccloud-canary`，运行态排障走 `ccloud-runtime-debug`。

## 快速决策

- 需要团队/项目/环境但用户没给：先用 `ccloud-team` 和 `ccloud-project` 定位。
- 创建 app：先 `project list-env` 找目标环境的 `projectId`，再作为 `app create --project-id` 使用。
- 更新 app：先定位 app，再用 `app update` patch 名称、描述、类型、等级、Harbor 项目或应用级日志采集配置。
- 删除空 app：先确认没有应用版本和负载均衡引用，再单独确认并执行 `app delete --yes`；不做级联删除。
- 查 app：`app list` 用 project + env 定位，`app comprehensive` 查完整配置。
- 创建/更新 app version 配置：先 `app comprehensive` 或 `app detail` 看现状，再只传用户要改的标量字段。
- 仅更新镜像发布不要用本 skill，走 `ccloud-delivery`。

## 命令参考

执行前按需读取 `references/app-manage.md`。
