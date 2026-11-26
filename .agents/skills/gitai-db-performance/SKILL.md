---
name: gitai-db-performance
description: "git-ai-enterprise 数据库查询性能红线与索引设计清单。写或修改任何 sqlx SQL 查询、新增/修改 migration、设计索引、排查页面加载慢或数据库过载时必读。Triggers: 新增 SQL、改查询、写 migration、加索引、查询慢、Seq Scan、ILIKE、text_pattern_ops、query performance、index design。辅助工具：`task lint:sql` 扫描反模式（advisory）。"
---

# Database Query Performance (MUST Follow)

> 所有新增或修改的数据库查询必须遵守以下性能原则。违反任何一条会导致页面加载缓慢或数据库过载。

**绝对禁止：**

- **NEVER 在 WHERE 条件中使用 OR 连接不同列** — OR 阻止索引优化器选择最佳路径，强制 Seq Scan 或 Bitmap Or。如果业务需要"用户的所有数据"，必须通过 `user_id` 单一字段 JOIN，不得使用 `user_id OR email OR distinct_id` 回退链
- **NEVER 在 WHERE 条件的列上使用函数** — `LOWER(email)`、`TRIM(col)`、`DATE(timestamp)` 等会阻止索引使用。如需不区分大小写匹配，在写入时标准化或创建函数索引
- **NEVER 使用 format! 将用户输入直接内插到 SQL 字符串中** — 既是 SQL 注入风险也是性能问题（无法使用 prepared statement 缓存）。必须使用 `$N` 参数化绑定
- **NEVER 使用前缀通配符 `LIKE '%value%'`/`ILIKE '%value%'` 做身份解析** — 这不走任何 B-tree 索引。身份关联必须通过外键 JOIN（如 `user_id`、`created_by`）
- **NEVER 编写"预查询 + OR 回退"模式** — 例如先查 `SELECT distinct_id WHERE email LIKE ...` 再用 `OR distinct_id = ANY(...)` 回退。这种模式每次请求执行 N+1 次全表扫描

**必须遵守：**

- **`metrics_events` 表的 per-user 查询必须使用 `user_id = $1`** — migration 126 已回填所有 event_id=1 行的 user_id。后续代码不得重新引入 email/distinct_id 回退。使用 `idx_me_user_event_commit` 部分索引
- **`cas_objects` 表的归属查询必须使用 `created_by = $user_id`** — migration 016 已回填 created_by。不得使用 `author LIKE '%email%'`
- **新增表必须为所有 WHERE 条件中频繁使用的列创建索引** — 特别是外键列（user_id、project_id 等）
- **LIKE 前缀查询必须搭配 `text_pattern_ops`** — btree 索引在非 C collation 下不支持 `LIKE 'prefix%'`，必须显式使用 `CREATE INDEX ... (col text_pattern_ops)`
- **分层路径查询（dept_full_path）使用 `= $1 OR LIKE $1 || '-%'` 模式** — 已有 `idx_users_dept_full_path_pattern` (text_pattern_ops) 覆盖

**搜索场景的豁免条件：**

- 全文搜索（知识库标题/内容、审计日志搜索）允许使用 `ILIKE '%keyword%'` + OR 多列，但 **必须** 有 `LIMIT` 分页且结果集已被其他索引条件（owner_id、project_id）预过滤

**索引设计检查清单（新增 migration 时）：**

1. 是否为每个新表的外键列创建了索引？
2. 部分索引 `WHERE condition` 是否与查询的 WHERE 匹配？
3. 复合索引列顺序是否按选择性从高到低排列？
4. `CREATE INDEX CONCURRENTLY` 用于生产环境大表（sqlx migrate 不支持，需手动先执行 + IF NOT EXISTS）
5. 前缀 LIKE 查询是否使用了 `text_pattern_ops`？

## 机械化辅助

- `task lint:sql`（`scripts/check-sql-antipatterns.sh`）扫描 `crates/server/src` 中的 format!-SQL、前缀通配 LIKE、WHERE 列函数三类反模式。**advisory 性质**：命中项需逐条人工判断是否落入豁免条件，不作为红门禁。
