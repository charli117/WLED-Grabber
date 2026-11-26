# ccloud app 管理命令参考

## 目录

`list/create/update/delete` 管理应用；`comprehensive/create-app-version/update-app-version` 管理应用版本配置；参数较多时使用文末 YAML。

## list

```bash
ccloud-cli app list \
  --cluster-id <clusterId> \
  --major-project-id <majorProjectId> \
  --env-name <envName>
```

响应 `data[]` 只有 `id/name`。将所选项的 `id` 作为后续 `--app-id`（即 `appId`）；`clusterId` 来自本次查询参数，不在列表项中。创建前先查重。

## create

```bash
ccloud-cli app create --yes \
  --cluster-id <clusterId> \
  --project-id <projectEnvId> \
  --app-name <name> \
  --app-tag <tag> \
  --app-desc <desc> \
  --app-type <type> \
  --app-classification <B|A|S|SS> \
  --app-mode <Deploy|Job|DaemonSet> \
  --harbor-project-name <name> \
  [--log-type <CONSOLE|FILE|AGENT|CLOSED>] \
  [--log-time-pattern <pattern>] \
  [--log-dir </absolute/path>] \
  [--log-regexes <regex,...>] \
  [--log-max-stack-depth <1..30>] \
  [--log-skip-origin]
```

`appType` 可取 `*`、`Java`、`NodeJs`、`Python`、`C++`、`Android`、`iOS`、`Golang`。使用通配值时必须写成 `--app-type '*'`，避免 shell 展开。`project-id` 是 `project list-env` 返回的环境字段 `projectId`，该字段在环境更新/删除时又作为 `subEnvId` 使用，不是 `majorProjectId`。执行前确认环境、应用名和 Harbor 项目。

不传日志参数时，新应用的日志采集类型为 `CLOSED`。创建响应中的 `appId` 是 detail、版本创建和构建的主键；同时保留响应的 `teamId/projectId/majorProjectId/clusterId` 作为目标上下文，`logConfig` 是实际应用级日志配置摘要。

## update

```bash
ccloud-cli app update --yes \
  --app-id <appId> \
  --cluster-id <clusterId> \
  [--app-name <name>] \
  [--app-desc <desc>] \
  [--app-type <type>] \
  [--app-classification <B|A|S|SS>] \
  [--harbor-project-name <name>] \
  [--log-type <CONSOLE|FILE|AGENT|CLOSED>] \
  [--log-time-pattern <pattern>] \
  [--log-dir </absolute/path>] \
  [--log-regexes <regex,...>] \
  [--log-max-stack-depth <1..30>] \
  [--log-skip-origin|--no-log-skip-origin]
```

未传字段保持当前值。执行前读取当前应用并展示差异；`appMode` 和 `appTag` 不属于此更新 action。日志类型不变时只 patch 已传字段；切换类型时必须提供新类型的必填字段。旧版或 `EMPTY` 日志配置不能只传类型专属字段，必须同时传 `--log-type`。

日志类型规则：

- `CONSOLE` 必须配置 `logTimePattern`，`logRegexes` 可为空。
- `FILE` 必须配置 `logTimePattern`、绝对且非根目录的 `logDir`、至少一个 `logRegexes`。
- `AGENT` 仅支持 Java 应用，`logMaxStackDepth` 为 1..30、默认 20，`logSkipOrigin` 默认 false。
- `CLOSED` 不接收其他日志字段；不能传内部兼容类型 `EMPTY`。
- 修改后的应用级日志采集配置在下一次发布后生效，不自动更新或重启当前运行版本。

## delete

```bash
ccloud-cli app delete --yes \
  --app-id <appId> \
  --cluster-id <clusterId>
```

删除前先执行 `app detail` 和 `app comprehensive`，展示应用名、环境和集群，并确认应用没有版本；同时确认没有负载均衡引用。该命令只删除空 App，不级联删除版本、路由或负载均衡。取得单独确认后传 `--yes`；删除后重新执行 `app list` 或 `app detail`，确认目标已不存在，不重放删除请求。

## comprehensive

```bash
ccloud-cli app comprehensive --app-id <appId> --cluster-id <clusterId>
```

返回 `appConfig` 与 `appVersionOtherConfig`。创建或修改版本时，镜像名、端口、健康检查、资源和可选列表默认取这里的当前配置；`imageTag` 取用户明确值、构建成功响应或 `app images`，不要猜测。正文只摘要决策字段，完整对象仅在用户明确要求时展示。

## create-app-version

```bash
ccloud-cli app create-app-version --yes \
  --app-id <appId> \
  --cluster-id <clusterId> \
  --image-name <name> \
  --image-tag <tag> \
  --port "8080" \
  --replicas <n> \
  --health-check-type <http|tcp|exec|dubbo> \
  --health-check-delay-seconds <seconds> \
  --health-check-period-seconds <seconds> \
  --health-check-timeout-seconds <seconds> \
  --requests-cpu <cpu> \
  --limits-cpu <cpu> \
  --requests-memory-mi <Mi> \
  --limits-memory-mi <Mi> \
  [--pre] \
  [--run-command <cmd>] \
  [--env-vars KEY=VALUE,...] \
  [--health-check-port <port>] \
  [--health-check-path <path>] \
  [--health-check-command <cmd>] \
  [--host-config host=ip,...] \
  [--labels key=value,...] \
  [--annotations key=value,...]
```

从最新 RELEASE baseline 创建版本。创建和更新时都要求 `replicas >= 1`。`http` 还需 port/path，`tcp/dubbo` 需 port，`exec` 需 command。`--pre` 创建 PRE_RELEASE。端口是空格分隔的字符串，如 `"8080 9090"`；UDP 端口写成 `"UDP:5353"`。

环境变量可用 `--env-vars-file <path>`，文件每个非空行一个 `KEY=VALUE`。hostConfig、labels、annotations 也是列表参数，分别使用 `host=ip`、`key=value` 格式。

创建响应顶层的 `appVersionId` 是后续 update、deploy、traffic 和删除版本的主键；场景字段是 `appVerScenario`，实际镜像和副本位于 `appConfig.imageConfig.imageTag/replicaNum`。

## update-app-version

```bash
ccloud-cli app update-app-version --yes \
  --app-id <appId> \
  --cluster-id <clusterId> \
  --app-version-id <appVersionId> \
  [--image-name <name>] \
  [--image-tag <tag>] \
  [--port "8080"] \
  [--run-command <cmd>] \
  [--replicas <n>] \
  [--env-vars KEY=VALUE,...] \
  [--health-check-type <http|tcp|exec|dubbo>] \
  [--health-check-port <port>] \
  [--health-check-path <path>] \
  [--health-check-command <cmd>] \
  [--health-check-delay-seconds <seconds>] \
  [--health-check-period-seconds <seconds>] \
  [--health-check-timeout-seconds <seconds>] \
  [--requests-cpu <cpu>] \
  [--limits-cpu <cpu>] \
  [--requests-memory-mi <Mi>] \
  [--limits-memory-mi <Mi>] \
  [--host-config host=ip,...] \
  [--labels key=value,...] \
  [--annotations key=value,...]
```

未传字段保持当前值；清空 `envVars/hostConfig/labels/annotations` 等可选列表时，用 `--args-file` 中对应的 YAML `[]`，不要传空字符串。修改健康检查任一字段时同时传 `healthCheckType`，执行前展示 `appVersionId`、scenario 和差异。

更新响应中的 `appVersionId/imageTag/replicas/scenario` 用于核对有效快照；部署就绪仍以 `app detail` 的副本状态为准。

## YAML 输入

参数较多时使用 `--args-file`，控制参数 `--yes` 仍写在命令行：

```bash
ccloud-cli app create-app-version --args-file app-version.yaml --yes
```

```yaml
appId: <appId>
clusterId: <clusterId>
pre: false
imageName: demo-http
imageTag: dev-xxx
port: "8080"
replicas: 1
envVars:
  - FEATURE_ENABLED=true
healthCheckType: http
healthCheckPort: 8080
healthCheckPath: /
healthCheckDelaySeconds: 30
healthCheckPeriodSeconds: 10
healthCheckTimeoutSeconds: 3
requestsCpu: 0.5
limitsCpu: 1
requestsMemoryMi: 512
limitsMemoryMi: 1024
hostConfig:
  - api.local=10.0.0.10
labels:
  - tier=backend
annotations:
  - prometheus.io/scrape=true
```

应用日志参数同样使用平铺 lowerCamelCase 字段，例如：

```yaml
appId: <appId>
clusterId: <clusterId>
logType: FILE
logTimePattern: yyyy-MM-dd HH:mm:ss.SSS
logDir: /data/logs
logRegexes:
  - app*.log
```
