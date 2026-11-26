# Project Review Checklist

Use after the free-form review to verify coverage. Mark each item `covered`, `not applicable`, or `evidence gap`.

## Contents

- Correctness and state transitions
- Authentication, authorization, and data scope
- SQL, migrations, and persistence
- Async, Redis, and concurrency
- Shared wire/API compatibility
- CLI, installer, updater, and packaging
- Axum handlers and service boundaries
- Askama, Helix, i18n, and user fields
- Knowledge, LLM, telemetry, and evaluation
- Tests
- Documentation and operations

## Correctness and state transitions

- Are empty collections, absent settings, malformed persisted JSON, clock boundaries, and first-run states handled?
- Are enum/status transitions explicit and monotonic where required?
- Can retry, restart, reconnect, or duplicate delivery repeat a non-idempotent side effect?
- Are partial successes represented accurately, especially batch upload, metrics, release, and device commands?
- Is the fallback path semantically safe, or does it hide the primary failure?
- Are cancellation, timeout, channel closure, process death, and resource cleanup handled?
- Does error mapping preserve actionable server logs without leaking secrets to clients?

## Authentication, authorization, and data scope

- Does the endpoint use the correct extractor (`AuthUser`, `WebPanelUser`, `WebAdminUser`)?
- Is module permission checked for every panel route, including HTMX/fragment/export endpoints?
- Is row-level scope applied consistently to count, list, detail, export, tooltip, and mutation queries?
- Can a user substitute IDs, emails, repo URLs, device IDs, or paths to cross scope?
- Are API keys and refresh tokens hashed/stored/rotated as designed?
- Are logs, URLs, flash messages, templates, exports, and telemetry free of secrets and unnecessary PII?
- Are OAuth/CAS/SSO callback parameters bound to the initiating session and validated?

## SQL, migrations, and persistence

- Are all values bound with `$N` parameters?
- Are identity joins based on stable IDs rather than email/wildcard fallback chains?
- Do filters preserve index use; are sort/filter/pagination columns indexed together when needed?
- Are queries bounded and stable under pagination? Is ordering deterministic?
- Are counts and rows computed from equivalent filters and permission scope?
- Is multi-step mutation transactional? Are conflict/unique/FK failures handled?
- Does a new index match actual predicates and ordering without redundant write cost?
- Is an applied migration left untouched, with fixes added in the next numbered migration?
- Can old binaries run during rollout before/after the migration?
- Is `docs/development/database-schema.md` synchronized?

## Async, Redis, and concurrency

- Is blocking filesystem/process/CPU work kept off async executor hot paths?
- Can concurrent requests create duplicate jobs, releases, tokens, telemetry rows, or commands?
- Are lock keys scoped correctly and lock acquisition ordered consistently?
- Does Redis lease ownership prevent one worker from releasing another worker's lock?
- Are lease expiry/renewal and crash recovery safe?
- Are channels, queues, retry buffers, caches, and in-memory maps bounded?
- Are reconnect/backoff loops jittered and reset only on meaningful success?
- Does shutdown flush or intentionally discard queued state with evidence?

## Shared wire/API compatibility

- Is a CLI↔Server type defined once in `git-ai-shared`?
- Are new fields optional/defaulted where rolling compatibility requires it?
- Can unknown enum variants or newer protocol versions be rejected safely?
- Are batch limits identical on caller and server?
- Are metrics deltas, sparse indexes, timestamps, IDs, and units preserved end to end?
- Are HTTP status codes and JSON errors compatible with existing clients?
- Do bridge/mobile envelopes preserve request ID, sequence/version, ACK, heartbeat, and auth semantics?

## CLI, installer, updater, and packaging

- Do offline/server-unavailable paths preserve existing CLI work?
- Are filesystem writes atomic and permissions appropriate?
- Are shell and PowerShell variables safely quoted, including spaces and special characters?
- Is OS/architecture detection correct for macOS arm64/x86_64, Linux amd64, and Windows?
- Are checksum, ETag, cache key, signature, notarization, and artifact provenance checked at the right layer?
- Can parallel clients cause a download/build/publish stampede?
- Is version comparison semantic rather than lexical?
- Are forced-upgrade scope, rollout percentage, channel, and minimum version combined correctly?
- Does process replacement avoid respawn storms, orphan/zombie processes, and data loss?
- Can unsigned/local artifacts accidentally reach a publish path?

## Axum handlers and service boundaries

- Does the handler match the established API or panel signature?
- Is business logic reused from `services/` rather than copied into handlers?
- Is the route registered only in `create_router()`?
- Are status codes and `tracing::error!` mappings consistent?
- Are runtime-configurable values read from `server_settings` rather than a new env variable?
- Are request sizes, batch counts, URLs, filenames, and content types validated?
- Are SSRF-capable outbound URLs constrained as required by the feature?

## Askama, Helix, i18n, and user fields

- Does the page extend the correct layout and include standard template fields?
- Are existing partials/macros used before adding markup?
- Are list pages using shared `Pagination`?
- Are all visible strings in both EN and ZH `define_i18n!` entries?
- Are HTML/JS/URL contexts escaped correctly? Is user-generated Markdown sanitized?
- Are native `alert/confirm/prompt` avoided in favor of project dialogs?
- Is page initialization idempotent across HTMX navigation and guarded for missing elements?
- Are ESC, focus trap/restore, keyboard activation, and reduced-motion/accessibility states handled?
- Does dark mode use Helix tokens rather than hard-coded colors?
- Are changed user fields rendered with `user_cell.html` and `user_tooltip.rs` rather than plaintext PII?
- Are large numbers formatted and metric labels/precision consistent?

## Knowledge, LLM, telemetry, and evaluation

- Is knowledge visibility/scope preserved across list, detail, search, favorite, import, and export?
- Are project knowledge, conversation experience, and work notes kept distinct?
- Are LLM jobs deduplicated/idempotent and their state transitions observable?
- Are prompt/model/token/cost/duration fields attributed to the correct request and timezone?
- Are retries prevented from double-counting usage or writing duplicate derived records?
- Are provider secrets and prompts/responses excluded from inappropriate logs/UI?
- Are trivial commits excluded consistently in both single and batch quality-assessment paths?
- Are scoring dimensions, weights, sentinel values, and explanations rendered consistently?

## Tests

For each confirmed finding, require at least one pre-fix proof and one post-fix assertion.

- Normal case
- Empty/zero/first-run boundary
- Malformed or stale state
- Permission denial and cross-scope access
- Retry/duplicate/concurrent execution
- Old/new protocol or schema compatibility
- External service timeout/unavailability
- Installer path/OS/architecture variants when relevant
- UI loading/empty/error/disabled/focus/dark/mobile states when relevant

Reject tests that only assert implementation details, weaken an existing assertion, or bypass the failing path with an unrealistic mock.

## Documentation and operations

- Does the nearest enterprise module still describe the actual call chain, state flow, defaults, and constraints?
- Does a schema change update the schema reference and relationships?
- Does a release/install change update the runbook and rollback procedure?
- Does a completed capability remove stale `planned`/`NEW` markers in current docs?
- Are residual risks explicit rather than silently omitted?
