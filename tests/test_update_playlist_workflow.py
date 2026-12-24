"""Offline contract and dry-run coverage for the Update playlist workflow."""

import io
import json
import os
import subprocess
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from datetime import datetime, timedelta, timezone
from pathlib import Path
from unittest.mock import patch

import build_indian
import build_playlist
from tests.helpers import ROOT


class UpdatePlaylistWorkflowContractTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.workflow = (ROOT / ".github/workflows/main.yml").read_text(encoding="utf-8")

    def test_archive_snapshot_step_runs_before_staging(self):
        self.assertIn("python -m tools.playlist_archive", self.workflow)
        self.assertIn("--keep 30", self.workflow)
        self.assertLess(
            self.workflow.index("tools.playlist_archive"),
            self.workflow.index("tools.stage_generated_files"),
        )
        self.assertIn("if: inputs.dry_run != true", self.workflow)

    def test_geo_probe_workflow_probes_three_runners_and_commits_report(self):
        wf = (ROOT / ".github/workflows/geo-probe.yml").read_text(encoding="utf-8")
        self.assertIn("ubuntu-latest", wf)
        self.assertIn("windows-latest", wf)
        self.assertIn("macos-latest", wf)
        self.assertIn("fail-fast: false", wf)
        self.assertIn("python -m iptv_builder.geo_probe probe", wf)
        self.assertIn("python -m iptv_builder.geo_probe merge", wf)
        self.assertIn("git add -- geo_report.json", wf)
        self.assertIn("contents: write", wf)
        self.assertNotIn("secrets.", wf)

    def test_schedule_modes_branch_guard_and_permissions_are_explicit(self):
        self.assertIn('cron: "0 3,15 * * *"', self.workflow)
        self.assertIn("options: [normal, quick, full]", self.workflow)
        self.assertIn("default: normal", self.workflow)
        self.assertIn("if: github.ref == 'refs/heads/main'", self.workflow)
        self.assertIn("cancel-in-progress: false", self.workflow)
        self.assertIn("permissions:\n  contents: read", self.workflow)
        self.assertIn("permissions:\n      contents: write", self.workflow)
        self.assertIn("pages: write\n      id-token: write\n      actions: read", self.workflow)
        self.assertIn("persist-credentials: false", self.workflow)
        self.assertIn("Validate mode and prepare bounded playback checks", self.workflow)
        self.assertIn("command -v ffmpeg", self.workflow)
        self.assertIn("command -v ffprobe", self.workflow)
        self.assertIn("Quick mode cannot be combined with forced or playback checks", self.workflow)

    def test_validation_integrity_and_stale_head_checks_precede_publication(self):
        offline_tests = self.workflow.index("- name: Run offline tests")
        main_build = self.workflow.index("- name: Build playlist")
        manifest_check = self.workflow.index("- name: Verify staged publication checksums")
        commit = self.workflow.index("- name: Commit and push generated files only")
        pages_stage = self.workflow.index("- name: Stage Pages with latest telemetry")
        self.assertLess(offline_tests, main_build)
        self.assertLess(main_build, manifest_check)
        self.assertLess(manifest_check, commit)
        self.assertLess(commit, pages_stage)

        commit_block = self.workflow.split(
            "- name: Commit and push generated files only", 1
        )[1].split("- name: Stage Pages", 1)[0]
        self.assertIn('git fetch origin main', commit_block)
        self.assertIn('git rev-parse FETCH_HEAD', commit_block)
        self.assertIn('git push origin HEAD:main', commit_block)
        self.assertNotRegex(commit_block, r"git\s+add\s+(?:\.|-A)\b")
        self.assertLess(
            commit_block.index("git fetch origin main"),
            commit_block.index("git push origin HEAD:main"),
        )
        # The allowlist itself lives in a testable script, never inline YAML.
        staging = (ROOT / "tools/stage_generated_files.py").read_text(encoding="utf-8")
        self.assertIn("profile-[a-z0-9][a-z0-9-]{0,39}\\.m3u", staging)
        self.assertIn('Path(name).is_file()', staging)
        self.assertNotRegex(staging, r"git\s+add\s+(?:\.|-A)\b")
        self.assertIn('"git", "add", "--"', staging)

    def test_indian_build_mirrors_modes_playback_validation_and_allowlisted_outputs(self):
        indian_block = self.workflow.split(
            "- name: Launch separate Indian playlist build", 1
        )[1].split("- name: Restore independent guide", 1)[0]
        self.assertIn("continue-on-error: true", indian_block)
        self.assertIn('BUILD_MODE: ${{ inputs.mode }}', indian_block)
        self.assertIn('PLAYBACK_CHECKS: ${{ steps.playback.outputs.enabled }}', indian_block)
        self.assertIn('--mode "${BUILD_MODE:-normal}"', indian_block)
        self.assertIn('args+=(--force-check)', indian_block)
        self.assertIn('args+=(--playback-checks)', indian_block)
        self.assertIn('verify_manifest(Path("indian"))', indian_block)
        self.assertNotIn("if: inputs.mode != 'quick'", indian_block)

        staging = (ROOT / "tools/stage_generated_files.py").read_text(encoding="utf-8")
        for name in (
            '"movies.m3u"', '"music.m3u"', '"favorites.m3u"',
            '"build_summary.json"', '"publication.json"',
        ):
            self.assertIn(name, staging)
        self.assertIn('os.environ.get("INDIAN_BUILD_OUTCOME")', staging)
        self.assertIn('indian_outcome == "success"', staging)

    def test_indian_build_overlaps_the_main_build_with_a_bounded_wait(self):
        self.assertLess(
            self.workflow.index("- name: Launch separate Indian playlist build"),
            self.workflow.index("- name: Build playlist"),
        )
        launch = self.workflow.split("- name: Launch separate Indian playlist build", 1)[
            1
        ].split("- name: Build playlist", 1)[0]
        self.assertIn("id: indian-launch", launch)
        self.assertIn('build_indian.py "${args[@]}" >indian-build.log 2>&1', launch)
        self.assertIn('echo "$?" > .indian-build/exit-code', launch)
        self.assertIn('echo "pid=$!" >> "$GITHUB_OUTPUT"', launch)
        self.assertIn(") >/dev/null 2>&1 &", launch)

        wait = self.workflow.split("- name: Await and verify separate Indian playlist", 1)[
            1
        ].split("- name: Restore independent guide", 1)[0]
        self.assertIn("id: indian", wait)
        self.assertIn("INDIAN_PID: ${{ steps.indian-launch.outputs.pid }}", wait)
        self.assertIn('kill -0 "$INDIAN_PID"', wait)
        self.assertIn("seq 1 100", wait)
        self.assertIn("exit-code", wait)

    def test_build_steps_surface_timeouts_and_failures_as_errors(self):
        build_block = self.workflow.split("- name: Build playlist", 1)[1].split(
            "- name: Await and verify", 1
        )[0]
        self.assertIn("rc=0", build_block)
        self.assertIn("|| rc=$?", build_block)
        self.assertIn('[[ "$rc" -eq 124 || "$rc" -eq 137 ]]', build_block)
        self.assertIn('"::error::Main playlist build', build_block)
        self.assertIn('exit "$rc"', build_block)

        wait_block = self.workflow.split("- name: Await and verify separate Indian playlist", 1)[
            1
        ].split("- name: Restore independent guide", 1)[0]
        self.assertIn('"::error::Indian playlist build', wait_block)
        self.assertIn('[[ "$rc" -eq 124 || "$rc" -eq 137 ]]', wait_block)
        self.assertIn("tail -n 100 indian-build.log", wait_block)

    def test_inline_python_is_moved_to_importable_tools_scripts(self):
        summary = (ROOT / "tools/build_step_summary.py").read_text(encoding="utf-8")
        self.assertIn("GITHUB_STEP_SUMMARY", summary)
        self.assertIn("stage_seconds", summary)
        self.assertIn("health_rechecked", summary)
        guide = (ROOT / "tools/stage_pages_guide.py").read_text(encoding="utf-8")
        self.assertIn("indian-guide.xml.gz", guide)
        self.assertIn("eastasia-guide.xml.gz", guide)
        self.assertIn("guide.xml.gz", guide)
        self.assertIn("coverage.json", guide)
        timing = self.workflow.split("- name: Timing and freshness summary", 1)[1]
        self.assertIn("python -m tools.build_step_summary", timing)
        self.assertNotIn("<<'PY'", timing.split("- name:", 1)[0])
        guide_step = self.workflow.split(
            "- name: Include last valid project guide in Pages", 1
        )[1].split("- name:", 1)[0]
        self.assertIn("python -m tools.stage_pages_guide", guide_step)
        self.assertNotIn("<<'PY'", guide_step)

    def test_pages_deployment_is_gated_and_checks_both_live_playlist_digests(self):
        self.assertIn("needs: update", self.workflow)
        self.assertIn("pages.outputs.ready == 'true'", self.workflow)
        self.assertIn("EXPECTED_MAIN_SHA: ${{ needs.update.outputs.playlist_sha }}", self.workflow)
        self.assertIn("EXPECTED_INDIAN_SHA: ${{ needs.update.outputs.indian_playlist_sha }}", self.workflow)
        self.assertIn('git ls-remote', self.workflow)
        self.assertIn('verify_live_playlist "playlist.m3u"', self.workflow)
        self.assertIn('verify_live_playlist "indian/playlist.m3u"', self.workflow)
        self.assertIn('Live ${relative_path} is missing or stale', self.workflow)

    def test_cache_keys_and_failure_diagnostics_are_scoped(self):
        self.assertIn(
            "iptv-state-${{ github.ref_name }}-${{ github.run_id }}-${{ github.run_attempt }}",
            self.workflow,
        )
        self.assertIn(
            "playlist-maintenance-${{ github.ref_name }}-${{ github.run_id }}-${{ github.run_attempt }}",
            self.workflow,
        )
        self.assertIn("if: always()", self.workflow)
        self.assertIn("name: Upload build diagnostics", self.workflow)
        self.assertIn("retention-days: 14", self.workflow)

    def test_dispatch_controls_dry_run_skip_indian_and_weekend_schedule(self):
        self.assertIn('cron: "0 17 * * 5,6,0"', self.workflow)
        self.assertIn("dry_run:", self.workflow)
        self.assertIn("skip_indian:", self.workflow)
        commit = self.workflow.split("- name: Commit and push generated files only", 1)[1].split(
            "- name:", 1
        )[0]
        self.assertIn("if: inputs.dry_run != true", commit)
        launch = self.workflow.split("- name: Launch separate Indian playlist build", 1)[1].split(
            "- name:", 1
        )[0]
        await_block = self.workflow.split(
            "- name: Await and verify separate Indian playlist", 1
        )[1].split("- name:", 1)[0]
        for block in (launch, await_block):
            self.assertIn("inputs.skip_indian != true", block)
            self.assertIn("steps.pipeline.outputs.skip != 'true'", block)
        build = self.workflow.split("- name: Build playlist", 1)[1].split("- name:", 1)[0]
        self.assertIn("steps.pipeline.outputs.skip != 'true'", build)
        deploy = self.workflow.split("deploy-pages:", 1)[1]
        self.assertIn("needs.update.outputs.published_sha != ''", deploy)
        self.assertIn("changed: ${{ steps.commit.outputs.changed }}", self.workflow)

    def test_pipeline_gate_runs_before_builds_and_exports_the_mode(self):
        gate_at = self.workflow.index("- name: Preflight sources and decide whether to skip")
        launch_at = self.workflow.index("- name: Launch separate Indian playlist build")
        self.assertLess(gate_at, launch_at)
        gate = self.workflow.split("- name: Preflight sources and decide whether to skip", 1)[
            1
        ].split("- name:", 1)[0]
        self.assertIn("id: pipeline", gate)
        self.assertIn("python -m tools.pipeline_gate", gate)
        self.assertIn("steps.playback.outputs.mode != 'quick'", gate)
        validate = self.workflow.split("- name: Validate mode and prepare bounded playback", 1)[
            1
        ].split("- name:", 1)[0]
        self.assertIn('echo "mode=$mode" >> "$GITHUB_OUTPUT"', validate)
        script = (ROOT / "tools/pipeline_gate.py").read_text(encoding="utf-8")
        self.assertIn("::error::Refusing to build", script)
        self.assertIn("source-fingerprint.json", script)
        self.assertIn("health_hours", script)
        self.assertIn('"skip"', script)

    def test_metrics_digest_and_commit_stats_are_wired(self):
        record = self.workflow.split("- name: Record run metrics and regressions", 1)[1].split(
            "- name:", 1
        )[0]
        self.assertIn("python -m tools.metrics_history record", record)
        self.assertIn("steps.pipeline.outputs.skip != 'true'", record)
        self.assertIn("continue-on-error: true", record)
        digest = self.workflow.split("- name: Weekly Telegram digest", 1)[1].split("- name:", 1)[0]
        self.assertIn("github.event_name == 'schedule'", digest)
        self.assertIn('date -u +%u', digest)
        self.assertIn("metrics_history digest", digest)
        self.assertIn("continue-on-error: true", digest)
        commit = self.workflow.split("- name: Commit and push generated files only", 1)[1].split(
            "- name:", 1
        )[0]
        self.assertIn("python -m tools.auto_commit_message", commit)
        cache_save = self.workflow.split("- name: Save source caches", 1)[1].split("- name:", 1)[0]
        self.assertIn("steps.build.outcome == 'skipped'", cache_save)

    def test_failed_live_verification_reverts_only_this_runs_auto_update(self):
        deploy = self.workflow.split("deploy-pages:", 1)[1]
        self.assertIn("contents: write", deploy)
        self.assertIn("fetch-depth: 2", deploy)
        self.assertIn("persist-credentials: true", deploy)
        revert = deploy.split("- name: Revert stale auto-update publication", 1)[1]
        self.assertIn(
            "failure() && steps.deployment.outcome != 'skipped' "
            "&& needs.update.outputs.changed == 'true'",
            revert,
        )
        self.assertIn("python -m tools.revert_stale_publication", revert)
        self.assertIn("git config user.name", revert)
        script = (ROOT / "tools/revert_stale_publication.py").read_text(encoding="utf-8")
        self.assertIn("Auto-update playlist \\d{4}-\\d{2}-\\d{2}", script)
        self.assertIn('"push", "origin", "HEAD:main"', script)
        self.assertIn('"revert", "--no-edit"', script)
        self.assertIn("EXPECTED_HEAD", script)

    def test_readme_carries_status_badge_and_new_feature_docs(self):
        readme = (ROOT / "README.md").read_text(encoding="utf-8")
        self.assertIn("actions/workflows/main.yml/badge.svg", readme)
        self.assertIn("pipeline_gate", readme)
        self.assertIn("dry_run", readme)
        self.assertIn("بازگردان خودکار", readme)


class OfflineBuildModeMatrixTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.config_path = self.root / "config.json"
        self.config_path.write_text(json.dumps(self._minimal_config()), encoding="utf-8")
        (self.root / "manual.m3u").write_text(self._sample_playlist(), encoding="utf-8")
        (self.root / "channels.m3u").write_text(self._sample_playlist(), encoding="utf-8")
        (self.root / "exclude.txt").write_text("", encoding="utf-8")
        (self.root / "overrides.json").write_text("{}", encoding="utf-8")
        (self.root / "favorites.json").write_text('{"channels":[]}', encoding="utf-8")
        (self.root / "profiles.json").write_text('{"profiles":{}}', encoding="utf-8")
        (self.root / "important_channels.json").write_text('{"channels":[]}', encoding="utf-8")

    @staticmethod
    def _minimal_config():
        return {
            "allowed_countries": [],
            "blocked_countries": [],
            "blocked_languages": [],
            "blocked_keywords": [],
            "stream_template": "",
            "extra_sources": [],
            "epg_urls": [],
            "check_links": False,
            "drop_dead": False,
            "min_channels": 1,
            "max_drop_ratio": 1,
            "save_backup": False,
            "manual_file": "manual.m3u",
            "exclude_file": "exclude.txt",
            "overrides_file": "overrides.json",
            "metadata": {"urls": [], "file": ""},
            "epg": {"enabled": False, "header_url": ""},
            "dashboard": False,
        }

    @staticmethod
    def _sample_playlist():
        return (
            "#EXTM3U\n"
            '#EXTINF:-1 tvg-id="Fixture" group-title="News",Fixture News\n'
            "https://stream.example/live.m3u8\n"
        )

    def _run_cli_dry_run(self, output_dir, mode):
        with (
            patch(
                "socket.create_connection",
                side_effect=AssertionError("offline dry-run attempted a network connection"),
            ),
            redirect_stdout(io.StringIO()),
            redirect_stderr(io.StringIO()),
        ):
            return build_playlist.main(
                [
                    "--config",
                    str(self.config_path),
                    "--output-dir",
                    str(output_dir),
                    "--dry-run",
                    "--mode",
                    mode,
                ]
            )

    def test_normal_and_full_dry_runs_do_not_publish_to_their_output_directories(self):
        for mode in ("normal", "full"):
            with self.subTest(mode=mode):
                output = self.root / f"output-{mode}"
                self.assertEqual(self._run_cli_dry_run(output, mode), 0)
                self.assertFalse((output / "playlist.m3u").exists())
                self.assertFalse((output / "build_summary.json").exists())
                runtime = json.loads((output / ".cache/iptv/last_run.json").read_text())
                self.assertEqual(runtime["status"], "dry_run")

    def test_quick_dry_run_keeps_seeded_published_files_byte_for_byte(self):
        output = self.root / "output-quick"
        output.mkdir()
        (output / "playlist.m3u").write_text(self._sample_playlist(), encoding="utf-8")
        summary = {
            "generated_at": "2026-01-01T00:00:00Z",
            "channels": 1,
            "channel_catalog": [],
            "personalization": {"managed_files": []},
        }
        (output / "build_summary.json").write_text(json.dumps(summary), encoding="utf-8")
        before = {path.name: path.read_bytes() for path in output.iterdir() if path.is_file()}

        self.assertEqual(self._run_cli_dry_run(output, "quick"), 0)
        after = {
            path.name: path.read_bytes()
            for path in output.iterdir()
            if path.is_file() and path.name != ".iptv-build.lock"
        }
        self.assertEqual(after, before)

    def test_indian_normal_and_full_dry_runs_use_local_input_without_publishing(self):
        config = self._minimal_config()
        config["manual_file"] = "channels.m3u"
        self.config_path.write_text(json.dumps(config), encoding="utf-8")
        for mode in ("normal", "full"):
            with self.subTest(mode=mode):
                output = self.root / f"indian-output-{mode}"
                with (
                    patch(
                        "socket.create_connection",
                        side_effect=AssertionError("offline Indian dry-run attempted a network connection"),
                    ),
                    redirect_stdout(io.StringIO()),
                    redirect_stderr(io.StringIO()),
                ):
                    result = build_indian.build(
                        self.config_path, output, dry_run=True, mode=mode
                    )
                self.assertEqual(result["status"], "dry_run")
                self.assertEqual(result["mode"], mode)
                self.assertFalse((output / "playlist.m3u").exists())
                runtime = json.loads((output / ".cache/iptv/last_run.json").read_text())
                self.assertEqual(runtime["status"], "dry_run")
                self.assertEqual(runtime["mode"], mode)

    def test_indian_quick_dry_run_is_offline_and_protects_source_and_published_files(self):
        config = self._minimal_config()
        config["manual_file"] = "channels.m3u"
        self.config_path.write_text(json.dumps(config), encoding="utf-8")
        output = self.root / "indian-output-quick"
        output.mkdir()
        playlist = (
            "#EXTM3U\n"
            '#EXTINF:-1 tvg-id="Fixture.in" group-title="Indian Movies",Fixture Movie\n'
            "https://stream.example/movie.m3u8\n"
        )
        (output / "playlist.m3u").write_text(playlist, encoding="utf-8")
        (output / "playlist-alternatives.m3u").write_text(playlist, encoding="utf-8")
        (output / "build_report.json").write_text(
            json.dumps({"generated_at": "2026-01-01T00:00:00Z", "channels": 1}),
            encoding="utf-8",
        )
        before = {
            path.name: path.read_bytes()
            for path in output.iterdir()
            if path.is_file()
        }
        source_before = (self.root / "channels.m3u").read_bytes()
        with (
            patch(
                "socket.create_connection",
                side_effect=AssertionError("offline Indian quick mode attempted a network connection"),
            ),
            redirect_stdout(io.StringIO()),
            redirect_stderr(io.StringIO()),
        ):
            result = build_indian.build(
                self.config_path, output, dry_run=True, mode="quick"
            )
        after = {
            path.name: path.read_bytes()
            for path in output.iterdir()
            if path.is_file() and path.name != ".iptv-build.lock"
        }
        self.assertEqual(result["status"], "dry_run")
        self.assertEqual(result["mode"], "quick")
        self.assertFalse(result["health_rechecked"])
        self.assertEqual(after, before)
        self.assertEqual((self.root / "channels.m3u").read_bytes(), source_before)


class StageGeneratedFilesTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)

    def _write_report(self, managed):
        (self.root / "build_report.json").write_text(
            json.dumps({"personalization": {"managed_files": managed}}),
            encoding="utf-8",
        )

    def test_allowlist_is_explicit_and_indian_requires_success(self):
        from tools.stage_generated_files import INDIAN_NAMES, ROOT_NAMES, build_names

        self._write_report(["profile-smart-tv.m3u"])
        names = build_names(self.root, None)
        self.assertEqual(names[: len(ROOT_NAMES)], list(ROOT_NAMES))
        self.assertIn("profile-smart-tv.m3u", names)
        self.assertNotIn("indian/playlist.m3u", names)
        self.assertEqual(build_names(self.root, "failure"), names)
        with_success = build_names(self.root, "success")
        self.assertEqual(
            with_success[-len(INDIAN_NAMES) :],
            [f"indian/{name}" for name in INDIAN_NAMES],
        )

    def test_archive_snapshots_are_allowlisted_with_pattern_guard(self):
        from tools.stage_generated_files import build_names

        self._write_report([])
        archive = self.root / "archive"
        archive.mkdir()
        (archive / "playlist-20261222-1500.m3u").write_text("x", encoding="utf-8")
        (archive / "playlist-EVIL.m3u").write_text("x", encoding="utf-8")
        (archive / "notes.txt").write_text("x", encoding="utf-8")
        names = build_names(self.root, None)
        self.assertIn("archive/playlist-20261222-1500.m3u", names)
        self.assertNotIn("archive/playlist-EVIL.m3u", names)
        self.assertNotIn("archive/notes.txt", names)

    def test_version_file_is_allowlisted(self):
        from tools.stage_generated_files import ROOT_NAMES, build_names

        self._write_report([])
        self.assertIn("playlist-version.json", ROOT_NAMES)
        names = build_names(self.root, None)
        self.assertIn("playlist-version.json", names)

    def test_stable_playlist_is_allowlisted_for_main_and_indian(self):
        from tools.stage_generated_files import INDIAN_NAMES, ROOT_NAMES

        self.assertIn("playlist-stable.m3u", ROOT_NAMES)
        self.assertIn("playlist-stable.m3u", INDIAN_NAMES)

    def test_unsafe_profile_names_are_rejected(self):
        from tools.stage_generated_files import build_names

        for bad in ("../secret.m3u", "PROFILE.m3u", "profile-.m3u", "profile-x.m3u.bak"):
            with self.subTest(name=bad):
                self._write_report([bad])
                with self.assertRaises(ValueError):
                    build_names(self.root, None)

    def test_missing_report_fails_with_actionable_error(self):
        from tools import stage_generated_files

        previous = Path.cwd()
        os.chdir(self.root)
        self.addCleanup(os.chdir, previous)
        with redirect_stderr(io.StringIO()) as errors:
            self.assertEqual(stage_generated_files.main(), 1)
        self.assertIn("::error::Cannot stage generated files", errors.getvalue())

    def test_main_stages_only_existing_allowlisted_files(self):
        from tools import stage_generated_files

        self._write_report(["profile-smart-tv.m3u"])
        (self.root / "playlist.m3u").write_text("#EXTM3U\n", encoding="utf-8")
        (self.root / "profile-smart-tv.m3u").write_text("#EXTM3U\n", encoding="utf-8")
        (self.root / "manual.m3u").write_text("#EXTM3U\n", encoding="utf-8")
        previous = Path.cwd()
        os.chdir(self.root)
        self.addCleanup(os.chdir, previous)
        with (
            patch("tools.stage_generated_files.subprocess.run") as run,
            redirect_stdout(io.StringIO()),
        ):
            self.assertEqual(stage_generated_files.main(), 0)
        run.assert_called_once()
        staged = run.call_args.args[0]
        self.assertEqual(staged[:3], ["git", "add", "--"])
        self.assertIn("playlist.m3u", staged)
        self.assertIn("profile-smart-tv.m3u", staged)
        self.assertNotIn("manual.m3u", staged)
        self.assertNotIn("build_report.json", staged)
        self.assertNotIn("indian/playlist.m3u", staged)


class BuildStepSummaryTests(unittest.TestCase):
    def test_render_includes_status_mode_stages_and_quick_note(self):
        from tools.build_step_summary import render

        with tempfile.TemporaryDirectory() as tmp:
            run = Path(tmp) / "last_run.json"
            run.write_text(
                json.dumps(
                    {
                        "status": "published",
                        "mode": "normal",
                        "stage_seconds": {"collect": 12, "probe": 34},
                        "health_rechecked": False,
                    }
                ),
                encoding="utf-8",
            )
            text = render({"Main playlist": run})
        self.assertIn("## Main playlist build diagnostics", text)
        self.assertIn("Status: published | mode: normal", text)
        self.assertIn("- collect: 12s", text)
        self.assertIn("- probe: 34s", text)
        self.assertIn("Quick mode", text)

    def test_missing_run_file_renders_unknown_not_a_crash(self):
        from tools.build_step_summary import render

        text = render({"Indian playlist": Path("/nonexistent/last_run.json")})
        self.assertIn("Status: unknown | mode: unknown", text)

    def test_main_appends_to_step_summary_or_skips_without_it(self):
        from tools import build_step_summary

        with tempfile.TemporaryDirectory() as tmp:
            target = Path(tmp) / "summary.md"
            with (
                patch.dict("os.environ", {"GITHUB_STEP_SUMMARY": str(target)}),
                patch.object(build_step_summary, "RUNS", {}),
            ):
                self.assertEqual(build_step_summary.main(), 0)
            self.assertTrue(target.exists())
            with patch.dict("os.environ", {}, clear=True):
                with redirect_stdout(io.StringIO()) as out:
                    self.assertEqual(build_step_summary.main(), 0)
            self.assertIn("skipping", out.getvalue())


class PagesGuideStagingTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)

    def _source(self):
        source = self.root / ".cache/iptv/project-epg"
        source.mkdir(parents=True)
        return source

    def test_missing_guide_warns_without_creating_site(self):
        from tools.stage_pages_guide import stage

        with redirect_stdout(io.StringIO()) as out:
            self.assertFalse(stage(self.root))
        self.assertIn("No valid project EPG", out.getvalue())
        self.assertFalse((self.root / ".cache/pages-site").exists())

    def test_corrupt_guide_is_rejected_as_invalid(self):
        from tools.stage_pages_guide import stage

        self._source().joinpath("guide.xml.gz").write_bytes(b"not a gzip stream")
        with redirect_stdout(io.StringIO()) as out:
            self.assertFalse(stage(self.root))
        self.assertIn("No valid project EPG", out.getvalue())

    def test_matching_guide_coverage_and_indian_guide_are_staged(self):
        import gzip

        from iptv_builder.project_epg import file_digest
        from tools.stage_pages_guide import stage

        source = self._source()
        (source / "guide.xml.gz").write_bytes(gzip.compress(b"<tv></tv>"))
        (source / "indian-guide.xml.gz").write_bytes(gzip.compress(b"<tv></tv>"))
        (source / "coverage.json").write_text(
            json.dumps(
                {
                    "sha256": file_digest(source / "guide.xml.gz"),
                    "indian_sha256": file_digest(source / "indian-guide.xml.gz"),
                }
            ),
            encoding="utf-8",
        )
        with redirect_stdout(io.StringIO()):
            self.assertTrue(stage(self.root))
        site = self.root / ".cache/pages-site"
        self.assertTrue((site / "epg/guide.xml.gz").is_file())
        self.assertTrue((site / "epg/coverage.json").is_file())
        self.assertTrue((site / "indian/guide.xml.gz").is_file())

    def test_stale_coverage_report_is_omitted_but_guide_still_stages(self):
        import gzip

        from tools.stage_pages_guide import stage

        source = self._source()
        (source / "guide.xml.gz").write_bytes(gzip.compress(b"<tv></tv>"))
        (source / "coverage.json").write_text(
            json.dumps({"sha256": "stale-digest"}), encoding="utf-8"
        )
        with redirect_stdout(io.StringIO()) as out:
            self.assertTrue(stage(self.root))
        self.assertIn("omitting report", out.getvalue())
        site = self.root / ".cache/pages-site"
        self.assertTrue((site / "epg/guide.xml.gz").is_file())
        self.assertFalse((site / "epg/coverage.json").exists())


class PipelineGateTests(unittest.TestCase):
    NOW = datetime(2026, 12, 20, 14, 0, tzinfo=timezone.utc)

    def _decide(self, **overrides):
        from tools.pipeline_gate import decide

        defaults = {
            "mode": "normal",
            "force_check": False,
            "probes": [{"url": "u", "state": "ok", "etag": '"1"', "last_modified": None}],
            "local": {},
            "previous": {"sources": {"u": {"etag": '"1"', "last_modified": None}}, "local": {}},
            "last_run": {
                "status": "published",
                "mode": "normal",
                "generated_at": "2026-12-20T12:00:00+00:00",
            },
            "health_hours": 6.0,
            "now": self.NOW,
        }
        defaults.update(overrides)
        return decide(**defaults)

    def test_all_sources_dead_fails_fast(self):
        action, reason = self._decide(
            probes=[{"url": "a", "state": "dead"}, {"url": "b", "state": "dead"}]
        )
        self.assertEqual(action, "fail")
        self.assertIn("4xx", reason)

    def test_fresh_unchanged_inputs_skip(self):
        action, reason = self._decide()
        self.assertEqual(action, "skip")
        self.assertIn("fresh", reason)

    def test_force_full_and_quick_modes_never_skip(self):
        self.assertEqual(self._decide(force_check=True)[0], "proceed")
        self.assertEqual(self._decide(mode="full")[0], "proceed")
        self.assertEqual(self._decide(mode="quick")[0], "proceed")

    def test_changed_or_unverifiable_source_proceeds(self):
        changed = self._decide(
            previous={"sources": {"u": {"etag": '"old"', "last_modified": None}}, "local": {}}
        )
        self.assertEqual(changed[0], "proceed")
        self.assertIn("changed", changed[1])
        unknown = self._decide(
            probes=[{"url": "u", "state": "unknown", "etag": None, "last_modified": None}]
        )
        self.assertEqual(unknown[0], "proceed")
        no_validators = self._decide(
            probes=[{"url": "u", "state": "ok", "etag": None, "last_modified": None}]
        )
        self.assertEqual(no_validators[0], "proceed")

    def test_stale_or_unverified_previous_run_proceeds(self):
        stale = self._decide(now=self.NOW + timedelta(hours=7))
        self.assertEqual(stale[0], "proceed")
        self.assertIn("due", stale[1])
        failed = self._decide(last_run={"status": "failed", "mode": "normal",
                                        "generated_at": "2026-12-20T13:50:00+00:00"})
        self.assertEqual(failed[0], "proceed")
        quick = self._decide(last_run={"status": "published", "mode": "quick",
                                       "generated_at": "2026-12-20T13:50:00+00:00"})
        self.assertEqual(quick[0], "proceed")

    def test_local_change_and_missing_fingerprint_proceed(self):
        local = self._decide(local={"config.json": "abc"})
        self.assertEqual(local[0], "proceed")
        self.assertIn("local input", local[1])
        no_fingerprint = self._decide(previous={})
        self.assertEqual(no_fingerprint[0], "proceed")

    def test_partial_outage_neither_fails_nor_skips(self):
        probes = [
            {"url": "u", "state": "ok", "etag": '"1"', "last_modified": None},
            {"url": "v", "state": "dead"},
        ]
        action, _ = self._decide(probes=probes)
        self.assertEqual(action, "proceed")

    def test_probe_classifies_reachable_throttled_and_missing_sources(self):
        import io
        from urllib.error import HTTPError, URLError

        from tests.helpers import Response
        from tools.pipeline_gate import probe

        with patch(
            "tools.pipeline_gate.open_public_url",
            return_value=Response(b"", headers={"ETag": '"e1"'}),
        ):
            self.assertEqual(probe("https://ok.test/list.m3u")["state"], "ok")
        with patch(
            "tools.pipeline_gate.open_public_url",
            side_effect=HTTPError("https://x.test", 404, "gone", {}, io.BytesIO()),
        ):
            self.assertEqual(probe("https://x.test/list.m3u")["state"], "dead")
        with patch(
            "tools.pipeline_gate.open_public_url",
            side_effect=HTTPError("https://x.test", 429, "slow down", {}, io.BytesIO()),
        ):
            self.assertEqual(probe("https://x.test/list.m3u")["state"], "unknown")
        with patch(
            "tools.pipeline_gate.open_public_url", side_effect=URLError("offline")
        ):
            self.assertEqual(probe("https://x.test/list.m3u")["state"], "unknown")


class AutoCommitMessageTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)

    def test_stats_line_reports_channels_urls_and_unavailable(self):
        from tools.auto_commit_message import build_message

        (self.root / "build_report.json").write_text(
            json.dumps(
                {
                    "channels": 100,
                    "added": 3,
                    "removed": 1,
                    "changed_urls": 2,
                    "unavailable_links": [{"status": "timeout"}],
                }
            ),
            encoding="utf-8",
        )
        message = build_message(self.root)
        self.assertIn("main: 100 channels", message)
        self.assertIn("+3/-1", message)
        self.assertIn("url changes 2", message)
        self.assertIn("unavailable 1", message)
        self.assertNotIn("indian:", message)

    def test_missing_report_degrades_to_placeholder(self):
        from tools.auto_commit_message import build_message

        self.assertEqual(build_message(self.root), "main: stats unavailable")

    def test_indian_line_requires_a_successful_indian_build(self):
        from tools.auto_commit_message import build_message

        (self.root / "build_report.json").write_text(
            json.dumps({"channels": 10}), encoding="utf-8"
        )
        (self.root / "indian").mkdir()
        (self.root / "indian/build_report.json").write_text(
            json.dumps({"channels": 40, "added": 2, "removed": 0}), encoding="utf-8"
        )
        with patch.dict(os.environ, {"INDIAN_BUILD_OUTCOME": "success"}):
            message = build_message(self.root)
        self.assertIn("indian: 40 channels", message)
        with patch.dict(os.environ, {"INDIAN_BUILD_OUTCOME": "failure"}):
            message = build_message(self.root)
        self.assertNotIn("indian:", message)


class MetricsHistoryTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)

    @staticmethod
    def _run(**overrides):
        run = {
            "status": "published",
            "mode": "normal",
            "generated_at": "2026-12-20T12:00:00+00:00",
            "channels": 100,
            "epg": {"enabled": True, "covered": 50},
            "stage_seconds": {"collect": 100.0},
            "unavailable_links": [{}, {}],
        }
        run.update(overrides)
        return run

    def _seed(self, entries):
        path = self.root / ".cache/iptv/metrics-history.jsonl"
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(
            "\n".join(json.dumps(item, ensure_ascii=False) for item in entries) + "\n",
            encoding="utf-8",
        )

    def _record(self):
        # Capture stdout so ::warning:: markers never leak into CI annotations.
        from tools.metrics_history import record

        with redirect_stdout(io.StringIO()):
            return record(self.root)

    def test_record_appends_entry_with_derived_fields(self):
        from tools.metrics_history import load_history

        (self.root / ".cache/iptv").mkdir(parents=True)
        (self.root / ".cache/iptv/last_run.json").write_text(
            json.dumps(self._run()), encoding="utf-8"
        )
        self.assertEqual(self._record(), [])
        history = load_history(self.root / ".cache/iptv/metrics-history.jsonl")
        self.assertEqual(len(history), 1)
        self.assertEqual(history[0]["channels"], 100)
        self.assertEqual(history[0]["epg_pct"], 50.0)
        self.assertEqual(history[0]["unavailable"], 2)
        self.assertEqual(history[0]["duration"], 100.0)

    def test_failed_runs_are_not_recorded_and_alert_is_cleared(self):
        from tools.metrics_history import load_history

        (self.root / ".cache/iptv").mkdir(parents=True)
        (self.root / ".cache/iptv/metrics-alert.txt").write_text("stale\n", encoding="utf-8")
        (self.root / ".cache/iptv/last_run.json").write_text(
            json.dumps(self._run(status="failed")), encoding="utf-8"
        )
        self._record()
        history = load_history(self.root / ".cache/iptv/metrics-history.jsonl")
        self.assertEqual(history, [])
        self.assertFalse((self.root / ".cache/iptv/metrics-alert.txt").exists())

    def test_duplicate_run_timestamp_is_recorded_once(self):
        from tools.metrics_history import load_history

        (self.root / ".cache/iptv").mkdir(parents=True, exist_ok=True)
        (self.root / ".cache/iptv/last_run.json").write_text(
            json.dumps(self._run()), encoding="utf-8"
        )
        self._record()
        self._record()
        history = load_history(self.root / ".cache/iptv/metrics-history.jsonl")
        self.assertEqual(len(history), 1)

    def test_duration_regression_raises_a_warning(self):
        from tools.metrics_history import entry_from_run, load_history

        self._seed(
            [
                entry_from_run(
                    self._run(
                        generated_at=f"2026-12-1{day}T12:00:00+00:00",
                        stage_seconds={"collect": 100.0},
                    )
                )
                for day in range(5)
            ]
        )
        (self.root / ".cache/iptv").mkdir(parents=True, exist_ok=True)
        (self.root / ".cache/iptv/last_run.json").write_text(
            json.dumps(self._run(generated_at="2026-12-20T12:00:00+00:00",
                                 stage_seconds={"collect": 150.0})),
            encoding="utf-8",
        )
        warnings = self._record()
        self.assertEqual(len(warnings), 1)
        self.assertIn("150", warnings[0])
        self.assertTrue((self.root / ".cache/iptv/metrics-alert.txt").is_file())
        self.assertEqual(len(load_history(self.root / ".cache/iptv/metrics-history.jsonl")), 6)

    def test_epg_drop_beyond_ten_points_raises_a_warning(self):
        from tools.metrics_history import entry_from_run

        self._seed(
            [entry_from_run(self._run(generated_at="2026-12-19T12:00:00+00:00"))]
        )  # 50%
        (self.root / ".cache/iptv").mkdir(parents=True, exist_ok=True)
        (self.root / ".cache/iptv/last_run.json").write_text(
            json.dumps(self._run(generated_at="2026-12-20T12:00:00+00:00",
                                 epg={"enabled": True, "covered": 30})),
            encoding="utf-8",
        )
        warnings = self._record()
        self.assertEqual(len(warnings), 1)
        self.assertIn("EPG", warnings[0])

    def test_normal_variation_produces_no_warning(self):
        from tools.metrics_history import entry_from_run

        self._seed(
            [entry_from_run(self._run(generated_at="2026-12-19T12:00:00+00:00"))]
        )
        (self.root / ".cache/iptv").mkdir(parents=True, exist_ok=True)
        (self.root / ".cache/iptv/last_run.json").write_text(
            json.dumps(self._run(generated_at="2026-12-20T12:00:00+00:00",
                                 epg={"enabled": True, "covered": 48})),
            encoding="utf-8",
        )
        self.assertEqual(self._record(), [])
        self.assertFalse((self.root / ".cache/iptv/metrics-alert.txt").exists())

    def test_digest_text_compares_both_windows(self):
        from tools.metrics_history import digest_text

        now = datetime(2026, 12, 20, 12, 0, tzinfo=timezone.utc)
        history = [
            self._run(generated_at=(now - timedelta(days=1)).isoformat(), channels=100),
            self._run(generated_at=(now - timedelta(days=10)).isoformat(), channels=90),
        ]
        text = digest_text(history, now, "owner/repo", "7")
        self.assertIn("دیجست هفتگی", text)
        self.assertIn("اجراها: 1", text)
        self.assertIn("میانگین کانال‌ها: 100", text)
        self.assertIn("↑", text)
        self.assertIn("https://github.com/owner/repo/actions/runs/7", text)


class RevertPublicationTests(unittest.TestCase):
    AUTO = "Auto-update playlist 2026-12-20"

    def test_subject_matching_is_strict(self):
        from tools.revert_stale_publication import subject_matches

        self.assertTrue(subject_matches(self.AUTO))
        self.assertFalse(subject_matches("Merge pull request #99 from x/y"))
        self.assertFalse(subject_matches("Auto-update playlist"))
        self.assertFalse(subject_matches(self.AUTO + " extra"))

    def test_decide_action_priority(self):
        from tools.revert_stale_publication import decide_action

        self.assertEqual(decide_action("abc", "abc", self.AUTO), "revert")
        self.assertEqual(decide_action("xyz", "abc", self.AUTO), "superseded")
        self.assertEqual(decide_action("abc", "", self.AUTO), "superseded")
        self.assertEqual(decide_action("abc", "abc", "manual fix"), "not-auto")

    def _run_main(self, remote, expected, subject, fetch_rc=0):
        from tools import revert_stale_publication as rev

        calls = []

        def fake_git(*args):
            calls.append(args)
            if args[0] == "fetch":
                return subprocess.CompletedProcess(args, fetch_rc, "", "boom")
            if args[:2] == ("rev-parse", "FETCH_HEAD"):
                return subprocess.CompletedProcess(args, 0, remote + "\n", "")
            if args[0] == "log":
                return subprocess.CompletedProcess(args, 0, subject + "\n", "")
            return subprocess.CompletedProcess(args, 0, "", "")

        with (
            patch.object(rev, "git", side_effect=fake_git),
            patch.dict(os.environ, {"EXPECTED_HEAD": expected}, clear=True),
            redirect_stdout(io.StringIO()),
            redirect_stderr(io.StringIO()),
        ):
            result = rev.main()
        return result, [args[0] for args in calls]

    def test_superseded_main_is_left_untouched(self):
        result, calls = self._run_main("xyz", "abc", self.AUTO)
        self.assertEqual(result, 0)
        self.assertEqual(calls, ["fetch", "rev-parse", "log"])

    def test_non_auto_commit_is_never_reverted(self):
        result, calls = self._run_main("abc", "abc", "manual fix")
        self.assertEqual(result, 1)
        self.assertNotIn("revert", calls)
        self.assertNotIn("push", calls)

    def test_matching_auto_update_is_reverted_and_pushed(self):
        result, calls = self._run_main("abc", "abc", self.AUTO)
        self.assertEqual(result, 0)
        for expected in ("checkout", "revert", "push"):
            self.assertIn(expected, calls)

    def test_missing_expected_head_fails_closed(self):
        from tools import revert_stale_publication as rev

        with (
            patch.object(rev, "git") as git,
            patch.dict(os.environ, {}, clear=True),
            redirect_stderr(io.StringIO()),
        ):
            self.assertEqual(rev.main(), 1)
        git.assert_not_called()


if __name__ == "__main__":
    unittest.main()
