---
name: ccloud-canary
description: Use when creating, monitoring, pausing, resuming, stepping, canceling, or diagnosing CCloud canary release jobs for a known CCloud app and cluster. 当用户要为明确的鲸云应用和集群创建、查看、暂停、恢复、推进、取消或诊断灰度发布任务时使用。
metadata:
  author: tangzhenhuang
  version: 2.0.8
---

# ccloud-canary

**REQUIRED SUB-SKILL:** 使用 `ccloud-cli` 的通用目标选择、安全和输出协议。

## 独立执行约束

即使根 Skill 未同时加载，也必须遵守：ID 只取用户明确输入、`config show` 或前序 action 返回，多候选时先询问；危险操作先单独确认并传 `--yes`；写请求不得重放；metadata 与 `--args-file` YAML 使用 lowerCamelCase，CLI flags 使用 kebab-case；可选列表只用参数文件中的 YAML `[]` 清空。

灰度是生产发布的高风险路径。创建前必须明确旧版本、目标镜像、副本数、流量阶梯和间隔。

## 快速决策

- 创建灰度：先 `app detail` 选 retain old version，再准备 imageTag，最后 `app canary`。
- 查进度：`app canary-status`，省略 jobId 时使用当前活跃 job。
- 手动推进/暂停/恢复：用户明确要求时执行。
- 取消灰度：危险操作，必须二次确认。

## 命令参考

执行前按需读取 `references/canary.md`。
