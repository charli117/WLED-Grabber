---
name: project-sync
description: >-
  指引在 InsForge Nexus 项目空间内同步代码与项目记忆，支持本地与在线两类项目：
  在线项目从 GitLab 拉取最新代码 + 还原项目记忆；本地项目把本机代码推送到
  GitLab（已配置仓库则推送到目标仓库，未配置则由平台自动建仓后再推）。
  命中：项目同步、同步仓库最新代码、拉取最新代码、git pull 同步、推送本地代码、
  本地代码推上 GitLab、恢复项目记忆、合并会话记忆、恢复 .claude/.omp、
  项目类型互转无仓库、本地转在线建仓推码、local→remote 无仓库引导、
  convert target remote gitlab required、自动建仓、project-sync。
version: 2.3.0
author: luowei
---

# 项目同步（本地 ⇄ 在线）与无仓库自动建仓推码

> 本 skill 是 self-contained 操作手册。所有端点签名、scope 语义、凭证与转换回调链均已 inline。

## 1. 适用场景

| 场景                                      | 项目类型     | 动作                                                                                       | 端点                           |
| ----------------------------------------- | ------------ | ------------------------------------------------------------------------------------------ | ------------------------------ |
| 拉取仓库最新代码到工作区                  | 在线(remote) | 服务端在 agent 容器内 `git pull --ff-only origin main`                                     | `POST /sync`                   |
| 恢复 / 合并项目记忆                       | 在线(remote) | 从最近含记忆的备份还原 `.claude` 会话 + `.omp/agent`                                       | `POST /sync`                   |
| 把本机代码推送到 GitLab（已配置仓库）     | 本地(local)  | 服务端返回仓库地址 + 一次性 push session → 本 skill 本机 `git push`                        | `POST /sync`                   |
| 把本机代码推送到 GitLab（**未配置仓库**） | 本地(local)  | 服务端用平台 provision 配置**自动建仓** → 返回地址 + 一次性 push session → 本机 `git push` | `POST /sync`                   |
| 本地项目上线（切到在线编码）              | 本地→在线    | 先 `/sync` 把代码推上 GitLab（含码），再 `/convert` 切换                                   | `POST /sync` → `POST /convert` |

**核心语义：**

- **在线项目**的代码在 agent 容器里 → `/sync` 让服务端把最新代码/记忆**拉进**工作区。
- **本地项目**的代码在**你的本机** → 服务端拿不到本机文件，`/sync` 只负责**准备好推送目标**（绑定或自动建仓）并返回仓库地址 + 一次性 push session；**推码由本 skill 在本机执行**。

### 同步、转换与发布不是一回事

- 本 skill 的 `/sync` 只同步代码/记忆或准备 GitLab push，不触发生产发布。
- `nexus skill sync` 只同步 skill 库；当前没有等价的通用 `nexus project sync` 命令可以替代本协议。
- local 项目同步完成后仍是 `codingMode=local`；要使用 Task Studio，必须在 push 成功后再调用 `/convert {target:"remote"}`，等待 Agent clone 成功并最终 flip mode。
- 生产发布不按 `codingMode` 分流：普通应用源码统一使用 `nexus deploy --source .`；只有已有代码变更的非空 Task 才使用 pipeline。不要把 `/sync`、`/convert` 或 Git push 报告为“已发布”。

## 1.1 发布前仓库收敛门禁

**发布前必须完成仓库代码同步。**

当 `deploy-publish` 的生产分支 / “应用发布管道”调用本 skill 作为前置步骤时，目标不是单向 pull 或 push，而是让本次发布源码同时包含本地/在线工作区修改与 GitLab `main` 的最新变更（统一入口选择「预览发布」时不经过本门禁）：

1. 识别实际 Git 仓库根、`codingMode` 和 `origin/main`；先用正常 commit 保留本次应发布的本地或在线工作区修改，不得 stash 后遗漏、`reset --hard` 或强推。
2. local：调用 `/sync` 准备仓库和 push session；push 前先 `git fetch origin main`，把 `origin/main` merge/rebase 到当前提交，解决冲突并验证后推送 `HEAD:main`。
3. remote：调用 `/sync {scope:"code"}` 并等待 `project.sync.code.*` 终态；若因本地提交或远端分叉无法 fast-forward，手动 merge/rebase，验证后 push。
4. 再次 `git fetch origin main`，要求 `git status --porcelain` 为空，且 `git rev-parse HEAD` 与 `git rev-parse refs/remotes/origin/main` 相同。
5. 冲突、同步失败、凭证失败、未推送提交、SHA 不一致或终态未知时停止发布；保留分支、SHA 和脱敏错误供修复。只有门禁通过后才返回 `nexus-app` 执行发布。

此门禁是项目源码同步；`nexus skill sync` 不能替代。发布失败后若 Agent 修复或修改了源码，必须重新执行完整同步门禁，不能直接重试部署。

## 2. 同步端点 `POST /api/v1/projects/:id/sync`

同一端点按项目类型（`codingMode`）分流：

### 在线(remote)项目 —— 拉取代码 + 还原记忆

- **RBAC：** member 及以上
- **Body：** `{ "scope": "code" | "memory" | "all" }`（默认 `all`）
- **响应：** `202 { data: { projectId, status: "syncing", scope } }`，编排在响应后异步执行，进度记入 `project.sync.*` 事件

| scope    | 行为                                                 | 冲突策略                                                                                                         |
| -------- | ---------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------- |
| `code`   | 容器内 `git -C /app/data pull --ff-only origin main` | **非 fast-forward 不强合**：记 `project.sync.code.conflict` 事件 + hint，让你手动 commit/stash 后再 merge/rebase |
| `memory` | 取最近含记忆的备份 → 还原 memory tar → 合并          | 会话 `.claude/projects` **no-clobber 合并**（`cp -rn`，保留本地新会话）；`.omp/agent` **覆盖**（`cp -rf`）       |
| `all`    | 先 `code` 再 `memory`，各自 best-effort              | 同上；一步失败不阻断另一步                                                                                       |

```bash
# 在线项目：把最新代码 + 记忆拉进在线工作区
curl -X POST "$BASE/api/v1/projects/$PID/sync" \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"scope":"all"}'
```

### 本地(local)项目 —— 准备推送目标（绑定 / 自动建仓）+ 一次性 push session

- **RBAC：** **admin**（会签发短时 push session、并可能自动建仓）
- **Body：** 无需（scope 对本地无意义，服务端只准备推送目标）
- **响应：** `200 { data: { projectId, mode: "local", gitlabUrl, pushSessionId, justCreated } }`
  - `gitlabUrl`：推送目标仓库地址（已配置则为你绑定的地址；未配置则为自动新建的地址）
  - `pushSessionId`：5 分钟有效、只能交换一次的 opaque session；`null` 表示项目没有存储 PAT，需要使用本机既有 Git 凭证
  - `justCreated`：`true` 表示这次自动建了仓

使用 `POST /api/v1/projects/:id/sync/push-session` 交换 session。session 只能消费一次；交换成功时返回由 control-plane 临时签发、仅含 GitLab `write_repository` scope 的 project access token，不返回项目长期 PAT。session 会绑定签发时的仓库 URL 与加密凭证指纹；其间若重新绑定仓库或轮换 PAT，交换会以 `PROJECT_BINDING_CHANGED` 失效，必须重新调用 `/sync`。临时 token ID/issuer/到期时间只存生命周期元数据，`/sync` 响应、push-session 表和日志均不存储明文 PAT 或临时 token。

- **错误：** `422 GITLAB_REQUIRED` —— 未绑定仓库**且**平台未配置 provision token（`GITLAB_PROVISION_TOKEN` / `deploy.gitlab_provision_base_url` / `deploy.gitlab_provision_group_path`，见 `/admin/system-settings#deploy`）。按 `[hint]`：在项目设置绑定一个仓库地址，或请管理员配置自动建仓。

> **自动建仓怎么来的：** 本地项目未配置仓库时，服务端用平台 provision 配置在目标 group 下建一个空仓库，把地址 + scoped 令牌加密回写项目设置，并只返回一次性 session。空仓库**随即**被下面的 `git push` 填满，不会遗留空仓。

## 3. 本地项目：把本机代码推到 GitLab（`/sync` 完整流程）

本 skill 在**本地编码环境（代码所在处）运行**。一次「本地同步」= 调 `/sync` 拿到推送目标 → 本机 `git push`：

```bash
set -euo pipefail

# ① 让服务端准备好推送目标（绑定已配置仓库，或用平台配置自动建仓），拿回地址 + 一次性 session
RESP=$(curl -fsS -X POST "$BASE/api/v1/projects/$PID/sync" \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json")
GITLAB_URL=$(printf '%s' "$RESP" | python3 -c \
  'import json,sys; print(json.load(sys.stdin)["data"]["gitlabUrl"])')
PUSH_SESSION_ID=$(printf '%s' "$RESP" | python3 -c \
  'import json,sys; value=json.load(sys.stdin)["data"].get("pushSessionId"); print(value or "")')
unset RESP

cd <你的本地项目目录>
git init -q 2>/dev/null || true
git remote add origin "$GITLAB_URL" 2>/dev/null || git remote set-url origin "$GITLAB_URL"
git add -A
if ! git diff --cached --quiet; then
  git commit -m "chore: sync local workspace to GitLab"
fi

AUTH_DIR=""
if [ -n "$PUSH_SESSION_ID" ]; then
  # ② 在首次远程 Git 交互前消费 session。凭证响应直接写入 0600 临时文件，不进入 shell 变量、URL 或 argv。
  AUTH_DIR=$(mktemp -d)
  chmod 700 "$AUTH_DIR"
  revoke_git_credential() {
    if [ -s "${AUTH_DIR:-}/session-id" ]; then
      # DELETE is idempotent; suppress both its response body and curl output.
      if python3 -c 'import json,sys; print(json.dumps({"pushSessionId": open(sys.argv[1]).read()}))' "$AUTH_DIR/session-id" \
        | curl -fsS -X DELETE "$BASE/api/v1/projects/$PID/sync/push-session" \
            -H "Authorization: Bearer $TOKEN" \
            -H "Content-Type: application/json" \
            --data-binary @- >/dev/null 2>&1; then
        : >"$AUTH_DIR/session-id"
      fi
    fi
  }
  cleanup_git_auth() {
    revoke_git_credential || true
    if [ -n "${AUTH_DIR:-}" ]; then rm -rf -- "$AUTH_DIR"; fi
  }
  trap cleanup_git_auth EXIT
  trap 'exit 129' HUP
  trap 'exit 130' INT
  trap 'exit 143' TERM
  umask 077
  printf '%s' "$PUSH_SESSION_ID" >"$AUTH_DIR/session-id"
  chmod 600 "$AUTH_DIR/session-id"

  cat >"$AUTH_DIR/askpass.sh" <<'ASKPASS'
#!/bin/sh
case "$1" in
  *Username*) cat -- "$NEXUS_GIT_USERNAME_FILE" ;;
  *Password*) cat -- "$NEXUS_GIT_PASSWORD_FILE" ;;
  *) exit 1 ;;
esac
ASKPASS
  chmod 700 "$AUTH_DIR/askpass.sh"

  cat >"$AUTH_DIR/store-credential.py" <<'PYTHON'
import json
import pathlib
import sys

credential = json.load(sys.stdin)["data"]["gitCredential"]
pathlib.Path(sys.argv[1]).write_text(credential["username"], encoding="utf-8")
pathlib.Path(sys.argv[2]).write_text(credential["password"], encoding="utf-8")
PYTHON
  chmod 700 "$AUTH_DIR/store-credential.py"

  # session ID 从 0600 文件读取；交换响应只写入凭证文件，不打印响应。
  python3 -c 'import json,sys; print(json.dumps({"pushSessionId": open(sys.argv[1]).read()}))' "$AUTH_DIR/session-id" \
    | curl -fsS -X POST "$BASE/api/v1/projects/$PID/sync/push-session" \
        -H "Authorization: Bearer $TOKEN" \
        -H "Content-Type: application/json" \
        --data-binary @- \
    | python3 "$AUTH_DIR/store-credential.py" \
        "$AUTH_DIR/username" "$AUTH_DIR/password"
  unset PUSH_SESSION_ID
  chmod 600 "$AUTH_DIR/username" "$AUTH_DIR/password"
fi

git_with_repo_auth() {
  if [ -n "${AUTH_DIR:-}" ]; then
    GIT_ASKPASS="$AUTH_DIR/askpass.sh" \
    GIT_TERMINAL_PROMPT=0 \
    NEXUS_GIT_USERNAME_FILE="$AUTH_DIR/username" \
    NEXUS_GIT_PASSWORD_FILE="$AUTH_DIR/password" \
      git -c credential.helper= "$@"
  else
    # 项目没有存储 PAT：使用本机既有 Git credential helper / SSH 凭证。
    git "$@"
  fi
}

# ③ 同一个凭证上下文完成 fetch → 无损合并 → push → 再 fetch 验证。
if git_with_repo_auth ls-remote --exit-code origin refs/heads/main >/dev/null; then
  git_with_repo_auth fetch origin refs/heads/main:refs/remotes/origin/main
  git merge --no-edit refs/remotes/origin/main
else
  LS_REMOTE_STATUS=$?
  # exit 2 表示新建空仓尚无 main；认证/网络等其他错误必须 fail closed。
  if [ "$LS_REMOTE_STATUS" -ne 2 ]; then exit "$LS_REMOTE_STATUS"; fi
fi

git_with_repo_auth push origin HEAD:refs/heads/main
git_with_repo_auth fetch origin refs/heads/main:refs/remotes/origin/main

if [ -n "$(git status --porcelain)" ]; then
  echo "repository sync incomplete: working tree is not clean" >&2
  exit 1
fi
if [ "$(git rev-parse HEAD)" != "$(git rev-parse refs/remotes/origin/main)" ]; then
  echo "repository sync incomplete: HEAD differs from origin/main" >&2
  exit 1
fi

if [ -n "${AUTH_DIR:-}" ]; then
  cleanup_git_auth
  trap - EXIT HUP INT TERM
fi
```

> `.env*` / `credentials.json` 等敏感文件由仓库 `.gitignore` 规避（`git add -A` 遵从既有 `.gitignore`）。
> 若 `pushSessionId` 为 `null`（你绑定的是自有仓库且未存 PAT），同样执行 fetch → merge → push → fetch/校验，只是使用本机既有 Git credential helper / SSH 凭证。
> `/sync/push-session` 交换的是 GitLab `write_repository` project access token：它仅在下一个 UTC 日期午夜失效，正常 push 完成后由 `trap` 调用同一路径的 `DELETE` 立即撤销；撤销失败时最长只保留到该 UTC 午夜。session ID 只放在权限为 `0600` 的临时文件中，不打印交换/撤销响应，也不把 token 放入 URL、shell 变量或 argv。
> session 交换失败、过期、已消费，或因仓库/PAT 已变更而返回 `PROJECT_BINDING_CHANGED` 时，重新调用 `/sync` 获取新 session。临时目录由 `trap` 在成功、失败或中断时清理。

## 4. 本地 → 在线：先同步再切换（避免克隆空仓）

要把本地项目切到在线编码，在线节点会从 GitLab **clone** 代码。**必须先把代码推上 GitLab**，否则在线节点克隆到空仓。`/convert{target:"remote"}` 对无仓库项目直接返回 `422 GITLAB_REQUIRED`。

**顺序纪律：先 `/sync`（建仓 + 推码），再 `/convert`（切换）。**

```bash
# ① 先做一次本地同步（§3）：服务端建仓/绑定 + 本机 push → 仓库已含代码
#    （执行 §3 的 ① ②）

# ② 再切换到在线（服务端绑定并起在线节点 clone → flip 到 remote）
curl -X POST "$BASE/api/v1/projects/$PID/convert" \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d "{\"target\":\"remote\",\"gitlabUrl\":\"$GITLAB_URL\"}"
```

若你已在项目设置里配置好含代码的仓库，可跳过 §3 直接 `/convert`。

## 5. 转换完成后

- 在线→本地（`remote→local`）会**先提交代码到 main + 全量备份**再删除在线环境（PVC 不可逆）。
- 之后需要同步：在线项目用本 skill 的 `/sync`（拉取代码 + 记忆）；本地项目用本 skill 的 `/sync`（把本机代码推上 GitLab）。
- 转换完成不等于生产发布：local/remote 普通源码仍统一使用 `nexus deploy --source .`；仅明确发布非空 Task 时进入 Task Studio pipeline。
