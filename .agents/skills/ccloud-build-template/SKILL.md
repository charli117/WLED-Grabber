---
name: ccloud-build-template
description: Use when viewing, creating, updating, or deleting CCloud build templates, or selecting CCloud build types, build images, base images, commands, and artifact settings. 当用户要查看、创建、修改或删除鲸云构建模板，或选择鲸云构建类型、构建镜像、基础镜像、命令和制品配置时使用。
metadata:
  author: tangzhenhuang
  version: 2.0.8
---

# ccloud-build-template

**REQUIRED SUB-SKILL:** 使用 `ccloud-cli` 的通用目标选择、安全和输出协议。

## 独立执行约束

即使根 Skill 未同时加载，也必须遵守：ID 只取用户明确输入、`config show` 或前序 action 返回，多候选时先询问；危险操作先单独确认并传 `--yes`；写请求不得重放；metadata 与 `--args-file` YAML 使用 lowerCamelCase，CLI flags 使用 kebab-case；可选列表只用参数文件中的 YAML `[]` 清空。

构建模板是 app 构建的上游配置。已知 `tplId` 时直接查询完整详情；`config show` 可发现当前仓库关联模板，`search build-template` 用于配置未命中时搜索当前鲸云的可见模板。

## 快速决策

- 查可用类型和默认值：`build-template types`。
- 不知道 tplId：先查 `config show`；当前目录确实是目标 Git 仓库时可说明写入后执行 `config init`；非 Git 或配置未命中时执行 `search build-template`，多候选先选择。
- 查模板当前完整配置：`build-template detail`。
- 创建模板：需要 teamId、GitLab URL、构建类型、镜像仓库、镜像名、分支、构建/运行命令。
- 更新模板：先确认 tplId 并执行 `build-template detail` 获取当前值；只有修改构建类型、镜像或命令时才查 `build-template types`。
- 删除模板：危险操作，必须二次确认。
- 只触发构建不修改模板时，走 `ccloud-delivery` 的 build 命令。

> 🧭 **Nexus 本地构建指南（2.0.4 同步保留）：** 创建或修改模板前按语言读取：
>
> - Node.js：`references/dockerize-node.md`（配套 `references/dockerize-node.Dockerfile`）。
> - Python / Go / Rust / 其他语言：`references/dockerize-by-language.md`。
>
> Python3Build 的 `tarPath=.`、跨架构 `imageTag` 等服务端缺陷在目标集群完成 live build
> 验证前，控制面必须保留 Python 直推兜底与 `architectures=amd64` 约束；CLI 2.0.4
> 的命令增强不能作为删除这些生产保护的证据。Python / Go / Rust 直推模板必须把
> `tarPath` 设为具体文件 `.nexus-direct-push-artifact`，并在真实镜像构建完成后将
> `Dockerfile-jenkins-local` 写成仅 `FROM <已构建镜像>` 的兼容 Dockerfile；禁止重新传
> `tarPath=.`，否则鲸云 post-build stage 会尝试移动当前工作目录并稳定失败。

## 命令参考

执行前按需读取 `references/build-template.md`。
