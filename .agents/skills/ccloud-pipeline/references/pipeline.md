# ccloud-pipeline 命令参考

## 目录

`通用查询/数据库变更/审批/送测或免测发布上下文/用户需求处理模板`。

`search` 会查询所有已配置鲸云，不接收 `psdcloudId`。`summary`、`approval-pass`、`approval-reset` 必须使用搜索结果中的 `psdcloudId + pipelineId` 精确定位。`test-release-context` 和 `test-release-by-app` 沿用历史名称，支持送测与免测发布流程，只查询当前鲸云，也不接收 `psdcloudId`。

正文只呈现下面列出的决策字段、warning 和下一步；完整 JSON 仅在用户明确要求时输出。

## 数据库变更

`database-change` 是危险写操作。`clusterId + resourceId` 只能来自用户明确输入、`config show` 或 `search resource` 的唯一结果；目标资源类型只支持 `MySQL`、`Oceanbase`、`PolarDB`，必须从资源候选的 `resourceType` 核对。`EdgeMySQL`、`Redis`、`RocketMQ` 等资源即使支持搜索或快捷查询，也不能发起数据库变更流水线。执行前必须展示目标资源、完整 SQL、`needDbaApproval/executeTime/needVerify/verifyStep`，单独确认后传 `--yes`：

```bash
ccloud-cli pipeline database-change --cluster-id <clusterId> --resource-id <resourceId> --sql '<sql>' --yes
```

SQL 建议放入 args-file，避免 shell 引号和多行转义问题：

```bash
ccloud-cli pipeline database-change --args-file database-change.yaml --yes
```

```yaml
clusterId: 50
resourceId: 201
sql: |-
  alter table demo add column remark varchar(255) null;
needDbaApproval: false
needVerify: true
verifyStep: 检查 remark 字段以及相关读写链路
```

必填字段为 `clusterId/resourceId/sql`。后端根据 `clusterId` 精确路由到目标 psdcloud，并校验 `resourceId` 确实属于该集群，不再跨所有鲸云探测资源。`needDbaApproval`、`executeTime`（epoch milliseconds）、`needVerify`、`verifyStep` 属于 `DB_CRUD_RISK_CONTROL` 可选字段；用户没有提供时不要擅自补默认值。SQL 非空、最大 1048576 个字符，禁止 `create index` 语法；创建索引应改用 `alter table xxx add index`。

后端会按目标 psdcloud 环境选择系统模板：内网 `DATABASE_CHANGE`，线上 `ALIYUN_DATABASE_CHANGE`。它先用 SQL Inspect 生成执行计划、表信息和自动审批判定，再一次性提交首节点的三个表单：`DB_CRUD_START_FORM`、`DB_CRUD_RISK_EVALUATE`、`DB_CRUD_RISK_CONTROL`。`$replacements` 是可选的表单辅助字段，`infoTip` 是展示提示字段，两者均不参与模板字段兼容性判断。Agent 不传模板 ID，也不自行生成风险评估字段。

返回字段：

| 字段 | 含义 |
|---|---|
| `psdcloudId` / `pipelineId` | 后续精确查询流水线的联合定位信息。 |
| `currentNodeId` / `currentSeq` | 推进后的当前节点；状态读取失败时 `currentSeq` 可能为 `null`。 |
| `pipelineState` | `INIT/RUNNING/SUCCESS/FAILED/UNKNOWN`。 |
| `templateCode` | 实际选择的 `DATABASE_CHANGE` 或 `ALIYUN_DATABASE_CHANGE`。 |
| `pipelineUrl` | 流水线页面链接。 |
| `resultState` | `STARTED_CONFIRMED` 或 `STARTED_UNCONFIRMED`。 |
| `warning` | 只有后置状态确认失败时返回。 |

`STARTED_UNCONFIRMED` 表示创建和首节点推进已返回流水线链接，但后置摘要读取失败；保留返回的联合 ID 并执行 `pipeline summary`，绝不能再次发起。错误 `DATABASE_CHANGE_START_OUTCOME_UNKNOWN` 也表示同步写调用的最终结果未知，禁止自动重放原写请求，应先只读搜索确认：

- 已从 `config show` 或资源搜索结果持有可靠 `teamId`：执行 `pipeline search --team-ids <teamId> --template-codes DATABASE_CHANGE,ALIYUN_DATABASE_CHANGE --relations CREATED_BY_ME`。
- 只有原请求的 `resourceId`，没有可靠 `teamId`：执行 `pipeline search --name <resourceId> --template-codes DATABASE_CHANGE,ALIYUN_DATABASE_CHANGE --relations CREATED_BY_ME`。流水线名称由后端包含目标 `resourceId`，但仍需结合更新时间、模板和状态核对候选；多结果不能自动选择。

## 通用查询

```bash
ccloud-cli pipeline summary --psdcloud-id <psdcloudId> --pipeline-id <pipelineId>
ccloud-cli pipeline search --from 0 --size 10
ccloud-cli pipeline search --states RUNNING --relations CREATED_BY_ME
ccloud-cli pipeline search --relations PENDING_TO_ME
ccloud-cli pipeline search --relations PENDING_TO_ME --size 1
```

不同 psdcloud 的流水线 ID 可能重复。`search.data[]` 每项都会返回来源 `psdcloudId`，后续查询和审批必须同时保留 `psdcloudId + pipelineId`，不要只使用流水线 ID。

### `summary`

返回字段：

| 字段 | 含义 |
|---|---|
| `psdcloudId` / `pipelineId` | 流水线的联合定位信息。 |
| `name` | 流水线名称。 |
| `teamId` / `teamName` | 所属主团队。 |
| `templateName` | 流水线模板名称。 |
| `state` | `INIT`、`RUNNING`、`SUCCESS`、`FAILED` 或 `UNKNOWN`。 |
| `currentSeq` | 当前节点序号，也是审批参数来源。 |
| `currentNode` | 当前节点 `{title,state,processorName}`；旧数据不完整时可能为 `null`。 |
| `updateTime` | 最近更新时间，可能为 `null`。 |

响应只保留当前节点，不包含完整节点历史。面向用户通常展示 `psdcloudId/pipelineId/name/state/currentSeq/currentNode`。

### `search`

支持 `name`、`teamIds`、`templateCodes`、`states`、`relations`、`from`、`size`。状态支持 `RUNNING/SUCCESS/FAILED`；关系支持 `CREATED_BY_ME/PENDING_TO_ME/SOLVED_BY_ME`。同一维度多个值为 OR，不同维度为 AND。`size` 范围为 1 到 100，且 `from + size` 不能超过 1000，避免全局排序为大偏移扫描过多远端分页。

返回 `{from,size,count,data}`；`count` 是所有已配置鲸云中符合条件的总数，`data[]` 每项结构与 `summary` 相同并带来源 `psdcloudId`。结果先按 `updateTime` 全局倒序，再应用 `from/size` 全局分页；任一鲸云查询失败时整个 action 失败，不返回可能误导用户的部分结果。

待办统一使用 `relations=PENDING_TO_ME`。只需要数量时设 `size=1` 并读取 `count`，没有独立 todo action。

## 审批

```bash
ccloud-cli pipeline approval-pass --yes \
  --psdcloud-id <psdcloudId> \
  --pipeline-id <pipelineId> \
  --current-seq <currentSeq>

ccloud-cli pipeline approval-reset --yes \
  --psdcloud-id <psdcloudId> \
  --pipeline-id <pipelineId> \
  --current-seq <currentSeq> \
  --reset-desc "打回原因"
```

执行前必须用相同 `psdcloudId + pipelineId` 获取最新 summary，并确认 `currentSeq`、节点名称、处理人和用户意图。权限和受控动作校验由目标 psdcloud 的 pipeline-server 完成。

返回字段为 `{psdcloudId,pipelineId,action,processedSeq,processedNodeTitle}`。`processedNodeTitle` 是执行前节点名称；通过或打回后流水线当前节点可能已经变化，需要再次查询 summary 才能确认最终状态。

## 送测或免测发布上下文

```bash
ccloud-cli pipeline test-release-context --pipeline-id <pipelineId>
ccloud-cli pipeline test-release-by-app --app-id <sourceAppId>
```

这两个动作固定查询当前鲸云。返回中的 `psdcloudId` 用于标识结果来源，不作为请求参数。

### `test-release-context`

返回字段：

| 字段 | 含义 |
|---|---|
| `summary` | 精简流水线摘要，结构同通用 `summary`。 |
| `supported` | 是否识别到送测 `FAT_BUILD_DEPLOY` 或免测 `PREPARE_BEFORE_RELEASE` 上下文。 |
| `warnings[]` | 部分信息缺失或依赖查询降级，不一定代表整个请求失败。 |
| `testImages[]` | 送测流程为当前送测镜像；免测流程为发布前准备候选镜像，并在 warning 中明确提示。 |
| `proImages[]` | 送测流程为 sourceApp 关联的 PRO 基线；免测流程为任务指定目标 PRO 应用与集群的线上基线。 |
| `codeContexts[]` | 候选镜像对应的代码仓库上下文。 |

流程类型按已进入节点中的任务结构自动判断：存在 `FAT_BUILD_DEPLOY` 时优先按送测流程解析，即使同时存在 `PREPARE_BEFORE_RELEASE`；只有不存在 FAT、但存在 PREP 时才按免测流程解析。两者都不存在时返回 `supported=false`、摘要和 warning。

### 送测流程

`testImages[]`：

| 字段 | 含义 |
|---|---|
| `sourceAppId` / `targetAppId` | FAT 源应用与本次送测目标应用。 |
| `imageName` / `imageTag` / `fullImage` | 当前送测镜像；部分地址信息缺失时 `fullImage` 可能为 `null`。 |
| `commit` | 从 `imageTag` 解析出的 commit，失败时为 `null` 并产生 warning。 |

送测镜像仅来自 `FAT_BUILD_DEPLOY`。优先使用任务详情中的 `mirrorTag`；只有缺少 `mirrorTag` 时才读取 quick-task 构建结果。`targetApp.appVersionList` 可能受 pipeline-server 缓存影响，不参与镜像选择或一致性比较。

`proImages[]`：

| 字段 | 含义 |
|---|---|
| `sourceAppId` | 用于和送测镜像分组对比。 |
| `appId` / `appName` | 关联 PRO 应用。 |
| `clusterId` / `envName` | PRO 环境位置。 |
| `trafficWeight` | 当前版本流量权重，只返回大于 0 的 RELEASE + ENABLE 版本。 |
| `imageName` / `imageTag` / `fullImage` / `commit` | 线上基线镜像及从 tag 解析出的 commit。 |

`codeContexts[]`：

| 字段 | 含义 |
|---|---|
| `repositoryName` | 仓库名称。 |
| `cloneUrl` | 单一 clone 地址，优先 SSH，缺失时使用 HTTP。 |
| `branch` / `commit` | FAT 构建分支和镜像 tag 中的 commit。 |
| `commitUrl` | 对应 commit 页面；缺失仓库或 commit 时为 `null`。 |

不要从返回值中寻找任务 ID、构建模板 ID、仓库内部 ID 或应用版本 ID，这些实现字段不会对 CLI 暴露。镜像 tag commit 解析支持 `<branch>-<commit>`、`<branch>-<commit>-<MMddHHmm>`、`fakeBranch-<commit>-<MMddHHmm>`；解析失败时不要伪造 commit。

### 免测流程

免测流程从“发布前准备”节点的 `PREPARE_BEFORE_RELEASE` 任务读取 `sourceApp`、明确的目标 `targetApp`、`buildTemplate`、`branch`、`mirrorTag` 和 quick-task 信息：

- `testImages[]` 表示发布前准备候选镜像，不是 FAT 送测镜像；优先使用 `mirrorTag`，缺失时才读取成功的 quick-task 构建输出。
- `proImages[]` 只查询任务明确指定的目标 PRO 应用与集群，并只返回 `RELEASE + ENABLE + trafficWeight > 0` 的版本。
- `codeContexts[]` 仍来自构建模板和仓库服务，不暴露构建模板内部 ID、仓库账号或带凭据地址。
- `warnings[]` 会明确说明免测流程中 `testImages` 的字段语义。

### `test-release-by-app`

返回 `{psdcloudId,appId,contexts}`。`contexts[]` 每项结构同 `test-release-context`，数量直接读取 `contexts.length`；不再返回 `count` 或 `relatedTasks`。

## 用户需求处理模板

1. 已知流水线 ID 时执行 `test-release-context`；只知道源应用时执行 `test-release-by-app`。
2. 先读取 `warnings[]` 判断字段语义，再汇总 `summary.currentNode`，并按 `sourceAppId` 对比 `testImages[]` 与 `proImages[]`。
3. 拉代码时使用 `codeContexts[].cloneUrl/branch/commit`，不要改用分支 HEAD。
4. 保留关键 warning；`supported=false` 时只汇报流水线摘要，不伪造镜像上下文。
