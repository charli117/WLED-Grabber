# Review Report Template

Use for durable audits and review-plus-fix tasks. Put major defect reports in the appropriate `docs/fixes/` topic file; do not create a dated report for trivial reviews.

## 1. Executive summary

- Mode: `local | branch | mr | window`
- Target: `<branch/MR/range>`
- Baseline SHA: `<sha>`
- Merge-base: `<sha>`
- Review interval: `<start> .. <end>` (window mode)
- Commits/files/flows covered: `<counts>`
- Result: `<confirmed findings by severity>`
- Architecture state: `CLEAR | WATCH | BLOCK`

## 2. Scope and evidence

| Item | Evidence |
|---|---|
| Commit/diff range | `<command and SHA>` |
| Working-tree baseline | `<git status summary>` |
| Project instructions | `<AGENTS paths>` |
| Enterprise modules | `<docs read>` |
| GitNexus flows/symbols | `<query/context/impact results>` |
| Tests/docs mapped | `<paths>` |

## 3. Coverage matrix

| Area | Status | Evidence/gap |
|---|---|---|
| Correctness/state | covered/N/A/gap | ... |
| Security/isolation | covered/N/A/gap | ... |
| Architecture/compatibility | covered/N/A/gap | ... |
| SQL/performance/concurrency | covered/N/A/gap | ... |
| UI/i18n/accessibility | covered/N/A/gap | ... |
| Tests/documentation | covered/N/A/gap | ... |

## 4. Finding

### `<ID>` — `<severity>` — `<title>`

- Confidence: `high | medium | low`
- Location: `<file:line>` at `<sha/range>`
- Related enterprise invariant: `<doc section>`
- Trigger/reproduction: `<reachable steps or test>`
- Root cause: `<why the code violates the invariant>`
- Impact: `<user/data/security/operations>`
- Minimal repair: `<bounded change>`
- Regression test: `<test path/name>`
- Verification: `<command>`
- Documentation impact: `<path or none with reason>`
- Rollback: `<safe reversal>`
- Status: `detected | confirmed | test-added | fixed | verified | rejected | duplicate | deferred-with-reason`

## 5. Fix and verification matrix

| Finding | Pre-fix evidence | Changed files | Post-fix evidence | Regression suite |
|---|---|---|---|---|
| `<ID>` | ... | ... | ... | ... |

## 6. Commands

| Command | Result | Notes |
|---|---|---|
| `task format:check` | pass/fail/not run | ... |
| `task lint` | pass/fail/not run | ... |
| `task test` | pass/fail/not run | ... |
| Domain-specific | pass/fail/not run | ... |
| GitNexus `detect_changes()` | expected/unexpected/not run | ... |

## 7. Files and docs

- Source/test files changed: ...
- Enterprise/schema/runbook/index files changed: ...
- Existing user changes preserved: ...

## 8. Residual risks

List each unexecuted check with reason, substitute evidence, risk level, and required follow-up. Never convert `not run` into `pass`.
