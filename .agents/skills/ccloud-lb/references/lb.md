# ccloud lb 命令参考

## 发现与查询

```bash
ccloud-cli lb valid-domain --cluster-id <clusterId> --team-id <teamId>
ccloud-cli lb valid-ingress-class --cluster-id <clusterId>
ccloud-cli lb list-l5 --cluster-id <clusterId> --app-id <appId>
ccloud-cli lb list-l4 --cluster-id <clusterId> --app-id <appId>
```

`teamId` 优先来自目标应用 `app detail` 返回的 `teamId`；没有该来源时再使用用户明确输入或前序 action 返回。L5 先查团队可用域名；从响应的 `domainName/wildcard/wildcardUsage` 判断用法，通配域名只表示可创建具体子域，hostName 不传 `*.example.com`。L4 从 valid-ingress-class 的 `ingressClassName/displayName` 选择，并把 `ingressClassName` 传给 `--ingress-class`。更新和删除只使用 list 返回的 `lbAppIds`。

## 创建

```bash
ccloud-cli lb create --yes \
  --cluster-id <clusterId> \
  --app-id <appId> \
  --lb-type <http|http-iot|tcp|udp> \
  --container-port <port> \
  [--host-name <host>] \
  [--match-mode <prefix|absolute>] \
  [--request-path <path>] \
  [--forward-path <path>] \
  [--upstream-type <ewma|roundrobin|least_conn|chash>] \
  [--lb-key <key>] \
  [--ingress-class <class>] \
  [--proxy-protocol] \
  [--client-proxy-protocol] \
  [--ssl]
```

HTTP/HTTP-IOT 创建时必须提供 `hostName/requestPath/forwardPath`；TCP/UDP 创建时必须提供 `ingressClass`。执行前展示应用、cluster、域名或端口以及转发目标。

创建响应的 `lbAppIds` 是后续 update/delete 的路由 ID；`items` 是服务端重新查询到的有效配置，用于核对 host/port/path 和后端应用。继续修改前仍重新 list。

## 更新

```bash
ccloud-cli lb update --yes \
  --cluster-id <clusterId> \
  --app-id <currentAppId> \
  --lb-app-ids <id,...> \
  --container-port <port> \
  [--forward-app-id <newBackendAppId>] \
  [--host-name <host>] \
  [--match-mode <prefix|absolute>] \
  [--request-path <path>] \
  [--forward-path <path>] \
  [--upstream-type <ewma|roundrobin|least_conn|chash>] \
  [--lb-key <key>] \
  [--ingress-class <class>]
```

update 是 patch：除必填 containerPort 外，省略字段保留每条路由自己的当前值；省略 forwardAppId 保留当前后端应用。修改后端时目标应用必须同集群、同项目。

`forwardAppId` 来自 app list/search/detail 的明确候选；不要根据应用名猜测。更新响应的 `lbAppIds/items` 用于核对实际修改结果。

TCP 的 `proxyProtocol/clientProxyProtocol/ssl` 三个协议开关不可更新；即使使用布尔否定参数也会被拒绝。需要改变这些开关时先确认影响，删除原 TCP 路由后按新配置重建。UDP 的协议开关可以更新，具体正向/否定 flag 以当前 action help 为准。

## 删除

```bash
ccloud-cli lb delete --yes \
  --cluster-id <clusterId> \
  --app-id <appId> \
  --lb-app-ids <id,...>
```

删除前重新 list，展示 `lbAppIds`、协议、host/port/path、后端应用和 cluster，并取得单独确认。
