---
name: ccloud-lb
description: Use when managing CCloud load balancers, domains, ingress classes, L5 HTTP routes, or L4 TCP/UDP routes for a known CCloud app and cluster. 当用户要为明确的鲸云应用和集群管理负载均衡、域名、Ingress Class、L5 HTTP 或 L4 TCP/UDP 路由时使用。
metadata:
  author: tangzhenhuang
  version: 2.0.8
---

# ccloud-lb

**REQUIRED SUB-SKILL:** 使用 `ccloud-cli` 的通用目标选择、安全和输出协议。

## 独立执行约束

即使根 Skill 未同时加载，也必须遵守：ID 只取用户明确输入、`config show` 或前序 action 返回，多候选时先询问；危险操作先单独确认并传 `--yes`；写请求不得重放；metadata 与 `--args-file` YAML 使用 lowerCamelCase，CLI flags 使用 kebab-case；可选列表只用参数文件中的 YAML `[]` 清空。

LB 绑定 app。缺 app/team/project 信息时，先用 `ccloud-app-manage`、`ccloud-project` 或 `ccloud-team` 定位。

## 快速决策

- HTTP/HTTP-IOT：先 `lb valid-domain`，再 `lb list-l5`，创建或更新 L5。
- TCP/UDP：先 `lb valid-ingress-class`，再 `lb list-l4`，创建或更新 L4。
- 更新/删除：必须先 list，使用返回的 `lbAppIds`。
- 通配域名：创建时传具体子域名，例如 `api.example.com`，不要传 `*.example.com`。
- 删除 LB 是危险操作，必须二次确认。

## 命令参考

执行前按需读取 `references/lb.md`。
