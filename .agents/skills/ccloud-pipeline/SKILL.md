---
name: ccloud-pipeline
description: Use when searching CCloud pipelines, reading a CCloud pipeline summary or pending approval, approving or resetting a node, starting a database change pipeline, or collecting test-release or no-test release pipeline image and code context. 当用户要搜索鲸云流水线、查看流水线摘要或待办、通过或打回审批节点、发起数据库变更流水线，或获取送测或免测发布的镜像与代码上下文时使用。
metadata:
  author: tangzhenhuang
  version: 2.0.8
---

# ccloud-pipeline

**REQUIRED SUB-SKILL:** 使用 `ccloud-cli` 的通用目标选择、安全和输出协议。

## 独立执行约束

即使根 Skill 未同时加载，也必须遵守：ID 只取用户明确输入、`config show` 或前序 action 返回，多候选时先询问；危险操作先单独确认并传 `--yes`；写请求不得重放；metadata 与 `--args-file` YAML 使用 lowerCamelCase，CLI flags 使用 kebab-case；可选列表只用参数文件中的 YAML `[]` 清空。

本 skill 面向流水线搜索、摘要查询、数据库变更流水线发起、当前用户待办审批，以及送测或免测发布流水线上下文收集。发布上下文动作沿用历史名称 `test-release-*`，只支持送测和免测发布流程，不要把它当成所有流水线类型的通用上下文接口。

## 快速决策

- “查流水线状态/当前到哪一步”：如果不知道来源，先执行 `pipeline search`，再用结果中的 `psdcloudId + pipelineId` 执行 `pipeline summary`。
- “按名称、团队、模板或状态查流水线”：直接执行 `pipeline search`，后端会查询所有已配置鲸云并全局排序分页；同一筛选维度的多个值为 OR，不同维度为 AND。
- “我有哪些待处理流水线”：执行 `pipeline search --relations PENDING_TO_ME`；只需要数量时加 `--size 1` 并读取响应的 `count`。
- “通过/打回这个流水线”：使用搜索结果中的 `psdcloudId + pipelineId` 先查 `pipeline summary`，确认 `currentSeq`、当前节点和处理人，再执行 `approval-pass` 或 `approval-reset`；这两个动作是危险操作。
- “执行 SQL/发起数据库变更”：取得用户明确给出的 `clusterId + resourceId`，并确认资源类型只能是 `MySQL`、`Oceanbase` 或 `PolarDB`；展示目标资源、SQL、定时/审批/验证选项并单独确认，然后执行 `pipeline database-change --yes`。缺少 `clusterId` 时先从 `config show` 或 `search resource` 的唯一结果获取，不得猜测；`EdgeMySQL`、`Redis`、`RocketMQ` 等资源即使可被搜索或快捷查询，也不能发起该流水线；不得改用只读的 `resource query` 执行写 SQL。
- “送测或免测发布流水线要拿镜像、代码信息做分析”：优先按已知 `pipelineId` 执行 `test-release-context`，后端会自动识别两种流程；只有应用维度需求时执行 `test-release-by-app` 反查进行中的送测或免测发布流水线。
- 非送测、非免测发布流水线调用 `test-release-context` 时，只把返回的 `summary` 和 `warnings` 告诉用户，不伪造构建、镜像或仓库上下文。
- `pipeline search` 和 `test-release-*` 不要求用户提供 `psdcloudId`；`summary` 和审批 action 必须使用搜索结果中的 `psdcloudId` 精确路由。
- `database-change` 由后端根据目标环境选择 `DATABASE_CHANGE` 或 `ALIYUN_DATABASE_CHANGE` 并初始化/提交首节点；请求不接收模板 ID 或 `psdcloudId`。

## 命令参考

执行前按需读取 `references/pipeline.md`。需要解释命令结果、比较送测与线上镜像或执行审批时，必须读取其中对应 action 的“返回字段”小节，不要直接向用户倾倒完整 JSON。
