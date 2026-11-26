# ccloud project 命令参考

## list

```bash
ccloud-cli project list \
  --psdcloud-id <psdcloudId> \
  --team-id <teamId> \
  [--keyword <keyword>]
```

psdcloudId 和 teamId 来自 team list，不硬编码。metadata/help 中的数字 ID 仅为示例，不是默认值；例如 `50/101/201` 都不得直接照抄。候选正文展示 `psdcloudId/teamId/majorProjectId/majorProjectName`。

## create

```bash
ccloud-cli project create --yes \
  --cluster-id <clusterId> \
  --team-id <teamId> \
  --major-project-name <name> \
  --major-project-desc <desc> \
  --docker-project-name <repo>
```

clusterId 是随项目创建的默认环境集群。先查同团队项目，确认名称、描述和镜像仓库项目。

创建响应的 `majorProjectId` 用于后续 project/list-env；默认环境从 `envList[]` 选择，并保留其 `subEnvId/clusterId/envName`。

## update

```bash
ccloud-cli project update --yes \
  --psdcloud-id <psdcloudId> \
  --major-project-id <majorProjectId> \
  [--major-project-name <name>] \
  [--major-project-desc <desc>] \
  [--docker-project-name <repo>]
```

psdcloudId 必须取自 project list 的同一条结果。省略字段保持不变，执行前展示差异。

## list-env

```bash
ccloud-cli project list-env \
  --psdcloud-id <psdcloudId> \
  --major-project-id <majorProjectId> \
  [--only-local-env]
```

响应环境项的实际 ID 字段是 `projectId`。同一个值在 app create 中传给 `--project-id`，在 project update-env/delete-env 中传给 `--sub-env-id`；不要把它与 `majorProjectId` 混用。候选还需展示 `clusterId/envName/displayName/envType/namespace`。

## create-env

```bash
ccloud-cli project create-env --yes \
  --cluster-id <clusterId> \
  --major-project-id <majorProjectId> \
  --env-name <name> \
  --display-name <name> \
  --env-type <0|1|2|3|4> \
  --namespace <namespace> \
  [--deploy-label <id>]
```

envType：0 blank、1 dev、2 fat、3 uat、4 pro。Agent 禁止使用平台配置的系统 namespace；提交前应换成用户选择的业务 namespace，被平台拒绝后也必须要求用户重新选择，不得猜测或自动改名重试。PRO 创建必须单独确认项目、cluster、namespace。

`deploy-label` 只接受用户明确提供或平台发现结果中的 ID；当前 Skill 没有 deploy label 查询 action，不能根据名称猜测。创建响应的 `subEnvId` 用于后续环境更新/删除和应用创建。

## update-env

```bash
ccloud-cli project update-env --yes \
  --cluster-id <clusterId> \
  --sub-env-id <subEnvId> \
  [--env-name <name>] \
  [--display-name <name>] \
  [--deploy-label <id>]
```

update-env 不接受 envType 或 namespace。先 list-env 获取目标和当前值；PRO 环境更新单独确认。

更新响应的 `subEnvId/clusterId/envName/displayName` 用于核对结果；如继续操作，仍以该 `subEnvId` 作为目标。

## delete-env

```bash
ccloud-cli project delete-env --yes \
  --cluster-id <clusterId> \
  --sub-env-id <subEnvId> \
  [--delete-project]
```

删除前重新 list-env，展示环境、项目、clusterId。只有用户明确要求删除最后一个本地环境及项目时才传 `--delete-project`。
