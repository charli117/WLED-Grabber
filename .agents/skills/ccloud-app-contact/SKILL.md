---
name: ccloud-app-contact
description: Use when an administrator needs to find a CCloud app owner or incident contact from appId plus clusterId, a domain plus URL, or an exact Pod IP. 当管理员需要根据鲸云应用与集群、域名与 URL、或 Pod IP 反查应用负责人和故障联系人时使用。
metadata:
  author: tangzhenhuang
  version: 2.0.8
---

# ccloud-app-contact

**REQUIRED SUB-SKILL:** 使用 `ccloud-cli` 的通用认证、目标选择和输出协议；应用或容器搜索同时使用 `ccloud-search`。

## 独立执行约束

即使根 Skill 未同时加载，也必须遵守：ID 只取用户明确输入、`config show` 或前序 action 返回，多候选时先询问；危险操作先单独确认并传 `--yes`；写请求不得重放；metadata 与 `--args-file` YAML 使用 lowerCamelCase，CLI flags 使用 kebab-case；可选列表只用参数文件中的 YAML `[]` 清空。

这是管理员排障工作流。联系人 API 仍按项目可见范围鉴权，并且只接受 USER 主体的 API Key；不要把该 Skill 当成绕过项目权限的入口。

## 已知应用

有可靠的 `appId + clusterId` 时直接执行：

```bash
ccloud-cli app contact --app-id <appId> --cluster-id <clusterId>
```

解释 `source`：

- `LAST_VALID_OPERATOR`：最近有效人工版本操作人，`lastOperateTime` 有值。
- `TEAM_PRODUCT_MANAGER`：没有有效操作人，返回团队全部产品经理，时间为空。
- `NONE`：没有联系人，正常返回空 `contacts`；不要改用应用创建人。

## 域名与 URL

1. 从 URL 提取 path，去掉 query 和 fragment；不解码、不合并重复斜杠，空路径按 `/`。
2. 从完整路径开始，每次按最后一个 `/` 去掉一段，最终包含根路径。例：`/api/v1/a/b/c`、`/api/v1/a/b`、`/api/v1/a`、`/api/v1`、`/api`、`/`。
3. 按顺序逐个查询：

```bash
ccloud-cli search lb --domain <domain> --key-word <candidatePath>
```

4. 搜索结果是模糊匹配，必须在本地精确过滤 `hostName == 输入域名` 且 `requestPath == 当前候选路径`。完整路径接受 `prefix` 或 `absolute`；较短候选只接受 `prefix`。
5. 在第一层有效候选处停止，不再查询更短路径。唯一命中时使用其 `appId + clusterId` 执行联系人命令。
6. 同层多命中时展示每项的 `psdcloudId/projectId/appId/clusterId`，让用户选择；不要按名称、顺序或相似度擅自决定。

## Pod IP

执行容器搜索：

```bash
ccloud-cli search app --key-word <podIp> --search-type 1 --from 0 --size 100
```

必须精确过滤 `containerIp == 输入 IP`；宿主机 IP `host`、`podMsg` 或其他模糊字段都不能视为命中。唯一结果使用其 `appId + clusterId` 查询联系人；多结果让用户选择并展示 `psdcloudId/projectId/appId/clusterId/containerIp`。结果被分页截断时继续翻页后再判定唯一性。

## 其他入口与输出

首版不调用通用 identifier 接口。任何其他可靠流程只要产出 `appId + clusterId`，都复用已知应用步骤。

最终只展示应用、集群、联系人、来源和最近操作时间；无权限、应用不存在、集群不匹配或跨云失败时保留后端错误，不改猜其他应用。
