# ccloud delivery 命令参考

## 目录

`构建/跨集群推镜像/查询版本和镜像/原地部署/新建版本/删除版本/流量与回滚`。

## 构建

```bash
ccloud-cli build trigger-build \
  --branch <branch> \
  [--app-id <appId>] \
  [--incremental] \
  [--tpl-id <tplId>] \
  [--extend-map BUILD_ENV=fat,OTHER_KEY=value]
```

参数组合规则：

- 提供 `appId` 时保持应用构建语义：`tplId` 可省略并使用应用绑定模板；显式 `tplId` 覆盖应用绑定模板。
- 不提供 `appId` 时是独立模板构建，必须提供准确的 `tplId`；用于 npm 包等没有鲸云应用关联的仓库。
- `appId` 和 `tplId` 不能同时缺失。不能使用同团队的无关应用代替缺失的 app；搜索不到应用但已找到唯一准确模板时，直接省略 `--app-id`。

仅当当前目录是目标构建模板或应用对应的源码 Git 仓库时检查 dirty 和未推送提交；提醒远端构建不会包含这些本地内容，但不硬阻塞。返回 `taskId` 后按根 Skill 的节奏轮询。独立模板构建响应中的 `appId` 为 `null`，不影响后续 status/log 查询。

```bash
ccloud-cli build status --task-id <taskId>
ccloud-cli build log --task-id <taskId> --position 0
```

`position >= 0`。`log.data.position` 是下一次读取游标，后续把它传回 `--position`，不要重复输出旧日志。`state` 离开“调度中/执行中”即终态；失败时先展示 status 的错误摘要，再读取增量日志定位原因。成功后使用 `image.imageTag`。

```bash
ccloud-cli build history --app-id <appId> [--tpl-id <tplId>] [--from <n>] [--size <n>]
ccloud-cli build cancel --task-id <taskId>
```

分页必须满足 `from >= 0`、`size > 0`。history 只读；响应的 `tasks[].taskId` 可继续传给 status/log/cancel，`amount` 用于判断是否还有分页。cancel 只取消给定任务，不重放构建。

## 跨集群推镜像

```bash
ccloud-cli build image-push-parameter --app-id <appId>

ccloud-cli build push-image \
  --app-id <sourceAppId> \
  --image-tag <tag> \
  --dst-cluster-id <clusterId>
```

先检查 image-push-parameter 的 `lastParamFound`：只有为 `true` 时，`imageName/remoteRepo` 才是可复用的上次参数；为 `false` 时不要调用 push-image，服务端会拒绝，需先在鲸云页面完成一次推镜像配置/操作。

`app-id` 是源应用。push-image 返回 `taskId`，使用同一 `build status/log` 流程等待，默认上限 30 分钟。

## 查询版本和镜像

```bash
ccloud-cli app detail --app-id <appId> --cluster-id <clusterId>
ccloud-cli app images --app-id <appId> --cluster-id <clusterId>
```

detail 正文关注 `appVersionId/scenario/imageTag/trafficWeight/replicaNum/availableReplicas`。`images` 返回候选项的 `tag/buildTime`；将所选 `tag` 作为后续参数 `imageTag`（CLI flag 为 `--image-tag`）。

## 原地部署

```bash
ccloud-cli app deploy --yes \
  --app-id <appId> \
  --cluster-id <clusterId> \
  --app-version-id <appVersionId> \
  --image-tag <tag>
```

原地滚动更新。DEV/FAT 在用户明确指定版本后执行；PRE_RELEASE 可直接部署；PRO 必须单独确认。随后轮询 detail，直到目标版本 `availableReplicas == currentReplicaNum == replicaNum` 或进入失败状态。

## 新建版本

```bash
ccloud-cli app new-app-version --yes \
  --app-id <appId> \
  --cluster-id <clusterId> \
  --replicas <n> \
  --image-tag <tag> \
  [--pre]
```

`replicas >= 1`。`--pre` 创建 PRE_RELEASE，否则创建 RELEASE。PRO 发布和回滚必须确认应用、镜像、版本类型和副本数；创建后默认等待最多 10 分钟。

创建响应的 `appVersionId` 是后续 detail、traffic 和 delete-app-version 的目标；`imageTag/replicas/scenario` 用于核对创建结果。

> ℹ️ **`new-app-version` vs `create-app-version`（命令对齐说明）：** 本 skill 的交互式
> 流程用 `app new-app-version`（从最近 release config 派生，仅 `--replicas`/`--image-tag`/`--pre`）；而**控制面自动部署管线**
> （`ccloud-deploy.ts` 的 `ensureAppVersion`）用的是 **`app create-app-version`**
> ——它从最新 release baseline 派生、应用 CLI-safe 标量覆盖（见 `ccloud-app-manage`）。二者
> 是 ccloud-cli 的不同子命令，**用途不同、勿混用**：自动管线已固定 `create-app-version`
> （2.0.2 live-verified）。上游清单 U5 已确认：二者是独立命令、语义不可合并，文档与代码各自保留。

同一应用最多 1 个 PRE_RELEASE、2 个 RELEASE。达到上限时先读取 detail，由用户决定是否删除旧版本。

## 删除版本

```bash
ccloud-cli app delete-app-version --yes \
  --app-id <appId> \
  --cluster-id <clusterId> \
  --app-version-id <appVersionId>
```

删除前必须重新执行 detail：

- 用户明确要求删除具体版本时，展示 `appVersionId`、版本类型、镜像、当前流量和可能的承接版本，只取得一次删除确认后直接执行。Skill 不把 `trafficWeight == 0` 作为执行前提，也不要求针对流量的额外二次确认。
- 复用底层现有删除逻辑：两个启用 RELEASE 时，`AppVersionDeleteService` 可能先调整保留版本的流量再删除目标；唯一 RELEASE、负载均衡、锁定等现有约束仍由底层判定。Skill 不模拟迁移逻辑，不增加健康状态硬门禁。
- PRE_RELEASE 遵循相同的目标展示和单次删除确认要求。
- 删除后重新读取 detail，确认目标版本消失；若目标原本承载流量，同时核对保留 RELEASE 的实际流量结果，不根据删除前快照推断。

## 流量与回滚

```bash
ccloud-cli app traffic --yes \
  --app-id <appId> \
  --cluster-id <clusterId> \
  --traffic <appVersionId>=<weight>,<appVersionId>=<weight>
```

仅用于 RELEASE。`--traffic` 必须恰好包含当前 detail 中的两个 RELEASE `appVersionId`，不能遗漏或加入其他版本，且权重合计为 100。执行前展示每个版本的镜像和新旧权重；响应仅表示权重请求已应用，随后重新 detail 核对。灰度进行中不能直接切流，应先按 `ccloud-canary` 处理当前任务。

生产发布推荐“new-app-version -> 等待就绪 -> traffic”；回滚先从 images/detail 选择已验证 tag，再新建版本并切流，不直接修改旧版本。
