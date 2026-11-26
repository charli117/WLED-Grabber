# ccloud resource query 命令参考

## query

```bash
ccloud-cli resource query \
  --cluster-id <clusterId> \
  --resource-id <resourceId> \
  [--psdcloud-id <psdcloudId>] \
  --raw-command '<command>'
```

`resourceId` 来自 `.ccloud.yml`、`config show` 的 `resources`、`search resource` 或前序 action 返回，不是 instanceId。metadata/help 中的数字 ID 仅为示例，不是默认值；例如 `50/101/201` 都不得直接照抄，多候选时先让用户选择。

目标来自跨鲸云 `search resource` 时，必须将返回的 `psdcloudId + clusterId + resourceId` 原样传给 query。`psdcloudId` 只负责选择目标 psdcloud，`clusterId` 是该目标端的业务/边缘集群；不得用其中一个替代或推导另一个。本地配置目标可省略 `psdcloudId`。

## search resource

```bash
ccloud-cli search resource \
  --cluster-id <clusterId> \
  --type <resourceType> \
  --keyword <keyword> \
  [--psdcloud-id <psdcloudId>] \
  [--team-id <teamId>] [--from 0] [--size 20]
```

资源发现顺序：明确 `clusterId/resourceId` → `config show` → 仅在目标 Git 仓库中 `config init` → `search resource`。搜索结果不写回配置。

`clusterId` 必须由用户明确提供，或由 `.ccloud.yml.clusters` 根据用户给出的集群名称唯一匹配；“内网”不能唯一确定时必须继续询问。目标来自跨鲸云搜索时，必须同时传该页返回的 `psdcloudId`，不得根据边缘 `clusterId` 在当前 psdcloud 反查路由。`keyword` trim 后至少 2 个字符，可使用名称、identity、secondaryIdentity、master/slave host 或描述。

调用方无法判断 `type` 时，读取 action help/metadata 中当前允许的可查询类型，并以同一组 `psdcloudId/clusterId/keyword/teamId` 对每种类型做有限次只读 `search resource`，最后按 `psdcloudId + clusterId + resourceId` 合并去重。不能要求用户先区分普通 MySQL 与 EdgeMySQL，也不能枚举 metadata 之外的类型。

返回是单个目标集群的分页，并显式包含 `psdcloudId`；唯一候选时直接使用结果中的 `psdcloudId + clusterId + resourceId` 执行 query，多候选先让用户选择。

## 资源匹配

常见类型：`MySQL`、`EdgeMySQL`、`Oceanbase`、`PolarDB`、`Redis`、`RocketMQ`。以配置里的 `resources` 分组为准。

匹配字段：`resourceType`、`clusterId`、`resourceId`、`name`、`identity`、`secondaryIdentity`、`masterHost`、`slaveHost`、`desc`。

EdgeMySQL 搜索结果中的 `clusterId` 是资源所属的管理/资源集群，查询时必须保持不变；边缘业务集群和隧道路由码由服务端处理，不作为 `resource query` 的替代参数。

## Agent 工作流边界

- Agent 只生成单条 `SELECT`、`SHOW`、`DESCRIBE`、`EXPLAIN` 或最终为 SELECT 的 `WITH ... SELECT`，不得生成多语句、DDL、DML、存储过程或状态修改函数。
- Redis 与 RocketMQ 只使用文档列出的查询白名单及其参数约束；Agent 不得自行扩展命令，也不得尝试脚本或复合命令。
- 用户提供写入或复合命令时直接拒绝，不尝试发送后观察结果，也不能用用户确认放开边界。这是 Agent 行为约束，不代表后端会校验或拒绝；API 是否还有额外校验不属于 Skill 保证。

## 结果处理

成功外层仍是 JSON：

```json
{
  "resource": "resource",
  "action": "query",
  "data": {
    "querySuccess": true,
    "message": "success",
    "result": "<rendered result>"
  }
}
```

`querySuccess == true` 展示 `result`；为 false 时展示 `message` 并标记业务失败。

`result` 格式：SQL 类资源是 ASCII 表格；Redis 是字符串、数字、`(nil)`、列表等；RocketMQ 是原始文本。
