# Architecture Router

Use this map after collecting changed paths. Read the matched current documents; do not preload every enterprise document.

## Core route map

| Changed area | Load first | Key invariants and review focus |
|---|---|---|
| `Cargo.toml`, `crates/shared/**`, shared types used by CLI/server | `docs/enterprise/02-workspace-shared-cli.md`, `07-constraints-roadmap.md` | Wire types live in `git-ai-shared`; preserve serde shape/defaults; keep shared dependencies minimal; verify CLI/server rolling compatibility |
| `crates/cli/src/api/**`, auth, metrics, attribution | `02-workspace-shared-cli.md`, `04-api-flows.md`, relevant metric/auth module | Re-export compatibility, offline behavior, auth/token lifecycle, batch limits, sparse metric semantics, CAS integrity |
| `crates/cli/src/bridge/**`, `bridge_*`, WS client/server | `17-remote-dev-assistant.md`, `24-hapi-comparison-and-unified-protocol.md`, `24-mobile-communication-optimization.md` | Envelope/version compatibility, ACK/heartbeat, reconnect backoff, dedupe/order, offline queue, command authorization |
| CLI upgrade/restart/release/install paths | `09-version-restart.md`, `25-forced-upgrade.md`, `26-mdm-client-packaging.md` | Version ordering, rollout scope, ETag/checksum, stampede control, process replacement, silent Windows flow, macOS signing/notarization fail-closed |
| `crates/server/src/**` general | `03-server-database.md`, `04-api-flows.md` | Axum 0.8, sqlx raw SQL, Askama, AppState/service boundaries, explicit error logging, no alternate router/framework |
| JSON API handlers/routes | `04-api-flows.md`, `05-auth-admin.md` | `AuthUser`, shared request/response types, route registration only in `create_router()`, input/batch validation, response compatibility |
| Admin/panel handlers | `05-auth-admin.md` | `WebPanelUser`/`WebAdminUser`, `can_access_module`, row-level data scope, flash query parameters, standard template fields |
| `role_permissions`, admin nav/modules | `05-auth-admin.md`, `22-team-management.md` when data scope is involved | Permission constants, initialization JSON/server settings, nav visibility, submodule list, docs permission matrix all synchronized |
| SQL in Rust or migrations | `03-server-database.md`, `docs/development/database-schema.md`, `.claude/skills/gitai-db-performance/SKILL.md` | Parameter binding, no cross-column OR/function-on-filter/prefix wildcard identity lookup, index support, bounded queries, migration checksum immutability |
| `crates/server/migrations/**` | `03-server-database.md`, `06-deployment-security.md`, `docs/development/database-schema.md` | Never rewrite applied migrations; use next 3-digit migration; backward-compatible rollout; schema doc and entity relationships synchronized |
| `server_settings` or runtime configuration | `10-system-config.md`, relevant domain doc | Runtime-configurable behavior belongs in DB JSON settings, not new environment variables; defaults/validation/cache invalidation remain aligned |
| Templates/admin static JS/Helix CSS | `05-auth-admin.md`, `.claude/skills/gitai-design-system/SKILL.md`, frontend initialization/dialog docs | Extend layout, standard fields, existing partials/macros, only `helix.css` CSS exception, dark theme, ESC stack, no native alert/confirm/prompt |
| User columns/cards/tooltips | `27-user-field-integration.md` | Reuse `user_cell.html` and `user_tooltip.rs`; show name in cell; protect/escape tooltip data; reuse i18n labels; add integration tests |
| Metrics, adoption/acceptance, large values | `15-metrics-denoising.md`, `16-llm-usage-telemetry.md`, `.claude/skills/gitai-metrics/SKILL.md` | Reuse acceptance formula, correct delta/baseline semantics, stable naming/precision, `fmt-num`/`fmt_num_compact`, pricing/timezone consistency |
| Knowledge pipeline/spaces/notes | `08-knowledge-pipeline.md`, `12-knowledge-spaces.md`, `13-knowledge-notes-extension.md`, `14-conversation-experience.md` as matched | Three knowledge forms remain distinct, scope/visibility and source metadata preserved, LLM tasks idempotent, imported content sanitized |
| LLM settings/tasks/monitoring | `10-system-config.md`, `16-llm-usage-telemetry.md`, `21-llm-task-monitoring.md` | Provider abstraction, Redis scheduling/locks, retry/state transitions, usage accounting, no secret leakage |
| Remote assistant/mobile/iOS | `17-remote-dev-assistant.md`, `18-mobile-knowledge-space.md`, `23-ios-development-authorization.md`, both `24-*` docs | Device/user authorization, message versioning, background lifecycle, reconnect, push privacy, platform-specific permission boundaries |
| Copilot/user insight/quality scoring | `19-gitai-copilot.md`, `19-user-insights.md`, `19-user-evaluation-methodology-final.md`, `20-code-quality-assessment.md` | Prompt/data provenance, score semantics, trivial-commit exclusion, permission scope, explanation safety, LLM failure states |
| Team/department aggregation | `22-team-management.md` | `dept_full_path` hierarchy, row-level scope, filters/export parity, normalization and aggregation correctness |
| Device telemetry/observability | `28-device-client-observability.md` | Shared wire protocol, rolling upgrade, bounded retention, dedupe/idempotency, PII minimization, process identification, raw vs aggregate consistency |
| Docker/Helm/deploy/security | `06-deployment-security.md`, relevant runbooks | Secrets not in config/logs, migration ordering, TLS/CORS/RBAC, health/readiness, rollback, image/toolchain compatibility |
| Build/release/package scripts | `09-version-restart.md`, `25-forced-upgrade.md`, `26-mdm-client-packaging.md`, `docs/ops/build/release-deployment-runbook.md` | Quoting/path safety, architecture detection, artifact hashes, publish guards, unsigned artifacts never promoted, platform matrix tests |
| Upstream merge/adaptation | `docs/development/code-merge.md` | Preserve attribution, conflict rationale, upstream/local behavior mapping, authorship requirements, focused regression coverage |

## Cross-cutting invariants

### Workspace and wire compatibility

- `crates/shared` owns CLI↔Server wire types; do not duplicate them.
- Adding/removing serialized fields requires compatibility analysis for old CLI/new server and new CLI/old server.
- Check defaults, optionality, enum unknown-value behavior, version fields, batch limits, and sparse-array meaning.

### Handler and permission shape

- JSON handlers use `State + AuthUser + Json` and typed shared responses.
- Panel handlers use `WebPanelUser` or `WebAdminUser`; do not reimplement authentication.
- Every panel page checks module permission and returns `FORBIDDEN` on denial.
- Register routes only in `api/routes.rs::create_router()`.

### Database and distributed state

- Use sqlx parameters; never interpolate user input into SQL.
- Review transactions across read-modify-write paths, uniqueness assumptions, conflict handling, and retry safety.
- Redis is required for LLM scheduling/distributed locks. Check lease expiry, ownership, renewal, release, and duplicate execution.
- Database migrations are immutable after shared application.

### Templates and frontend

- Pages extend `layout.html`; public share pages use `share_layout.html`.
- Template structs keep the standard translation/user/nav/flash fields.
- Reuse partials and `Pagination`; reuse the rich user-cell macro for changed user fields.
- User-visible strings must exist in EN and ZH through `define_i18n!`.
- Do not add another CSS file or replace Helix token/dark-theme mappings with ad hoc Tailwind utilities.

### Release and operational safety

- Download/update/publish paths need checksum, signature/notarization where required, atomic replacement, rollback, and concurrency/stampede analysis.
- Publishing paths fail closed; local unsigned debug outputs must not be promotable.
- Installer changes need shell/PowerShell quoting, path-with-spaces, architecture, privilege, idempotency, and uninstall/upgrade testing.

## Documentation synchronization

| Change | Required synchronization |
|---|---|
| API/schema/CLI-server contract | Corresponding `docs/enterprise/*.md` |
| Migration | `docs/development/database-schema.md` |
| Capability status change | `docs/enterprise/07-constraints-roadmap.md` |
| New document | `docs/index.md` |
| Admin module/submodule | `docs/enterprise/05-auth-admin.md` permission/page matrix plus permission initialization/code |
| Deployment/release behavior | Relevant `docs/ops/`, `docs/deployment/`, or enterprise release module |

Do not update overview/roadmap documents for ordinary wording or layout-only changes.
