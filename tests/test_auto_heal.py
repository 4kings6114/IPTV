"""Auto-heal of the publish step when main moved only by generated commits."""

import subprocess
import tempfile
import unittest
from pathlib import Path

from tools.auto_heal_rebase import generated_only, heal, is_generated_path

ROOT = Path(__file__).resolve().parents[1]


def run_git(*args, cwd):
    return subprocess.run(["git", *args], cwd=cwd, check=True, capture_output=True, text=True)


class GeneratedPathTests(unittest.TestCase):
    def test_allowlisted_generated_paths_are_recognized(self):
        for path in (
            "playlist.m3u",
            "playlist-stable.m3u",
            "playlist-version.json",
            "publication.json",
            "build_summary.json",
            "profile-smart-tv.m3u",
            "archive/playlist-20261224-1907.m3u",
            "indian/playlist.m3u",
            "indian/publication.json",
            "eastasia/playlist.m3u",
            "eastasia/dead_links.txt",
        ):
            self.assertTrue(is_generated_path(path), path)

    def test_code_config_inputs_and_docs_are_never_generated(self):
        for path in (
            "config.json",
            "build_playlist.py",
            "iptv_builder/builder.py",
            "README.md",
            "indian/config.json",
            "indian/channels.m3u",
            "eastasia/config.json",
            "eastasia/channels.m3u",
            ".github/workflows/main.yml",
            "tools/stage_generated_files.py",
            "profile-x.m3u.bak",
            "playlist.m3u.bak",
        ):
            self.assertFalse(is_generated_path(path), path)

    def test_generated_only_needs_at_least_one_path(self):
        self.assertFalse(generated_only([]))
        self.assertTrue(generated_only(["playlist.m3u", "indian/playlist.m3u"]))
        self.assertFalse(generated_only(["playlist.m3u", "config.json"]))


class HealGitRepoTests(unittest.TestCase):
    def _repo(self, tmp):
        root = Path(tmp)
        run_git("init", "-q", "-b", "main", cwd=root)
        run_git("config", "user.name", "t", cwd=root)
        run_git("config", "user.email", "t@t", cwd=root)
        (root / "playlist.m3u").write_text("old\n", encoding="utf-8")
        (root / "code.py").write_text("v1\n", encoding="utf-8")
        run_git("add", "-A", cwd=root)
        run_git("commit", "-qm", "base", cwd=root)
        return root

    def test_staged_heal_moves_branch_onto_generated_commits_only(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = self._repo(tmp)
            base = run_git("rev-parse", "HEAD", cwd=root).stdout.strip()
            # main gains a concurrent generated commit first (no branch juggling
            # while the build worktree holds staged changes)
            (root / "build_summary.json").write_text("{}\n", encoding="utf-8")
            run_git("add", "build_summary.json", cwd=root)
            run_git("commit", "-qm", "auto-update", cwd=root)
            run_git("checkout", "-qb", "build", base, cwd=root)
            (root / "playlist.m3u").write_text("fresh\n", encoding="utf-8")
            run_git("add", "playlist.m3u", cwd=root)
            run_git("branch", "-f", "FETCH_HEAD", "main", cwd=root)
            self.assertEqual(heal("staged", "FETCH_HEAD", root), 0)
            head = run_git("rev-parse", "HEAD", cwd=root).stdout.strip()
            main = run_git("rev-parse", "main", cwd=root).stdout.strip()
            self.assertEqual(head, main)
            # the workflow re-runs stage_generated_files after healing
            run_git("add", "playlist.m3u", cwd=root)
            staged = run_git("diff", "--cached", "--name-only", cwd=root).stdout
            self.assertIn("playlist.m3u", staged)
            self.assertNotIn("build_summary.json", staged)
            self.assertEqual((root / "playlist.m3u").read_text(encoding="utf-8"), "fresh" + chr(10))

    def test_staged_heal_refuses_concurrent_code_changes(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = self._repo(tmp)
            run_git("checkout", "-qb", "build", cwd=root)
            (root / "playlist.m3u").write_text("fresh\n", encoding="utf-8")
            run_git("add", "playlist.m3u", cwd=root)
            run_git("checkout", "-q", "main", cwd=root)
            (root / "code.py").write_text("v2\n", encoding="utf-8")
            run_git("add", "code.py", cwd=root)
            run_git("commit", "-qm", "human change", cwd=root)
            run_git("checkout", "-q", "build", cwd=root)
            run_git("branch", "-f", "FETCH_HEAD", "main", cwd=root)
            self.assertEqual(heal("staged", "FETCH_HEAD", root), 1)
            head = run_git("rev-parse", "HEAD", cwd=root).stdout.strip()
            main = run_git("rev-parse", "main", cwd=root).stdout.strip()
            self.assertNotEqual(head, main)

    def test_commit_heal_rebases_our_generated_commit(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = self._repo(tmp)
            (root / "playlist.m3u").write_text("fresh\n", encoding="utf-8")
            run_git("add", "playlist.m3u", cwd=root)
            run_git("commit", "-qm", "auto-update ours", cwd=root)
            ours = run_git("rev-parse", "HEAD", cwd=root).stdout.strip()
            # simulate concurrent generated commit on main via a side branch
            run_git("checkout", "-qb", "side", "HEAD~1", cwd=root)
            (root / "dead_links.txt").write_text("x\n", encoding="utf-8")
            run_git("add", "dead_links.txt", cwd=root)
            run_git("commit", "-qm", "concurrent auto-update", cwd=root)
            run_git("checkout", "-q", "main", cwd=root)
            run_git("branch", "-f", "FETCH_HEAD", "side", cwd=root)
            self.assertEqual(heal("commit", "FETCH_HEAD", root), 0)
            # our fresh playlist content survived the rebase on top of the concurrent commit
            self.assertEqual((root / "playlist.m3u").read_text(encoding="utf-8"), "fresh\n")
            self.assertTrue((root / "dead_links.txt").is_file())
            head = run_git("rev-parse", "HEAD", cwd=root).stdout.strip()
            self.assertNotEqual(head, ours)


class WorkflowContractTests(unittest.TestCase):
    def test_commit_step_attempts_auto_heal_instead_of_failing_immediately(self):
        workflow = (ROOT / ".github/workflows/main.yml").read_text(encoding="utf-8")
        commit = workflow.split("- name: Commit and push generated files only", 1)[1]
        self.assertIn("python -m tools.auto_heal_rebase --mode staged --target FETCH_HEAD", commit)
        self.assertIn("python -m tools.auto_heal_rebase --mode commit --target FETCH_HEAD", commit)
        self.assertIn("deployment skipped", commit)


if __name__ == "__main__":
    unittest.main()
