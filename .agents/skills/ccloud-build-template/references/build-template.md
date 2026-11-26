# ccloud build-template 命令参考

## types

```bash
ccloud-cli build-template types
```

创建前先执行；更新构建类型、镜像或命令时才需要执行。选择字段：

每个 build type 下的 `buildImage[]` 和 `validBaseImage[]` 都是数组，先在所选 build type 内选择一项，再读取其字段：

- `buildTypes[].name` -> `--build-name`
- `buildTypes[].taskCode` -> `--task-code`
- selected build type 的 `buildImage[].registryUrl` -> `--build-image`
- selected build type 的 `validBaseImage[].registryUrl` -> `--base-image`
- `buildTypes[].defaultBuildCommand` -> `--build-command` 的参考值
- `buildTypes[].defaultTarPath` -> `--tar-path` 的参考值
- `buildTypes[].defaultRunCommand` -> `--run-command` 的参考值
- `buildTypes[].extendMap[].key/value` -> build 时的 `--extend-map`
- `enums.architectures[]` -> `--architectures`，`enums.jsBuildTemplate[].value` -> `--js-build-template`

数组候选必须从同一个 selected build type 中选择，不能把不同构建类型的镜像和 taskCode 拼在一起。

## create

```bash
ccloud-cli build-template create \
  --team-id <teamId> \
  --name <name> \
  --gitlab-url <url> \
  --build-name <buildName> \
  --task-code <taskCode> \
  --build-image <image> \
  --base-image <image> \
  --branch <branch> \
  --image-repo <repo> \
  --image-name <name> \
  --build-command <cmd> \
  --tar-path <path> \
  --run-command <cmd> \
  [--architectures amd64,arm64] \
  [--enable-incremental-build]
```

`gitlabUrl` 必须是带 `.git` 的 SSH 或 HTTP(S) clone URL，例如 `git@gitlab.example.com:team/repo.git` 或 `https://gitlab.example.com/team/repo.git`；网页浏览地址、缺少 `.git` 的地址和其他协议不得提交。

`build-command`、`tar-path`、`run-command` 创建时必须显式传入；CLI 不会自动从 `types` 补值，需要从上面的默认字段复制或按项目实际情况填写。

`teamId` 来自 `ccloud-team` 的 team list。创建响应字段是 `templateId`；后续 detail/update/delete 以及 build override 将它作为 `tplId`，CLI flag 为 `--tpl-id`。

Node 多阶段构建可选，通常只在 `--js-build-template multipleStage` 时传：`--prefix-shell`、`--install-command`、`--hyphen-shell`、`--multiple-stage-build-command`、`--suffix-shell`、`--tar-files`、`--build-cache-path`、`--initial-shell`、`--dependencies`、`--ignore-files`。

## detail

```bash
ccloud-cli build-template detail --tpl-id <tplId>
```

detail 是只读 action，用于更新前读取模板当前完整可编辑快照。`templateId/teamId/name/gitlabUrl` 用于核对目标和归属；构建、制品以及 Node 多阶段字段与 update 的可编辑字段一一对应。`gitlabUrl` 是无凭据的 SSH clone URL。

detail 不返回内部 `productId/codeRepoId/repositoryId`。`config show` 和 `config/build-templates` 用于发现当前仓库关联的 `tplId/name`；未命中时使用当前鲸云的搜索入口：

```bash
ccloud-cli search build-template --keyword <keyword> [--team-id <teamId>] [--from 0] [--size 20]
```

搜索返回的 `templateId` 作为 `--tpl-id`；结果只是候选摘要，不能替代 detail。多候选时根据名称、团队、仓库路径和分支让用户选择。

## update

```bash
ccloud-cli build-template update \
  --tpl-id <tplId> \
  [--name <name>] \
  [--gitlab-url <url>] \
  [--build-name <buildName>] \
  [--task-code <taskCode>] \
  [--build-image <image>] \
  [--base-image <image>] \
  [--branch <branch>] \
  [--image-repo <repo>] \
  [--image-name <name>] \
  [--build-command <cmd>] \
  [--tar-path <path>] \
  [--run-command <cmd>] \
  [--architectures amd64,arm64] \
  [--enable-incremental-build]
```

`update` 不传 `--team-id`；模板归属由 `--tpl-id` 解析。未传字段保持原值；需要清空可选 `architectures` 时使用参数文件中的 YAML `[]`。

更新前先执行 detail，基于当前快照展示目标 tplId、归属团队和拟修改字段；不要从名称猜测 tplId，也不要用 repo discovery 的精简结果代替详情。

Node 多阶段字段在 `update` 也支持，语义同 create；只在需要修改时传对应字段：`--js-build-template`、`--prefix-shell`、`--install-command`、`--hyphen-shell`、`--multiple-stage-build-command`、`--suffix-shell`、`--tar-files`、`--build-cache-path`、`--initial-shell`、`--dependencies`、`--ignore-files`。

更新响应的 `templateId/name/buildName/taskCode` 用于核对实际模板；其 `templateId` 仍按 `tplId` 传入后续命令。

## delete

```bash
ccloud-cli build-template delete --yes --tpl-id <tplId>
```

危险操作。删除前确认模板 id、名称、所属团队和影响应用。
