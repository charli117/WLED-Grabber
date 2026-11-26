---
name: gitai-code-review
description: Evidence-driven code review and optional defect remediation for the git-ai repository. Use for 代码审查、审查本地改动、review GitLab MR、审查分支或最近 N 天提交、缺陷修复复核，以及 Rust CLI/server/shared、SQL migration、Askama admin UI、release/installer、bridge/mobile protocol changes that must follow AGENTS.md and docs/enterprise.
---

# Git AI Code Review

Review git-ai changes against the repository's actual architecture and operational constraints. Prefer a small number of high-confidence findings over speculative advice.

## Non-negotiable rules

- Review the target diff **and its affected call/data/state flows**, not unrelated history.
- Separate read-only review from modification. Default to review-only; fix only when the user explicitly requests remediation or completion.
- Preserve all pre-existing working-tree changes. Record them before doing anything else.
- Treat `docs/enterprise/` and current topic docs as current truth. Do not use `docs/archive/` unless the user explicitly requests historical audit or forensics.
- Never report a preference as a defect. Every finding must have a reachable trigger, concrete impact, and source evidence.
- Never claim a test, visual check, GitNexus check, or runtime flow passed unless it was executed and its output inspected.
- Use Taskfile commands, not direct `cargo build/test` commands.
- Do not add dependencies during remediation unless the user explicitly requests them.
- Never push. Local commits follow repository instructions and must stop before push.

## 1. Select the review mode

Choose exactly one primary scope:

| Mode | Trigger | Scope |
|---|---|---|
| `local` | No target supplied; uncommitted/staged review | Staged, unstaged, and relevant untracked files |
| `branch` | Branch/base/target supplied | `merge-base(base, target)..target` plus affected flows |
| `mr` | GitLab MR number or URL supplied | Current live MR HEAD, never a cached diff |
| `window` | “recent N days”, “last 60 days”, audit request | HEAD-reachable commits inside the exact RFC 3339 interval |

Use `scripts/collect_review_scope.py` for `local`, `branch`, and `window` baselines. Branch mode resolves the review target's configured remote (or the remote prefix of a remote-tracking target) through its symbolic HEAD, then `<remote>/main` or `<remote>/master`; if the target remote or default branch cannot be identified, it fails closed and requires `--base`. Pass `--target` when the review target is not the checked-out `HEAD`. Window mode pins the captured HEAD and compares merge commits with their first parent so the reported interval cannot drift or absorb pre-existing changes from the other parent. Capture its output in the review notes or `.omx/context/` when using a durable workflow.

For MR mode:

1. Resolve the MR's **current** source SHA with `glab` or the GitLab API.
2. Fetch that SHA and record it in the report.
3. Resolve the target SHA and merge-base.
4. Re-fetch if the SHA changes during review.
5. Do not post comments unless the user explicitly asks.

If a time window contains no commits, report the exact interval and retrieval command; do not widen the window.

## 2. Establish the evidence baseline

Record before reviewing:

- current branch, HEAD, default branch, merge-base, and target SHA/range;
- `REVIEW_END` and `REVIEW_START` for window mode, including timezone;
- commit list, changed-file list, diff stat, and working-tree baseline; local mode also records untracked file sizes, while window mode records commit-by-commit diff stats;
- applicable root or nested `AGENTS.md` files;
- user-provided intent, issue/MR description, acceptance criteria, and test plan;
- files already modified before the review began.

Read files in context, not only isolated hunks. Build this traceability chain for substantive changes:

`commit/diff → file → symbol → caller/callee → execution flow → state/data boundary → test → technical document`

For a Ralph run, multi-day/window audit, or review-plus-fix task, create durable artifacts before editing:

- `.omx/context/review-<scope>-<timestamp>.md` — scope, baseline, instructions, docs, changed paths, unknowns, and pre-existing changes;
- `.omx/plans/prd-<scope>-review.md` — success criteria and bounded remediation scope;
- `.omx/plans/test-spec-<scope>-review.md` — finding-to-test and regression matrix;
- `.omx/state/review-<scope>-findings.md` — stable finding ledger.

Do not modify code until the PRD and test spec exist when Ralph is active. Use only these finding transitions:

`detected → confirmed → test-added → fixed → verified`

or `rejected | duplicate | deferred-with-reason`.

## 3. Load project context progressively

Always read:

1. `AGENTS.md` and any narrower instructions.
2. `references/architecture-router.md`.
3. `references/review-checklist.md`.
4. `docs/enterprise/01-overview.md` and `docs/enterprise/07-constraints-roadmap.md` when architecture or compatibility is affected.

Then load only the enterprise documents and specialist skills matched by the changed paths. The router maps paths to documents, invariants, and verification.

Mandatory specialist routing:

- SQL or migration changes → `.claude/skills/gitai-db-performance/SKILL.md`
- Admin UI, templates, dialogs, tooltip, dark mode → `.claude/skills/gitai-design-system/SKILL.md`
- Metrics, rates, numeric display → `.claude/skills/gitai-metrics/SKILL.md`
- MR live-HEAD mechanics → `.claude/skills/gitai-mr-review/SKILL.md`
- Upstream/open-source merges → `docs/development/code-merge.md`

## 4. Map impact before judging defects

Use GitNexus for unfamiliar or substantive symbols:

1. `query` for the relevant execution flow.
2. `context` for callers, callees, and process participation.
3. `impact(direction="upstream")` for each symbol that may be changed.
4. Warn clearly before editing when risk is `HIGH` or `CRITICAL`.
5. Run `detect_changes()` after remediation and before commit.

Do not infer safety from a small diff. Pay special attention to cross-crate wire types, database-backed state, distributed locks, release channels, bridge/mobile protocols, and shared template helpers.

## 5. Execute read-only review passes

Complete all applicable passes before editing:

### Pass A — Correctness and state

Check boundary values, empty/null states, ordering, retries, timeouts, cancellation, partial failure, idempotency, transaction boundaries, resource cleanup, and restart/reconnect behavior.

### Pass B — Security and isolation

Check authentication extractors, RBAC/module permission checks, row/data scope, tenant/user isolation, token/key handling, PII/logging, SQL injection, XSS, CSRF/SSRF, path traversal, unsafe downloads, checksum/signature verification, and fail-open behavior.

### Pass C — Architecture and compatibility

Check crate boundaries, shared wire-type ownership, Axum handler/router conventions, sqlx/Askama patterns, runtime-setting ownership, dependency direction, backward/rolling compatibility, database migration immutability, and duplicated logic that bypasses existing helpers.

### Pass D — Performance and concurrency

Check SQL plan hazards, missing indexes, unbounded queries, N+1 operations, lock scope/order, Redis lease behavior, duplicate background work, reconnect storms, download stampedes, memory growth, and blocking work on async paths.

### Pass E — UI and product behavior

Check Helix token/component reuse, dark theme, responsive states, loading/empty/error/disabled/focus states, keyboard/ESC behavior, dialogs/tooltips, JS initialization idempotency, EN/ZH i18n, number formatting, and user-field tooltip integration.

### Pass F — Tests and documentation

Map each changed behavior to normal, boundary, error, permission, compatibility, and regression tests. Check required `docs/enterprise/`, schema, roadmap, index, deployment, or runbook synchronization.

Use `references/review-checklist.md` to close coverage gaps; do not use it as a source of invented findings.

## 6. Admit findings only with evidence

A finding is `confirmed` only when all fields are available:

- stable ID: `BE/CLI/SEC/ARCH/DB/UI/TEST/DOC-###`;
- severity and confidence;
- current `file:line` and target SHA/range;
- reachable trigger or reproduction path;
- root cause and violated invariant;
- concrete user, data, security, operational, or maintenance impact;
- minimal repair boundary;
- regression test and verification command;
- documentation effect and rollback approach.

Reject or downgrade findings that rely only on naming taste, hypothetical misuse outside supported inputs, unreachable code, stale snapshots, or already-enforced invariants.

Severity:

- `CRITICAL`: credential compromise, remote code execution, broad data exposure/loss, or production release integrity failure.
- `HIGH`: authorization bypass, tenant/data isolation failure, persistent corruption, widespread outage, or incompatible protocol/schema break.
- `MEDIUM`: reachable functional defect, bounded data inconsistency, significant performance regression, or broken documented flow.
- `LOW`: limited edge-case defect or maintainability issue with demonstrated future cost.

Present findings first, ordered by severity. If none are confirmed, say so and list residual test/coverage gaps.

## 7. Remediate only confirmed findings

When remediation is in scope:

1. Create a failing regression test or equivalent pre-fix proof.
2. Run GitNexus upstream impact analysis before editing any function, class, or method.
3. Apply the smallest behavior-preserving fix; reuse existing helpers and patterns.
4. Do not weaken tests, swallow errors, broaden catch/fallback behavior, or perform unrelated refactors.
5. Preserve API, wire, persistence, installer, and user-visible compatibility unless the requirement explicitly changes them.
6. Synchronize required technical docs in the same change.
7. Run a bounded cleanup pass only over changed files, then rerun tests.
8. Run `detect_changes()` and verify the affected symbols/flows match intent.

For multi-finding remediation, keep file ownership disjoint if parallel agents are explicitly authorized. Every delegated task must receive the exact diff/range, files, architecture docs, invariants, write scope, test commands, and output schema.

## 8. Verify with repository commands

Run the smallest relevant checks first, then the applicable repository gates:

```bash
task format:check
task lint
task test
```

Add as applicable:

```bash
task lint:sql       # SQL or migration changes; advisory findings need manual review
task test:e2e       # CLI/install/user-flow behavior
task build          # release/build-sensitive changes
task doc            # public Rust API or docs warnings
```

Use domain-specific scripts documented by the affected enterprise module for installers, packaging, bridge/mobile, or release flows. Read `Taskfile.yml` rather than guessing a command.

The full server test environment may require PostgreSQL, Redis, Rust `1.93.0`, and:

```bash
DATABASE_URL=postgresql://gitai:gitai_dev_password@localhost:5432/gitai
JWT_SECRET=dev-jwt-secret-change-in-production
REDIS_HOST=127.0.0.1
OTEL_SDK_DISABLED=true
```

If infrastructure is unavailable, report the exact skipped check, substitute evidence, and residual risk. Never mark it passed.

## 9. Report

Use `references/report-template.md` for durable audits or review-plus-fix tasks.

Final response order:

1. confirmed findings, highest severity first;
2. scope: mode, SHAs/range, commits/files/flows covered;
3. fixes made, if any;
4. verification commands and outcomes;
5. architecture state: `CLEAR`, `WATCH`, or `BLOCK`;
6. changed report/technical-document paths;
7. residual risks or “no known blocking issues”.

Keep summaries concise, but preserve the evidence needed to reproduce each conclusion.
