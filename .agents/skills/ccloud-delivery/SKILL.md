---
name: ccloud-delivery
description: Use when building, pushing images, deploying, publishing pre-release or release versions, shifting traffic, or rolling back a CCloud app with explicit CCloud or repository context. 当用户在明确的鲸云或代码仓库上下文中要求构建、推送镜像、部署、发布预发或正式版本、切流量或回滚应用时使用。
metadata:
  author: tangzhenhuang
  version: 2.0.8
---

# ccloud-delivery

**REQUIRED SUB-SKILL:** 使用 `ccloud-cli` 的通用目标选择、安全和输出协议。

## 独立执行约束

即使根 Skill 未同时加载，也必须遵守：ID 只取用户明确输入、`config show` 或前序 action 返回，多候选时先询问；危险操作先单独确认并传 `--yes`；写请求不得重放；metadata 与 `--args-file` YAML 使用 lowerCamelCase，CLI flags 使用 kebab-case；可选列表只用参数文件中的 YAML `[]` 清空。

本 skill 面向开发者日常交付：应用构建、无应用关联的独立模板构建、推镜像、部署、预发、生产发布、回滚。灰度发布的创建和控制走 `ccloud-canary`。

## 快速决策

- “构建一下”：确认 branch；有准确 app 时按 app 构建，没有 app 但有准确模板时按 tplId 独立构建；随后轮询 `build status`。
- “构建后部署到 fat/dev”：必须先选 app -> 确认 branch -> `build trigger-build` -> 轮询 `build status` -> 部署 imageTag。
- “推到生产/跨集群”：源 app 查镜像 -> `build push-image` -> 目标 app 发布。
- “预发”：优先更新已有 PRE_RELEASE；没有则新建 PRE_RELEASE。
- “生产发布”：推荐新建 release version -> 等待就绪 -> `app traffic` 切流，不推荐原地 deploy。
- “回滚”：从 `app images` 和当前 `app detail` 选历史 tag，推荐新建版本后切流。
- “删除旧版本”：仅在用户明确要求删除具体版本时执行；展示目标与影响并取得一次删除确认后，直接调用 `app delete-app-version --yes`，不在 Skill 层增加流量门禁。

## 命令参考

执行前按需读取 `references/delivery.md`。
