from __future__ import annotations

import importlib.util
import os
import shutil
import subprocess
import sys
import tempfile
import time
import unittest
from datetime import datetime, timedelta, timezone
from unittest import mock
from pathlib import Path

SCRIPT = Path(__file__).resolve().parents[1] / "scripts" / "collect_review_scope.py"
SPEC = importlib.util.spec_from_file_location("collect_review_scope", SCRIPT)
assert SPEC and SPEC.loader
COLLECTOR = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(COLLECTOR)


class ReviewScopeCollectorTests(unittest.TestCase):
    def setUp(self) -> None:
        self.temp_dir = tempfile.TemporaryDirectory(prefix="gitai-review-scope-")
        self.repo = Path(self.temp_dir.name)
        self.git("init", "-q", "-b", "main")
        self.git("config", "user.name", "Review Tester")
        self.git("config", "user.email", "review@example.com")
        self.git("config", "gc.auto", "0")
        self.git("config", "maintenance.auto", "false")
        self.now = datetime.now(timezone.utc).replace(microsecond=0)

    def tearDown(self) -> None:
        for _ in range(20):
            try:
                self.temp_dir.cleanup()
                return
            except OSError:
                time.sleep(0.05)
        shutil.rmtree(self.repo, ignore_errors=True)

    def git(
        self,
        *args: str,
        env: dict[str, str] | None = None,
        check: bool = True,
    ) -> subprocess.CompletedProcess[str]:
        command_env = os.environ.copy()
        if env:
            command_env.update(env)
        command_env["GIT_AI_SKIP_ALL_HOOKS"] = "1"
        result = subprocess.run(
            ["git", "-c", "core.hooksPath=/dev/null", *args],
            cwd=self.repo,
            env=command_env,
            text=True,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            check=False,
        )
        if check and result.returncode != 0:
            self.fail(
                f"git {' '.join(args)} failed with {result.returncode}:\n"
                f"stdout:\n{result.stdout}\nstderr:\n{result.stderr}"
            )
        return result

    def commit_file(
        self,
        path: str,
        content: str,
        message: str,
        committed_at: datetime,
    ) -> str:
        target = self.repo / path
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(content, encoding="utf-8")
        self.git("add", path)
        timestamp = committed_at.isoformat()
        env = os.environ.copy()
        env["GIT_AUTHOR_DATE"] = timestamp
        env["GIT_COMMITTER_DATE"] = timestamp
        self.git("commit", "-qm", message, env=env)
        return self.git("rev-parse", "HEAD").stdout.strip()

    def run_collector(
        self,
        *args: str,
        cwd: Path | None = None,
        env: dict[str, str] | None = None,
    ) -> subprocess.CompletedProcess[str]:
        command_env = os.environ.copy()
        if env:
            command_env.update(env)
        command_env["GIT_AI_SKIP_ALL_HOOKS"] = "1"
        return subprocess.run(
            [sys.executable, str(SCRIPT), *args],
            cwd=cwd or self.repo,
            env=command_env,
            text=True,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            check=False,
        )

    @staticmethod
    def section(output: str, title: str) -> str:
        marker = f"## {title}\n\n```text\n"
        start = output.index(marker) + len(marker)
        end = output.index("\n```", start)
        return output[start:end]

    def test_window_keeps_in_range_ancestors_behind_old_commit(self) -> None:
        early_sha = self.commit_file(
            "early.txt", "early\n", "recent ancestor", self.now - timedelta(hours=4)
        )
        self.commit_file(
            "old-middle.txt", "old\n", "old middle", self.now - timedelta(days=10)
        )
        head_sha = self.commit_file(
            "head.txt", "head\n", "recent head", self.now - timedelta(hours=1)
        )

        result = self.run_collector("window", "--days", "2")

        self.assertEqual(result.returncode, 0, result.stderr)
        commits = self.section(result.stdout, "Commits")
        paths = self.section(result.stdout, "Changed paths across window")
        self.assertIn(early_sha, commits)
        self.assertIn(head_sha, commits)
        self.assertIn("early.txt", paths)
        self.assertIn("head.txt", paths)
        self.assertNotIn("old-middle.txt", paths)

    def test_window_reports_merge_paths_when_parents_are_outside_window(self) -> None:
        old = self.now - timedelta(days=10)
        self.commit_file("base.txt", "base\n", "base", old - timedelta(hours=2))
        self.git("switch", "-qc", "side")
        self.commit_file("side.txt", "side\n", "side", old - timedelta(hours=1))
        self.git("switch", "main")
        self.commit_file("main.txt", "main\n", "main", old)
        merge_env = os.environ.copy()
        merge_env["GIT_AUTHOR_DATE"] = self.now.isoformat()
        merge_env["GIT_COMMITTER_DATE"] = self.now.isoformat()
        self.git("merge", "--no-ff", "side", "-m", "merge side", env=merge_env)

        result = self.run_collector("window", "--days", "2")

        self.assertEqual(result.returncode, 0, result.stderr)
        paths = self.section(result.stdout, "Changed paths across window")
        diff_stats = self.section(result.stdout, "Diff stats across window")
        self.assertIn("side.txt", paths)
        self.assertNotIn("main.txt", paths)
        self.assertEqual(diff_stats.count("commit "), 1)

    def test_window_reports_both_sides_of_rename(self) -> None:
        self.commit_file(
            "old-name.txt", "content\n", "old path", self.now - timedelta(days=10)
        )
        self.git("mv", "old-name.txt", "new-name.txt")
        timestamp = (self.now - timedelta(hours=1)).isoformat()
        env = os.environ.copy()
        env["GIT_AUTHOR_DATE"] = timestamp
        env["GIT_COMMITTER_DATE"] = timestamp
        self.git("commit", "-qm", "rename", env=env)

        result = self.run_collector("window", "--days", "2")

        self.assertEqual(result.returncode, 0, result.stderr)
        paths = self.section(result.stdout, "Changed paths across window")
        self.assertIn("old-name.txt", paths)
        self.assertIn("new-name.txt", paths)

    def test_window_preserves_clean_working_tree_baseline(self) -> None:
        self.commit_file("tracked.txt", "content\n", "tracked", self.now - timedelta(hours=1))

        result = self.run_collector("window", "--days", "2")

        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(self.section(result.stdout, "Pre-existing working tree"), "(none)")

    def test_branch_resolves_remote_only_default_branch(self) -> None:
        self.commit_file("base.txt", "base\n", "base", self.now - timedelta(hours=2))
        base_sha = self.git("rev-parse", "HEAD").stdout.strip()
        self.git("switch", "-qc", "feature")
        feature_sha = self.commit_file(
            "feature.txt", "feature\n", "feature", self.now - timedelta(hours=1)
        )
        self.git("update-ref", "refs/remotes/origin/main", base_sha)
        self.git("branch", "-D", "main")

        result = self.run_collector("branch")

        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("- Default branch: `origin/main`", result.stdout)
        self.assertIn(feature_sha, self.section(result.stdout, "Commits"))
        self.assertIn("feature.txt", self.section(result.stdout, "Changed paths"))

    def test_branch_prefers_configured_non_origin_remote(self) -> None:
        self.commit_file("base.txt", "base\n", "base", self.now - timedelta(hours=2))
        base_sha = self.git("rev-parse", "HEAD").stdout.strip()
        self.git("update-ref", "refs/remotes/cvte/main", base_sha)
        self.git("symbolic-ref", "refs/remotes/cvte/HEAD", "refs/remotes/cvte/main")
        self.commit_file(
            "local-only.txt",
            "local only\n",
            "local main diverges",
            self.now - timedelta(minutes=90),
        )
        self.git("switch", "-qc", "feature", base_sha)
        feature_sha = self.commit_file(
            "feature.txt", "feature\n", "feature", self.now - timedelta(hours=1)
        )
        self.git("config", "branch.feature.remote", "cvte")
        self.git("config", "branch.feature.merge", "refs/heads/main")

        result = self.run_collector("branch")

        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("- Default branch: `cvte/main`", result.stdout)
        self.assertIn(feature_sha, self.section(result.stdout, "Commits"))

    def test_branch_uses_remote_main_when_feature_tracks_itself_without_remote_head(self) -> None:
        self.commit_file("base.txt", "base\n", "base", self.now - timedelta(hours=2))
        base_sha = self.git("rev-parse", "HEAD").stdout.strip()
        self.git("update-ref", "refs/remotes/cvte/main", base_sha)
        self.git("switch", "-qc", "feature")
        feature_sha = self.commit_file(
            "feature.txt", "feature\n", "feature", self.now - timedelta(hours=1)
        )
        self.git("update-ref", "refs/remotes/cvte/feature", feature_sha)
        self.git("config", "branch.feature.remote", "cvte")
        self.git("config", "branch.feature.merge", "refs/heads/feature")

        result = self.run_collector("branch")

        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("- Default branch: `cvte/main`", result.stdout)
        self.assertIn(feature_sha, self.section(result.stdout, "Commits"))
        self.assertIn("feature.txt", self.section(result.stdout, "Changed paths"))

    def test_local_reports_untracked_file_sizes(self) -> None:
        self.commit_file("tracked.txt", "tracked\n", "tracked", self.now - timedelta(hours=1))
        (self.repo / "untracked.txt").write_text("untracked\n", encoding="utf-8")

        result = self.run_collector("local")

        self.assertEqual(result.returncode, 0, result.stderr)
        summary = self.section(result.stdout, "Untracked file sizes")
        self.assertIn('"untracked.txt"\t10 bytes', summary)

    def test_local_reports_non_ascii_untracked_paths_under_c_locale(self) -> None:
        self.commit_file("tracked.txt", "tracked\n", "tracked", self.now - timedelta(hours=1))
        (self.repo / "中文.txt").write_text("content\n", encoding="utf-8")
        env = {
            "LANG": "C",
            "LC_ALL": "C",
            "PYTHONCOERCECLOCALE": "0",
            "PYTHONUTF8": "0",
        }

        result = self.run_collector("local", env=env)

        self.assertEqual(result.returncode, 0, result.stderr)
        sizes = self.section(result.stdout, "Untracked file sizes")
        self.assertIn(r"\u4e2d\u6587.txt", sizes)

    def test_local_reports_all_untracked_files_when_run_from_subdirectory(self) -> None:
        self.commit_file("tracked.txt", "tracked\n", "tracked", self.now - timedelta(hours=1))
        nested = self.repo / "nested"
        nested.mkdir()
        (self.repo / "root-untracked.bin").write_bytes(b"root")
        (nested / "nested-untracked.bin").write_bytes(b"nested")

        result = self.run_collector("local", cwd=nested)

        self.assertEqual(result.returncode, 0, result.stderr)
        summary = self.section(result.stdout, "Untracked file sizes")
        self.assertIn('"root-untracked.bin"\t4 bytes', summary)
        self.assertIn('"nested/nested-untracked.bin"\t6 bytes', summary)

    def test_window_reports_commit_diff_stats(self) -> None:
        self.commit_file("tracked.txt", "tracked\n", "tracked", self.now - timedelta(hours=1))

        result = self.run_collector("window", "--days", "2")

        self.assertEqual(result.returncode, 0, result.stderr)
        diff_stats = self.section(result.stdout, "Diff stats across window")
        self.assertIn("tracked.txt", diff_stats)
        self.assertIn("1 file changed", diff_stats)

    def test_window_uses_captured_head_when_head_moves_during_collection(self) -> None:
        self.commit_file("tracked.txt", "tracked\n", "tracked", self.now - timedelta(hours=1))
        captured_head = self.git("rev-parse", "HEAD").stdout.strip()
        real_git = shutil.which("git")
        self.assertIsNotNone(real_git)
        wrapper_dir = self.repo / "moving-head-bin"
        wrapper_dir.mkdir()
        marker = self.repo / "head-moved"
        wrapper = wrapper_dir / "git"
        wrapper.write_text(
            "#!/bin/sh\n"
            "if [ \"$1\" = status ] && [ ! -f \"$GIT_MOVE_HEAD_MARKER\" ]; then\n"
            "  printf 'late\n' > late.txt\n"
            f"  {real_git!r} -c core.hooksPath=/dev/null add late.txt\n"
            f"  {real_git!r} -c core.hooksPath=/dev/null commit -qm late\n"
            "  : > \"$GIT_MOVE_HEAD_MARKER\"\n"
            "fi\n"
            f"exec {real_git!r} \"$@\"\n",
            encoding="utf-8",
        )
        wrapper.chmod(0o755)
        env = {
            "GIT_MOVE_HEAD_MARKER": str(marker),
            "PATH": f"{wrapper_dir}{os.pathsep}{os.environ['PATH']}",
        }

        result = self.run_collector("window", "--days", "2", env=env)

        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn(f"- HEAD: `{captured_head}`", result.stdout)
        self.assertNotIn("late.txt", self.section(result.stdout, "Changed paths across window"))

    def test_window_does_not_require_since_as_filter_support(self) -> None:
        self.commit_file("tracked.txt", "tracked\n", "tracked", self.now - timedelta(hours=1))
        real_git = shutil.which("git")
        self.assertIsNotNone(real_git)
        wrapper_dir = self.repo / "fake-bin"
        wrapper_dir.mkdir()
        wrapper = wrapper_dir / "git"
        wrapper.write_text(
            "#!/bin/sh\n"
            "for arg in \"$@\"; do\n"
            "  case \"$arg\" in --since-as-filter=*) exit 129 ;; esac\n"
            "done\n"
            f"exec {real_git!r} \"$@\"\n",
            encoding="utf-8",
        )
        wrapper.chmod(0o755)
        env = {"PATH": f"{wrapper_dir}{os.pathsep}{os.environ['PATH']}"}

        result = self.run_collector("window", "--days", "2", env=env)

        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("tracked.txt", self.section(result.stdout, "Changed paths across window"))

    def test_batched_commit_output_preserves_order_across_boundaries(self) -> None:
        commits = [f"{index:040x}" for index in range(257)]
        calls: list[tuple[str, ...]] = []

        def fake_git(*args: str, **_kwargs: object) -> str:
            calls.append(args)
            return f"batch-{len(calls)}"

        with mock.patch.object(COLLECTOR, "git", side_effect=fake_git):
            output = COLLECTOR.batched_commit_output(
                commits, "--name-status", "--format="
            )

        self.assertEqual(output, "batch-1\nbatch-2\nbatch-3")
        self.assertEqual(
            [list(call[3:]) for call in calls],
            [commits[:128], commits[128:256], commits[256:]],
        )
        self.assertTrue(
            all(call[:3] == ("show", "--name-status", "--format=") for call in calls)
        )

    def test_window_batches_git_show_calls(self) -> None:
        for index in range(24):
            self.commit_file(
                f"batch-{index}.txt",
                f"{index}\n",
                f"batch {index}",
                self.now - timedelta(minutes=24 - index),
            )
        real_git = shutil.which("git")
        self.assertIsNotNone(real_git)
        counter = self.repo / "git-call-count"
        counter.write_text("0", encoding="utf-8")
        wrapper_dir = self.repo / "counting-bin"
        wrapper_dir.mkdir()
        wrapper = wrapper_dir / "git"
        wrapper.write_text(
            "#!/bin/sh\n"
            "count=$(cat \"$GIT_CALL_COUNTER\")\n"
            "printf '%s' \"$((count + 1))\" > \"$GIT_CALL_COUNTER\"\n"
            f"exec {real_git!r} \"$@\"\n",
            encoding="utf-8",
        )
        wrapper.chmod(0o755)
        env = {
            "GIT_CALL_COUNTER": str(counter),
            "PATH": f"{wrapper_dir}{os.pathsep}{os.environ['PATH']}",
        }

        result = self.run_collector("window", "--days", "2", env=env)

        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertLess(int(counter.read_text(encoding="utf-8")), 30)

    def test_branch_can_review_explicit_target_without_checkout(self) -> None:
        self.commit_file("base.txt", "base\n", "base", self.now - timedelta(hours=2))
        self.git("switch", "-qc", "topic")
        topic_sha = self.commit_file(
            "topic.txt", "topic\n", "topic", self.now - timedelta(hours=1)
        )
        self.git("switch", "main")

        result = self.run_collector("branch", "--base", "main", "--target", "topic")

        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("- Target: `topic`", result.stdout)
        self.assertIn(f"- Target SHA: `{topic_sha}`", result.stdout)
        self.assertIn(topic_sha, self.section(result.stdout, "Commits"))
        self.assertIn("topic.txt", self.section(result.stdout, "Changed paths"))

    def test_branch_resolves_base_from_explicit_target_remote(self) -> None:
        self.commit_file("base.txt", "base\n", "base", self.now - timedelta(hours=3))
        base_sha = self.git("rev-parse", "HEAD").stdout.strip()
        self.git("update-ref", "refs/remotes/cvte/main", base_sha)
        self.git("symbolic-ref", "refs/remotes/cvte/HEAD", "refs/remotes/cvte/main")
        self.git("config", "branch.main.remote", "cvte")
        self.git("config", "branch.main.merge", "refs/heads/main")

        self.git("switch", "-qc", "origin-base", base_sha)
        self.commit_file(
            "origin-only.txt",
            "origin\n",
            "origin default",
            self.now - timedelta(hours=2),
        )
        origin_main = self.git("rev-parse", "HEAD").stdout.strip()
        self.git("update-ref", "refs/remotes/origin/main", origin_main)
        self.git("symbolic-ref", "refs/remotes/origin/HEAD", "refs/remotes/origin/main")

        self.git("switch", "-qc", "feature", origin_main)
        self.commit_file(
            "feature-only.txt",
            "feature\n",
            "feature",
            self.now - timedelta(hours=1),
        )
        self.git("config", "branch.feature.remote", "origin")
        self.git("config", "branch.feature.merge", "refs/heads/feature")
        self.git("switch", "main")

        result = self.run_collector("branch", "--target", "feature")

        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("- Default branch: `origin/main`", result.stdout)
        paths = self.section(result.stdout, "Changed paths")
        self.assertIn("feature-only.txt", paths)
        self.assertNotIn("origin-only.txt", paths)

    def test_branch_fails_closed_when_explicit_target_has_no_remote(self) -> None:
        self.commit_file("base.txt", "base\n", "base", self.now - timedelta(hours=2))
        self.git("switch", "-qc", "feature")
        self.commit_file(
            "feature.txt", "feature\n", "feature", self.now - timedelta(hours=1)
        )
        self.git("switch", "main")

        result = self.run_collector("branch", "--target", "feature")

        self.assertEqual(result.returncode, 2)
        self.assertIn("unable to resolve default branch", result.stderr)

    def test_branch_fails_when_default_base_cannot_be_resolved(self) -> None:
        self.git("switch", "-C", "feature")
        self.commit_file("feature.txt", "feature\n", "feature", self.now - timedelta(hours=1))
        result = self.run_collector("branch")

        self.assertEqual(result.returncode, 2)
        self.assertIn("unable to resolve default branch", result.stderr)

    def test_branch_fails_closed_for_configured_local_upstream(self) -> None:
        self.commit_file("base.txt", "base\n", "base", self.now - timedelta(hours=2))
        origin_main = self.git("rev-parse", "HEAD").stdout.strip()
        self.git("update-ref", "refs/remotes/origin/main", origin_main)
        self.git("switch", "-qc", "feature")
        self.commit_file("feature.txt", "feature\n", "feature", self.now - timedelta(hours=1))
        self.git("config", "branch.feature.remote", ".")
        self.git("config", "branch.feature.merge", "refs/heads/topic-base")

        result = self.run_collector("branch")

        self.assertEqual(result.returncode, 2)
        self.assertIn("unable to resolve default branch", result.stderr)

    def test_base_help_describes_configured_remote_fail_closed_behavior(self) -> None:
        result = self.run_collector("branch", "--help")

        self.assertEqual(result.returncode, 0, result.stderr)
        help_text = " ".join(result.stdout.split())
        self.assertIn("remote cannot identify a default", help_text)
        self.assertNotIn("otherwise falls back to origin/HEAD", help_text)


if __name__ == "__main__":
    unittest.main()
