---
name: ccloud-search
description: Use when searching CCloud applications, containers, build templates, or managed resources, or reverse-looking up CCloud L5 routes. 当用户要搜索鲸云应用、容器、构建模板或托管资源，或反查鲸云 L5 路由时使用。
metadata:
  author: tangzhenhuang
  version: 2.0.8
---

# ccloud-search

**REQUIRED SUB-SKILL:** 使用 `ccloud-cli` 的通用目标选择、安全和输出协议。

## 独立执行约束

即使根 Skill 未同时加载，也必须遵守：ID 只取用户明确输入、`config show` 或前序 action 返回，多候选时先询问；危险操作先单独确认并传 `--yes`；写请求不得重放；metadata 与 `--args-file` YAML 使用 lowerCamelCase，CLI flags 使用 kebab-case；可选列表只用参数文件中的 YAML `[]` 清空。

搜索是只读发现入口。应用、容器和 L5 搜索可跨鲸云；构建模板只搜索当前鲸云；资源搜索只搜索明确 `clusterId` 所在的单个集群。跨鲸云结果中的 `psdcloudId` 是路由到目标 psdcloud 的服务 ID，`clusterId` 是目标端的业务/边缘集群 ID；两者不能互换。搜索结果只用于当前任务，不写回 `.ccloud.yml`。

## 应用/容器搜索

```bash
ccloud-cli search app --key-word <keyword> --search-type <1|2> [--cluster-name <clusterName>] [--from 0] [--size 5]
```

- `searchType` 只支持 `1=容器信息`、`2=应用信息`。
- `keyword` 去除首尾空白后不能为空；`from` 必须大于等于 0，`size` 范围为 1 到 100。
- 已知集群名称（例如用户说“233i 上的应用”）时传 `--cluster-name 233i`；服务端先精确解析集群，再限定应用计数、分页或 Pod 查询范围，避免全局搜索同名边缘部署。
- `clusterName` 可选，参数文件使用 `clusterName`。提供时 trim 后不能为空，区分大小写精确匹配当前用户可见的集群名称；未命中或跨鲸云/同鲸云存在重名时返回错误，不回退全局搜索。此时核实完整名称，不自动移除该条件重试。
- 不传 `clusterName` 保持跨鲸云搜索；传入且唯一命中时只返回目标 psdcloud 的一页，保留该页 `psdcloudId` 与结果 `clusterId`。
- 不要在 app 接口使用负载均衡或异常应用搜索类型。
- 用户没有指定分页时使用后端默认值：`from=0`、`size=5`。

## 返回解读

- 返回按 psdcloud 分组，读取 `data.totalCount` 和 `data.pages[].psdcloudId/result/count`。
- `result[]` 是稳定对象。
- 通用字段：`appId/appName/appDesc/appTag/appUrl/namespace/clusterId/clusterName`。
- 应用搜索额外关注：`teamId/teamName/majorProjectId/projectId/projectName/envName/envType`。
- 容器搜索额外关注：`containerIp/host/podMsg`。
- 分页是每套 psdcloud 各自分页后合并，不要当成全局统一排序结果。

## 域名反查

```bash
ccloud-cli search lb --domain <domain> [--key-word <requestPathKeyword>]
```

- 仅支持 L5 域名和 requestPath 反查；任何 LB 管理操作转到 `ccloud-lb`。
- `domain` 必填，精确匹配负载均衡域名/hostName。
- `keyWord` 选填，只用于按 `requestPath` 模糊查；不要用它查询域名、`forwardPath`、`lbAppId` 或 `lbAppVersionId`。
- 返回按 psdcloud 分组，读取 `data.totalCount` 和 `data.pages[].psdcloudId/result/count`。
- 结果字段关注：`hostName/matchMode/requestPath/forwardPath/appId/appName/lbAppId/lbId/teamId/projectId/clusterId/url`。
- 当前只覆盖现有后端 `SearchType.LB_INFO=4` 的 L5 负载均衡摘要搜索，不使用 `searchType=4` 调 app 接口。

## 构建模板搜索

```bash
ccloud-cli search build-template --keyword <keyword> [--team-id <teamId>] [--from 0] [--size 20]
```

- 只搜索当前鲸云中当前用户可见的模板，不做 HyperCloud 或跨鲸云聚合。
- `keyword` trim 后不能为空，匹配模板名称或数字模板 ID；`teamId` 只用于在当前用户可见团队中继续收窄。
- 返回 `totalCount/from/size/result[]`；候选展示 `templateId/name/teamId/teamName/repositoryPath/branch/buildName/taskCode`。
- 唯一命中后，把 `templateId` 作为后续 `build-template detail --tpl-id` 的值；多候选先让用户选择。

## 资源搜索

```bash
ccloud-cli search resource \
  --cluster-id <clusterId> \
  --type <resourceType> \
  --keyword <keyword> \
  [--psdcloud-id <psdcloudId>] \
  [--team-id <teamId>] [--from 0] [--size 20]
```

- 能从用户输入、`.ccloud.yml` 或前序结果确定资源类型时只搜索该类型。调用方无法确定类型时，不要求用户理解内部资源分类；读取 action help/metadata 中当前允许的可查询类型，对每种类型使用相同的 `psdcloudId/clusterId/keyword/teamId` 做有限次只读搜索，再按 `psdcloudId + clusterId + resourceId` 合并去重候选。不得枚举 metadata 之外的类型，也不得并发洪泛调用。
- `clusterId` 由用户明确给出时直接使用；`.ccloud.yml.clusters` 能按用户给出的名称唯一匹配时使用其 ID。
- 用户只说“内网资源”但不能唯一映射到一个集群时，继续询问具体集群或 `clusterId`，不得硬编码或照抄示例数字。
- `clusterId` 来自跨鲸云应用、容器或 L5 搜索结果时，必须同时保留该页的 `psdcloudId` 并传 `--psdcloud-id`；来自当前鲸云配置且未跨鲸云时可省略。不得根据 `clusterId` 猜测 `psdcloudId`。
- `clusterId` 必填且大于 0；`psdcloudId` 提供时必须大于 0；`type` 只允许 MySQL、EdgeMySQL、Oceanbase、PolarDB、Redis、RocketMQ 等可查询类型；`keyword` trim 后至少 2 个字符。
- keyword 可来自名称、identity、secondaryIdentity、master/slave host 或描述。返回单集群的 `psdcloudId/clusterId/totalCount/from/size/result[]`。
- 唯一命中后将返回的 `psdcloudId + clusterId + resourceId` 原样用于 `resource query`；多候选先展示 `resourceId/resourceType/teamId/name/identity/masterHost/slaveHost/desc` 让用户选择。
- EdgeMySQL 的资源归属 `clusterId` 是搜索结果返回的管理/资源集群，不是边缘业务集群；隧道路由码由服务端资源实例配置解析。调用方不得把边缘业务集群 ID 替换进 `resource query`，也不得从名称自行提取或拼接路由码。

## 输出

- 面向用户汇总关键 ID、名称、环境、团队和集群；容器搜索额外展示容器 IP、宿主机和 Pod 信息；负载均衡搜索展示域名、路径、后端应用、`lbAppId/lbId`。
- 不要原样倾倒完整 JSON；多 psdcloud 命中时按 `psdcloudId` 分组呈现。
- 无结果时说明搜索类型和查询条件；应用/容器搜索再说明分页范围。
