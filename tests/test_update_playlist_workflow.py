"""Offline contract and dry-run coverage for the Update playlist workflow."""

import io
import json
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path
from unittest.mock import patch

import build_indian
import build_playlist
from tests.helpers import ROOT


class UpdatePlaylistWorkflowContractTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.workflow = (ROOT / ".github/workflows/main.yml").read_text(encoding="utf-8")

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
        self.assertIn("profile-[a-z0-9][a-z0-9-]{0,39}\\.m3u", commit_block)
        self.assertIn('Path(name).is_file()', commit_block)
        self.assertNotRegex(commit_block, r"git\s+add\s+(?:\.|-A)\b")
        self.assertLess(
            commit_block.index("git fetch origin main"),
            commit_block.index("git push origin HEAD:main"),
        )

    def test_indian_build_mirrors_modes_playback_validation_and_allowlisted_outputs(self):
        indian_block = self.workflow.split("- name: Build and verify separate Indian playlist", 1)[1].split(
            "- name: Restore independent guide", 1
        )[0]
        self.assertIn("continue-on-error: true", indian_block)
        self.assertIn('BUILD_MODE: ${{ inputs.mode }}', indian_block)
        self.assertIn('PLAYBACK_CHECKS: ${{ steps.playback.outputs.enabled }}', indian_block)
        self.assertIn('--mode "${BUILD_MODE:-normal}"', indian_block)
        self.assertIn('args+=(--force-check)', indian_block)
        self.assertIn('args+=(--playback-checks)', indian_block)
        self.assertIn('verify_manifest(Path("indian"))', indian_block)
        self.assertNotIn("if: inputs.mode != 'quick'", indian_block)

        commit_block = self.workflow.split(
            "- name: Commit and push generated files only", 1
        )[1].split("- name: Stage Pages", 1)[0]
        for name in (
            '"movies.m3u"', '"music.m3u"', '"favorites.m3u"',
            '"build_summary.json"', '"publication.json"',
        ):
            self.assertIn(name, commit_block)
        self.assertIn('os.environ.get("INDIAN_BUILD_OUTCOME") == "success"', commit_block)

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


if __name__ == "__main__":
    unittest.main()
