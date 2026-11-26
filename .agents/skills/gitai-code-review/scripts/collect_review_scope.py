#!/usr/bin/env python3
"""Collect a deterministic, read-only git-ai code-review baseline."""

from __future__ import annotations

import argparse
import json
import os
import subprocess
import sys
from datetime import datetime, timedelta
from pathlib import Path


COMMIT_BATCH_SIZE = 128


def git(*args: str, check: bool = True, cwd: Path | None = None) -> str:
    proc = subprocess.run(
        ["git", *args],
        cwd=cwd,
        text=True,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        check=False,
    )
    if check and proc.returncode != 0:
        raise RuntimeError(f"git {' '.join(args)} failed: {proc.stderr.strip()}")
    return proc.stdout.rstrip()


def git_bytes(*args: str, check: bool = True, cwd: Path | None = None) -> bytes:
    proc = subprocess.run(
        ["git", *args],
        cwd=cwd,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        check=False,
    )
    if check and proc.returncode != 0:
        stderr = proc.stderr.decode("utf-8", errors="replace").strip()
        raise RuntimeError(f"git {' '.join(args)} failed: {stderr}")
    return proc.stdout.rstrip(b"\n")


def is_commit(ref: str) -> bool:
    return bool(git("rev-parse", "--verify", "--quiet", f"{ref}^{{commit}}", check=False))


def remote_default_branch(remote: str) -> str | None:
    symbolic = git(
        "symbolic-ref",
        "--quiet",
        "--short",
        f"refs/remotes/{remote}/HEAD",
        check=False,
    )
    if symbolic and is_commit(symbolic):
        return symbolic
    for candidate in (f"{remote}/main", f"{remote}/master"):
        if is_commit(candidate):
            return candidate
    return None


def resolve_default_branch(target: str | None = None) -> str | None:
    explicit_target = bool(target and target != "HEAD")
    branch = ""
    remote = ""
    if explicit_target:
        symbolic_target = git(
            "rev-parse", "--symbolic-full-name", target, check=False
        )
        if symbolic_target.startswith("refs/heads/"):
            branch = symbolic_target.removeprefix("refs/heads/")
        elif symbolic_target.startswith("refs/remotes/"):
            remote_path = symbolic_target.removeprefix("refs/remotes/")
            remote = remote_path.split("/", 1)[0]
        else:
            return None
    else:
        branch = git("branch", "--show-current")

    if branch:
        remote = git("config", "--get", f"branch.{branch}.remote", check=False)
        if explicit_target and not remote:
            return None
    if remote:
        if remote == ".":
            return None
        return remote_default_branch(remote)

    symbolic = git("symbolic-ref", "--quiet", "--short", "refs/remotes/origin/HEAD", check=False)
    if symbolic and is_commit(symbolic):
        return symbolic
    for candidate in ("origin/main", "origin/master", "main", "master"):
        if is_commit(candidate):
            return candidate
    return None


def untracked_file_sizes(root: Path) -> str:
    paths = git_bytes(
        "ls-files", "--others", "--exclude-standard", "-z", cwd=root
    ).split(b"\0")
    lines = []
    for raw_path in filter(None, paths):
        relative_path = os.fsdecode(raw_path)
        try:
            size = (root / relative_path).lstat().st_size
        except OSError as exc:
            lines.append(f"{json.dumps(relative_path)}\t(unavailable: {exc})")
        else:
            lines.append(f"{json.dumps(relative_path)}\t{size} bytes")
    return "\n".join(lines)


def section(title: str, body: str) -> None:
    print(f"\n## {title}\n")
    print("```text")
    print(body or "(none)")
    print("```")


def commit_log(revision: str) -> str:
    return git(
        "log",
        revision,
        "--date=iso-strict",
        "--format=%H%x09%an%x09%cd%x09%s",
    )


def git_date_timestamp(option: str, value: str) -> int:
    resolved = git("rev-parse", f"--{option}={value}")
    try:
        return int(resolved.rsplit("=", 1)[1])
    except (IndexError, ValueError) as exc:
        raise RuntimeError(f"unable to resolve git date {value!r}: {resolved}") from exc


def window_commit_ids(revision: str, since: str, until: str) -> list[str]:
    lower_bound = git_date_timestamp("since", since)
    upper_bound = git_date_timestamp("until", until)
    commits = []
    for line in git("rev-list", "--timestamp", revision).splitlines():
        timestamp_text, commit = line.split(maxsplit=1)
        timestamp = int(timestamp_text)
        if lower_bound <= timestamp <= upper_bound:
            commits.append(commit)
    return commits


def batched_commit_output(commits: list[str], *args: str) -> str:
    outputs = []
    for start in range(0, len(commits), COMMIT_BATCH_SIZE):
        batch = commits[start : start + COMMIT_BATCH_SIZE]
        output = git("show", *args, *batch)
        if output:
            outputs.append(output)
    return "\n".join(outputs)


def formatted_commit_list(commits: list[str]) -> str:
    return batched_commit_output(
        commits,
        "--no-patch",
        "--date=iso-strict",
        "--format=%H%x09%an%x09%cd%x09%s",
    )


def window_diff_output(commits: list[str], *args: str) -> str:
    return batched_commit_output(
        commits, "--diff-merges=first-parent", "--find-renames", *args
    )


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("mode", choices=("local", "branch", "window"))
    parser.add_argument(
        "--base",
        help=(
            "Base ref for branch mode; defaults to the review target's remote HEAD, "
            "main, or master and fails closed when that remote cannot identify a "
            "default; without a configured remote, tries origin/HEAD, origin/main, "
            "origin/master, main, or master"
        ),
    )
    parser.add_argument(
        "--target",
        help="Target ref for branch mode; defaults to HEAD without requiring checkout",
    )
    parser.add_argument(
        "--days",
        type=int,
        default=60,
        help="Exact lookback days for window mode (default: 60)",
    )
    args = parser.parse_args()

    if args.mode == "window" and args.days <= 0:
        parser.error("--days must be positive")
    if args.mode != "branch" and (args.base or args.target):
        parser.error("--base and --target are only valid in branch mode")

    try:
        root = Path(git("rev-parse", "--show-toplevel"))
        branch = git("branch", "--show-current") or "(detached HEAD)"
        head = git("rev-parse", "HEAD")
        target = (args.target or "HEAD") if args.mode == "branch" else None
        if target is None:
            target_sha = None
        elif target == "HEAD":
            target_sha = head
        else:
            target_sha = git("rev-parse", "--verify", f"{target}^{{commit}}")
        default_branch = resolve_default_branch(
            args.target if args.mode == "branch" else None
        )
        working_tree_status = git("status", "--short", "--untracked-files=all")
        now = datetime.now().astimezone()

        print("# git-ai Review Scope")
        print(f"\n- Mode: `{args.mode}`")
        print(f"- Repository: `{root}`")
        print(f"- Branch: `{branch}`")
        print(f"- HEAD: `{head}`")
        print(f"- Default branch: `{default_branch or '(unresolved)'}`")
        print(f"- Captured at: `{now.isoformat(timespec='seconds')}`")

        if args.mode == "local":
            section("Working tree", working_tree_status)
            section("Staged diff stat", git("diff", "--cached", "--stat"))
            section("Unstaged diff stat", git("diff", "--stat"))
            section("Changed paths", git("status", "--short", "--untracked-files=all"))
            section("Untracked file sizes", untracked_file_sizes(root))
            return 0

        if args.mode == "branch":
            base = args.base or default_branch
            if not base:
                raise RuntimeError(
                    "unable to resolve default branch; pass --base explicitly"
                )
            if target is None or target_sha is None:
                raise RuntimeError("branch mode target was not captured")
            base_sha = git("rev-parse", "--verify", f"{base}^{{commit}}")
            merge_base = git("merge-base", base_sha, target_sha)
            print(f"- Base: `{base}`")
            print(f"- Base SHA: `{base_sha}`")
            print(f"- Target: `{target}`")
            print(f"- Target SHA: `{target_sha}`")
            print(f"- Merge-base: `{merge_base}`")
            section("Commits", commit_log(f"{merge_base}..{target_sha}"))
            section("Diff stat", git("diff", "--stat", f"{merge_base}...{target_sha}"))
            section(
                "Changed paths",
                git("diff", "--name-status", f"{merge_base}...{target_sha}"),
            )
            section("Pre-existing working tree", working_tree_status)
            return 0

        start = now - timedelta(days=args.days)
        start_iso = start.isoformat(timespec="seconds")
        end_iso = now.isoformat(timespec="seconds")
        print(f"- REVIEW_START: `{start_iso}`")
        print(f"- REVIEW_END: `{end_iso}`")
        print(f"- Exact lookback: `{args.days}` days")
        window_commits = window_commit_ids(head, start_iso, end_iso)
        section("Commits", formatted_commit_list(window_commits))
        section(
            "Diff stats across window",
            window_diff_output(window_commits, "--stat", "--format=commit %H"),
        )
        changed = window_diff_output(window_commits, "--name-status", "--format=")
        statuses_by_path: dict[str, set[str]] = {}
        for line in changed.splitlines():
            parts = line.split("\t")
            if len(parts) < 2:
                continue
            change_status = parts[0]
            paths = parts[1:3] if change_status[:1] in {"R", "C"} else parts[1:2]
            for path in paths:
                statuses_by_path.setdefault(path, set()).add(change_status)
        unique_lines = [
            f"{','.join(sorted(statuses_by_path[path]))}\t{path}"
            for path in sorted(statuses_by_path)
        ]
        section("Changed paths across window", "\n".join(unique_lines))
        section("Pre-existing working tree", working_tree_status)
        return 0
    except RuntimeError as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    raise SystemExit(main())
