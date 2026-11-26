# ccloud team 命令参考

## 查询

```bash
ccloud-cli team list [--keyword <keyword>]
ccloud-cli team ldap
```

team list 的候选正文展示 `psdcloudId/teamId/teamName/teamDesc`。ldap 用于取得 `orgNameFullPath/ldapRId`。

不要硬编码或猜测 psdcloudId。metadata/help 中的数字 ID 仅为示例，不是默认值；例如 `50/101/201` 都不得直接照抄。创建、更新和删除都优先使用 team list 或后续 project list 返回的 psdcloudId；没有可用来源时让用户或平台负责人确认。

## 创建

```bash
ccloud-cli team create --yes \
  --psdcloud-id <psdcloudId> \
  --team-name <name> \
  --team-desc <desc> \
  --org-name-full-path <path> \
  --ldap-rid <rid>
```

先用 team list 查重、team ldap 选择组织；执行前展示目标鲸云、团队名和 LDAP 组织。

创建响应返回团队摘要；保存其中的 `psdcloudId/teamId`，它们是 project list/create 等后续操作的目标 ID。

## 更新

```bash
ccloud-cli team update --yes \
  --psdcloud-id <psdcloudId> \
  --team-id <teamId> \
  [--team-name <name>] \
  [--team-desc <desc>] \
  [--org-name-full-path <path>] \
  [--ldap-rid <rid>]
```

先 list 获取当前值，展示差异；省略字段保持不变。

更新响应仍返回 `psdcloudId/teamId/teamName/teamDesc/orgNameFullPath/ldapRId`，用于核对实际值；后续继续使用同一 `psdcloudId/teamId`。

## 删除

```bash
ccloud-cli team delete --yes --psdcloud-id <psdcloudId> --team-id <teamId>
```

删除前重新 list，展示 psdcloudId、teamId、团队名及潜在项目归属，并取得单独确认。

删除成功没有可衔接的返回 ID；需要确认时重新 team list，不复用旧快照。
