---
description: Code review — local uncommitted changes or GitLab MR (pass MR number/URL for MR mode)
argument-hint: "mr-number | mr-url | blank for local review"
---

# Code Review

> Adapted from PRPs-agentic-eng by Wirasm. Adjusted for InsForge-Nexus internal GitLab workflow.

**Input**: $ARGUMENTS

---

## Mode Selection

If `$ARGUMENTS` contains a MR number, MR URL, or `--mr`:
→ Jump to **MR Review Mode** below.

Otherwise:
→ Use **Local Review Mode**.

---

## Local Review Mode

Comprehensive security and quality review of uncommitted changes.

### Phase 1 — GATHER

```bash
git diff --name-only HEAD
```

If no changed files, stop: "Nothing to review."

### Phase 2 — REVIEW

Read each changed file in full. Check for:

**Security Issues (CRITICAL):**

- Hardcoded credentials, API keys, tokens
- SQL injection vulnerabilities
- XSS vulnerabilities
- Missing input validation
- Insecure dependencies
- Path traversal risks

**Code Quality (HIGH):**

- Functions > 50 lines
- Files > 800 lines
- Nesting depth > 4 levels
- Missing error handling
- console.log statements
- TODO/FIXME comments
- Missing JSDoc for public APIs

**Best Practices (MEDIUM):**

- Mutation patterns (use immutable instead)
- Emoji usage in code/comments
- Missing tests for new code
- Accessibility issues (a11y)

### Phase 3 — REPORT

Generate report with:

- Severity: CRITICAL, HIGH, MEDIUM, LOW
- File location and line numbers
- Issue description
- Suggested fix

Block commit if CRITICAL or HIGH issues found.
Never approve code with security vulnerabilities.

---

## MR Review Mode

Comprehensive GitLab Merge Request review — fetches diff, reads full files, runs validation, posts review notes.

**GitLab Instance**: `https://gitlab.gz.cvte.cn` (enterprise internal)
**Repo Config**: Each project's GitLab repo URL is stored in `projects.gitlabUrl` (see `/projects/*/settings`).

### Phase 1 — FETCH

Parse input to determine MR:

| Input                                           | Action                                                       |
| ----------------------------------------------- | ------------------------------------------------------------ |
| Number (e.g. `42`)                              | Use as MR IID                                                |
| URL (`gitlab.gz.cvte.cn/.../merge_requests/42`) | Extract project path + MR IID                                |
| Branch name                                     | Find MR via GitLab API `state=opened&source_branch=<branch>` |

Determine the GitLab project path from:

1. The MR URL (if provided)
2. The `git remote -v` origin URL
3. The project's `gitlabUrl` field in DB

```bash
# Extract project path from git remote
GITLAB_PROJECT=$(git remote get-url origin | sed -E 's|https?://gitlab\.gz\.cvte\.cn/||;s|\.git$||')

# Fetch MR metadata via GitLab API
curl -s --header "PRIVATE-TOKEN: $GITLAB_TOKEN" \
  "https://gitlab.gz.cvte.cn/api/v4/projects/$(echo $GITLAB_PROJECT | sed 's|/|%2F|g')/merge_requests/<IID>"

# Fetch MR diff (changes)
curl -s --header "PRIVATE-TOKEN: $GITLAB_TOKEN" \
  "https://gitlab.gz.cvte.cn/api/v4/projects/$(echo $GITLAB_PROJECT | sed 's|/|%2F|g')/merge_requests/<IID>/changes"
```

If `GITLAB_TOKEN` is not set, fall back to local `git diff <target-branch>...HEAD` review mode. Warn user about limited review scope.

If MR not found, stop with error. Store MR metadata for later phases.

### Phase 2 — CONTEXT

Build review context:

1. **Project rules** — Read `CLAUDE.md`, `.claude/docs/`, and any contributing guidelines
2. **Planning artifacts** — Check `.claude/prds/`, `.claude/plans/`, `.claude/reviews/`, and `docs/technical/` for context related to this MR
3. **MR intent** — Parse MR description for goals, linked issues, test plans
4. **Changed files** — List all modified files and categorize by type (source, test, config, docs)

### Phase 3 — REVIEW

Read each changed file **in full** (not just the diff hunks — you need surrounding context).

For MR reviews, fetch the full file contents at the MR source branch:

```bash
# Get file at source branch
curl -s --header "PRIVATE-TOKEN: $GITLAB_TOKEN" \
  "https://gitlab.gz.cvte.cn/api/v4/projects/$(echo $GITLAB_PROJECT | sed 's|/|%2F|g')/repository/files/$(echo $FILE_PATH | sed 's|/|%2F|g')/raw?ref=<source_branch>"
```

If no API access, use local git:

```bash
git fetch origin <source_branch>
git show origin/<source_branch>:<file_path>
```

Apply the review checklist across 7 categories:

| Category               | What to Check                                                                 |
| ---------------------- | ----------------------------------------------------------------------------- |
| **Correctness**        | Logic errors, off-by-ones, null handling, edge cases, race conditions         |
| **Type Safety**        | Type mismatches, unsafe casts, `any` usage, missing generics                  |
| **Pattern Compliance** | Matches project conventions (naming, file structure, error handling, imports) |
| **Security**           | Injection, auth gaps, secret exposure, SSRF, path traversal, XSS              |
| **Performance**        | N+1 queries, missing indexes, unbounded loops, memory leaks, large payloads   |
| **Completeness**       | Missing tests, missing error handling, incomplete migrations, missing docs    |
| **Maintainability**    | Dead code, magic numbers, deep nesting, unclear naming, missing types         |

Assign severity to each finding:

| Severity     | Meaning                                     | Action                  |
| ------------ | ------------------------------------------- | ----------------------- |
| **CRITICAL** | Security vulnerability or data loss risk    | Must fix before merge   |
| **HIGH**     | Bug or logic error likely to cause issues   | Should fix before merge |
| **MEDIUM**   | Code quality issue or missing best practice | Fix recommended         |
| **LOW**      | Style nit or minor suggestion               | Optional                |

### Phase 4 — VALIDATE

Run available validation commands:

Detect the project type from config files (`package.json`, `Cargo.toml`, `go.mod`, `pyproject.toml`, etc.), then run the appropriate commands:

**Node.js / TypeScript** (has `package.json`):

```bash
npm run typecheck 2>/dev/null || npx tsc --noEmit 2>/dev/null  # Type check
npm run lint                                                    # Lint
npm test                                                        # Tests
npm run build                                                   # Build
```

**Rust** (has `Cargo.toml`):

```bash
cargo clippy -- -D warnings  # Lint
cargo test                   # Tests
cargo build                  # Build
```

**Go** (has `go.mod`):

```bash
go vet ./...    # Lint
go test ./...   # Tests
go build ./...  # Build
```

**Python** (has `pyproject.toml` / `setup.py`):

```bash
pytest  # Tests
```

Run only the commands that apply to the detected project type. Record pass/fail for each.

### Phase 5 — DECIDE

Form recommendation based on findings:

| Condition                                    | Decision                          |
| -------------------------------------------- | --------------------------------- |
| Zero CRITICAL/HIGH issues, validation passes | **APPROVE**                       |
| Only MEDIUM/LOW issues, validation passes    | **APPROVE** with comments         |
| Any HIGH issues or validation failures       | **REQUEST CHANGES**               |
| Any CRITICAL issues                          | **BLOCK** — must fix before merge |

Special cases:

- Draft/WIP MR → Always use **COMMENT** (not approve/block)
- Only docs/config changes → Lighter review, focus on correctness
- Explicit `--approve` or `--request-changes` flag → Override decision (but still report all findings)

### Phase 6 — REPORT

Create review artifact at `.claude/reviews/mr-<IID>-review.md`:

```markdown
# MR Review: !<IID> — <TITLE>

**Reviewed**: <date>
**Author**: <author>
**Branch**: <source> → <target>
**Decision**: APPROVE | REQUEST CHANGES | BLOCK
**GitLab**: https://gitlab.gz.cvte.cn/<project-path>/-/merge_requests/<IID>

## Summary

<1-2 sentence overall assessment>

## Findings

### CRITICAL

<findings or "None">

### HIGH

<findings or "None">

### MEDIUM

<findings or "None">

### LOW

<findings or "None">

## Validation Results

| Check      | Result                |
| ---------- | --------------------- |
| Type check | Pass / Fail / Skipped |
| Lint       | Pass / Fail / Skipped |
| Tests      | Pass / Fail / Skipped |
| Build      | Pass / Fail / Skipped |

## Files Reviewed

<list of files with change type: Added/Modified/Deleted>
```

### Phase 7 — PUBLISH

Post the review to GitLab via API:

```bash
ENCODED_PROJECT=$(echo $GITLAB_PROJECT | sed 's|/|%2F|g')

# Post a general note (comment) on the MR
curl -s --request POST --header "PRIVATE-TOKEN: $GITLAB_TOKEN" \
  --header "Content-Type: application/json" \
  --data '{"body": "<review summary in markdown>"}' \
  "https://gitlab.gz.cvte.cn/api/v4/projects/$ENCODED_PROJECT/merge_requests/<IID>/notes"

# Post inline discussion on specific diff lines
curl -s --request POST --header "PRIVATE-TOKEN: $GITLAB_TOKEN" \
  --header "Content-Type: application/json" \
  --data '{
    "body": "<comment>",
    "position": {
      "base_sha": "<diff_refs.base_sha>",
      "head_sha": "<diff_refs.head_sha>",
      "start_sha": "<diff_refs.start_sha>",
      "position_type": "text",
      "new_path": "<file_path>",
      "new_line": <line_number>
    }
  }' \
  "https://gitlab.gz.cvte.cn/api/v4/projects/$ENCODED_PROJECT/merge_requests/<IID>/discussions"

# Approve the MR (if decision is APPROVE)
curl -s --request POST --header "PRIVATE-TOKEN: $GITLAB_TOKEN" \
  "https://gitlab.gz.cvte.cn/api/v4/projects/$ENCODED_PROJECT/merge_requests/<IID>/approve"
```

If `GITLAB_TOKEN` is not available, skip publishing and note in output that review was local-only.

### Phase 8 — OUTPUT

Report to user:

```
MR !<IID>: <TITLE>
Decision: <APPROVE|REQUEST_CHANGES|BLOCK>

Issues: <critical_count> critical, <high_count> high, <medium_count> medium, <low_count> low
Validation: <pass_count>/<total_count> checks passed

Artifacts:
  Review: .claude/reviews/mr-<IID>-review.md
  GitLab: https://gitlab.gz.cvte.cn/<project-path>/-/merge_requests/<IID>

Next steps:
  - <contextual suggestions based on decision>
```

---

## Edge Cases

- **No `GITLAB_TOKEN`**: Fall back to local-only review (read the diff via git, skip GitLab API calls). Warn user.
- **Diverged branches**: Suggest `git fetch origin && git rebase origin/<target>` before review.
- **Large MRs (>50 files)**: Warn about review scope. Focus on source changes first, then tests, then config/docs.
- **Private token permissions**: GitLab API requires `api` scope token. If 403, instruct user to check token permissions.
