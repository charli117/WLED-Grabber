# ccloud runtime debug 命令参考

## detail

```bash
ccloud-cli app detail --app-id <appId> --cluster-id <clusterId>
```

展示版本、镜像、scenario、trafficWeight、replicaNum、availableReplicas、unavailableReplicas。

## pods

```bash
ccloud-cli app pods \
  --app-id <appId> \
  --cluster-id <clusterId> \
  [--app-version-id <appVersionId>]
```

Pod 选择规则：

- 用户指定 podName：直接用。
- 只有一个 Pod：直接用。
- 崩溃/重启/排障：优先 `ready=false`、`phase!=Running`、`restartCount>0`。
- 多候选：展示 podName、appVersionId、phase、ready、restartCount、startTime。

## logs

```bash
ccloud-cli app logs \
  --app-id <appId> \
  --cluster-id <clusterId> \
  --pod-name <podName> \
  [--container container] \
  [--tail-lines 200] \
  [--limit-bytes 262144] \
  [--previous]
```

默认主容器 `container`。`tail-lines` 最大 2000，`limit-bytes` 最大 1048576。用户要求继续看/刷新时重新执行。

## observe logs

```bash
ccloud-cli observe logs \
  --app-id <appId> \
  --cluster-id <clusterId> \
  [--psdcloud-id <psdcloudId>] \
  [--start-time 2026-07-16T08:00:00Z] \
  [--end-time 2026-07-16T08:30:00Z] \
  [--query "level = 'ERROR' AND message LIKE '%timeout%'"] \
  [--size 1000]
```

用于查询 LiteLog 中的历史应用日志。目标来自跨鲸云搜索时，必须同时保留结果页的 `psdcloudId` 并传 `--psdcloud-id`；`psdcloudId` 只选择目标 psdcloud，`clusterId` 仍是目标端的业务/边缘集群，不得互换或相互推导。本地目标可省略 `psdcloudId`。

`startTime/endTime`（CLI flags 为 `--start-time/--end-time`）必须同时提供或同时省略，显式提供时 `endTime 必须晚于 startTime`；时间使用 RFC 3339。省略时服务端使用最近 30 分钟。`size <= 0` 按 1000 处理，超过 5000 会截到 5000。

日志流由目标集群所在 psdcloud 自动解析，与正式“应用日志”入口共用 `log.system.url.template.map`：优先匹配具体 `clusterId`，再按边缘 `edge` 或 `default` 模板获取 `stream_name`。CLI 不接受 stream 参数，以响应中的 `stream` 确认实际查询流；旧模板没有 `stream_name` 时才兼容回退为主集群 `ali_app` 或边缘集群 `edge_app`。

响应中的 `startTime/endTime` 是服务端实际采用的 effective time range，`stream/size` 用于确认日志流和返回上限。`data` 是 LiteLog 返回并反序列化后的 JSON 值，通常为对象或数组，不是固定文本，也不是可继续读取的流式游标。

`query` 是受限条件表达式，可使用字段比较、`AND/OR/NOT`、`LIKE`、字面量 `IN`、`BETWEEN`、`IS NULL` 和括号。可以带开头的 `where`，不支持函数、子查询、`UNION` 或多条语句；应用过滤由服务端强制添加，不能在 `query` 中覆盖。

## observe access-logs

```bash
ccloud-cli observe access-logs \
  --app-id <appId> \
  --cluster-id <clusterId> \
  [--psdcloud-id <psdcloudId>] \
  [--domains api.example.com,admin.example.com] \
  [--request-paths /api/orders,/api/users] \
  [--start-time 2026-07-16T08:00:00Z] \
  [--end-time 2026-07-16T08:30:00Z] \
  [--query "status >= 500 AND request LIKE '/api/%'"] \
  [--size 1000]
```

用于查询目标应用当前 L5 HTTP/HTTP-IOT 路由对应的 APISIX access log。服务端从应用所属路由生成强制的域名和请求路径范围，并在该范围内追加 `query`；CLI 不接受 stream 参数，不能绕过应用范围查询整个 APISIX 日志流。

`domains` 可省略；省略时查询应用全部当前 L5 域名，显式传入时每个域名都必须属于目标应用。空列表、其他应用域名和没有当前 L5 路由的应用会返回参数或状态错误。路由匹配使用服务端当前的 `requestPath/matchMode`，已经删除的历史路由不在查询范围内。

`requestPaths`（CLI flag 为 `--request-paths`）可省略；每一项都是不带 query、fragment 或通配符的精确绝对路径。提供后，服务端先验证路径被目标应用当前 L5 路由覆盖，再按网关的同域名最长路径优先规则判断实际归属：其他应用的更短父路由不会阻断查询，更具体或同等具体的其他应用路由仍会拒绝；通配域名与具体域名重叠时保持保守拒绝。验证通过后，服务端以精确路径及其 query-string 变体生成强制查询范围。目标应用存在宽前缀和其他应用子路由时，应使用 `requestPaths` 查询明确属于目标应用的路径。路径不属于目标应用、实际归属其他应用、为空或包含不安全片段时会被拒绝。

未提供 `requestPaths` 时保持宽路由校验：如果目标应用前缀覆盖同域名下其他应用路由，服务端拒绝该域名的查询。`query` 始终追加在服务端强制范围之后，不能用其中的 `request` 条件替代 `requestPaths` 权限校验，也不能扩大权限范围。

时间、`size` 和受限 `query` 的规则与 `observe logs` 一致。目标来自跨鲸云搜索时必须传对应 `psdcloudId`，由目标 psdcloud 解析当地 access log stream 和路由数据；`clusterId` 始终是应用所属业务或边缘集群 ID。

响应中的 `domains/effectiveRoutes` 是服务端实际采用的查询范围；提供 `requestPaths` 时，`effectiveRoutes` 返回通过校验的精确路径范围。`stream` 是实际 APISIX 日志流，`data` 是 LiteLog 返回并反序列化后的 JSON 值。统计请求次数时读取 LiteLog 返回的 `data.total`，不能用受 `size` 限制的记录条数代替。access log 可能包含客户端 IP、User-Agent 等敏感字段，只保留排障所需内容，不在消息中无差别倾倒完整结果。

## observe dependencies

```bash
ccloud-cli observe dependencies \
  --app-id <appId> \
  --cluster-id <clusterId> \
  [--psdcloud-id <psdcloudId>] \
  [--start-time 2026-07-16T08:00:00Z] \
  [--end-time 2026-07-16T08:30:00Z]
```

用于分析单个应用调用的服务与中间件依赖。`appId` 从 `config show`、`app detail` 或搜索结果获取，`clusterId` 必须是该应用所属集群。目标来自跨鲸云搜索时，必须传结果页的 `psdcloudId`；它是 psdcloud 路由 ID，不是业务集群 ID。本地目标可省略。`startTime/endTime` 必须同时提供或同时省略；显式时间使用 RFC 3339，且 `endTime` 必须晚于 `startTime`。省略时查询最近 30 分钟，响应 `startTime/endTime` 是服务端实际采用并统一转换为 UTC 的 effective time range。

每条记录保留 service-map 返回的顺序和重复项：`caller` 是调用发起方，`callee` 是调用目标，不能根据当前查询的 appId 擅自翻转。尤其 `MQ_CONSUME` 通常表示消息中间件为 caller、消费应用为 callee；`MQ_PRODUCE` 通常是生产应用为 caller、消息中间件为 callee。以响应字段为准。

`requestRate` 是查询时间窗口内的平均每秒请求数，不是窗口累计调用量。`callTypeName` 为服务端提供的稳定名称，未知类型返回 `UNKNOWN`。`calleeMetadata` 仅在目标元数据可查询时返回，缺失不代表依赖不存在。当前 service-map 可能对部分 `MQ_CONSUME` 返回 `requestRate=0`，本 action 忠实透传，不自行修正或推算。

## exec-in-container

```bash
ccloud-cli app exec-in-container --yes \
  --app-id <appId> \
  --cluster-id <clusterId> \
  --pod-name <podName> \
  [--container container] \
  [--timeout-seconds 30] \
  [--limit-bytes 262144] \
  --command '<command>'
```

Agent 只能把 `command` 作为进程和参数直接执行，不得生成 shell 包装，也不得生成或执行变量展开、管道、重定向、`&&`、`;`、`sh -c`、`bash -c` 或 `ash -c`。`command` 最大 4096 字符，拆分后最多 64 个参数。

执行前展示完整命令和目标 Pod 并单独确认。Agent 不得生成或执行文件写入/删除、包管理器、进程信号、配置修改及其他状态改变命令；`curl` 仅允许 GET/HEAD，不得使用 `-d/--data`、上传或自定义写方法。推荐 `ls`、`cat`、`env`、`ps`、`netstat` 和只读健康检查。这是 Agent 行为约束，不代表后端会校验或拒绝，不能依赖后端兜底。

响应字段 `exitCode`、`timedOut` 共同判定结果：仅 `timedOut=false` 且 `exitCode=0` 表示命令成功；`stdout/stderr` 是输出。`stdoutTruncated` 或 `stderrTruncated` 为 true 表示对应输出因大小限制不完整，应缩小命令范围或提高允许范围后重查，不能仅凭截断内容下结论；`durationMillis` 是实际执行耗时。
