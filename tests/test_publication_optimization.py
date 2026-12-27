"""Offline regression coverage for fast mode and coherent rollback."""

import json
import shutil
import tempfile
import unittest
from pathlib import Path

from iptv_builder.icons import ICON_BASE_URL
from iptv_builder.m3u import parse
from iptv_builder.publication import (
    archive_release,
    restore_release,
    verify_manifest,
    write_manifest,
)
from iptv_builder.quick_refresh import refresh
from iptv_builder.site import stage_site


class PublicationOptimizationTests(unittest.TestCase):
    def test_manifest_artifacts_cover_non_playlist_files_and_verify(self):
        source = Path(__file__).resolve().parents[1]
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp) / "root"
            (root / "epg").mkdir(parents=True)
            shutil.copy(source / "playlist.m3u", root / "playlist.m3u")
            summary_body = b'{"channels": 1}\n'
            (root / "build_summary.json").write_bytes(summary_body)
            (root / "epg" / "guide.xml.gz").write_bytes(b"not-a-real-guide")
            (root / "epg" / "guide-2026-12-26.xml.gz").write_bytes(b"day-guide")

            manifest = write_manifest(root)
            artifacts = manifest["artifacts"]
            self.assertEqual(artifacts["build_summary.json"]["bytes"], len(summary_body))
            self.assertEqual(artifacts["epg/guide.xml.gz"]["bytes"], len(b"not-a-real-guide"))
            self.assertIn("epg/guide-2026-12-26.xml.gz", artifacts)
            self.assertNotIn("channels", artifacts["epg/guide.xml.gz"])
            verify_manifest(root)

            # Tampering with an artifact body must be detected.
            (root / "epg" / "guide.xml.gz").write_bytes(b"tampered!")
            with self.assertRaises(ValueError):
                verify_manifest(root)

    def test_refresh_manifest_artifacts_recomputes_revision_after_staging(self):
        from iptv_builder.publication import refresh_manifest_artifacts

        source = Path(__file__).resolve().parents[1]
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp) / "site"
            (root / "epg").mkdir(parents=True)
            shutil.copy(source / "playlist.m3u", root / "playlist.m3u")
            manifest = write_manifest(root)
            self.assertNotIn("artifacts", manifest)

            # Guide files are staged after the manifest was first written.
            (root / "epg" / "guide.xml.gz").write_bytes(b"staged-guide")
            refreshed = refresh_manifest_artifacts(root)
            self.assertIsNotNone(refreshed)
            self.assertIn("epg/guide.xml.gz", refreshed["artifacts"])
            self.assertEqual(refreshed["files"], manifest["files"])
            verify_manifest(root)

    def test_quick_refresh_and_pages_preserve_health_timestamp(self):
        source = Path(__file__).resolve().parents[1]
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp) / "root"
            root.mkdir()
            for path in source.glob("*.m3u"):
                shutil.copy(path, root / path.name)
            shutil.copy(source / "build_summary.json", root / "build_summary.json")
            shutil.copy(source / "build_stats.txt", root / "build_stats.txt")
            initial_summary = json.loads((root / "build_summary.json").read_text())
            stamp = initial_summary["generated_at"]
            as_of_channel_count = initial_summary.get("epg", {}).get(
                "as_of_channels", initial_summary["channels"]
            )
            refresh(root)
            refreshed = (root / "playlist.m3u").read_text()
            summary = json.loads((root / "build_summary.json").read_text())
            self.assertEqual(summary["generated_at"], stamp)
            self.assertEqual(summary["channels"], len(parse(refreshed)))
            self.assertEqual(len(summary["channel_catalog"]), len(parse(refreshed)))
            self.assertEqual(sum(summary["groups"].values()), len(parse(refreshed)))
            self.assertTrue(summary["epg"]["stale"])
            self.assertEqual(summary["epg"]["as_of_channels"], as_of_channel_count)
            stats = (root / "build_stats.txt").read_text()
            self.assertIn(f"OK: {len(parse(refreshed))} channels", stats)
            self.assertIn("Last full-build EPG:", stats)
            self.assertIn("not rechecked", stats)
            verify_manifest(root)
            stage_site(root, root / ".cache/iptv/last_run.json", Path(temp) / "site")
            self.assertEqual((root / "playlist.m3u").read_text(), refreshed)
            html = (Path(temp) / "site" / "index.html").read_text(encoding="utf-8")
            self.assertIn("پوشش EPG آخرین اجرای کامل", html)
            self.assertIn("بررسی تازه نشده", html)
            merged = [
                channel
                for channel in parse(refreshed)
                if channel.group == "فیلم وسریال انگلیسی-سایر"
                and channel.attrs.get("tvg-logo", "").startswith(ICON_BASE_URL + "/")
            ]
            self.assertTrue(
                all(
                    channel.attrs["tvg-logo"] == ICON_BASE_URL + "/movies.png"
                    for channel in merged
                )
            )

    def test_quick_refresh_preserves_full_report_and_updates_editor_m3u_category(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            url = "https://stream.example/live.m3u8"
            group = "Movies - Classic"
            stale_logo = f"{ICON_BASE_URL}/classic.png"
            playlist = (
                "#EXTM3U\n"
                f'#EXTINF:-1 tvg-id="Fixture.us" tvg-logo="{stale_logo}" group-title="{group}",Fixture\n'
                f"{url}\n"
            )
            (root / "playlist.m3u").write_text(playlist, encoding="utf-8")
            report = {
                "schema_version": 2,
                "generated_at": "2026-01-01T00:00:00Z",
                "channels": 1,
                "channel_catalog": [
                    {"identity": "id:fixture.us", "name": "Fixture", "group": group, "url": url},
                    {
                        "identity": "id:private.us",
                        "name": "Private",
                        "group": group,
                        "url": "https://stream.example/private?token=private-value",
                    },
                ],
                "unavailable_links": [
                    {"name": "Unavailable", "url": "https://stream.example/old?token=private-value"}
                ],
                "editor": {
                    "channels": [
                        {
                            "identity": "id:fixture.us",
                            "group": group,
                            "m3u": (
                                f'#EXTINF:-1 tvg-id="Fixture.us" tvg-logo="{stale_logo}" '
                                f'group-title="{group}",Fixture\n{url}\n'
                            ),
                        },
                        {
                            "identity": "id:private.us",
                            "group": group,
                            "m3u": (
                                '#EXTINF:-1 tvg-id="Private.us",Private\n'
                                "https://stream.example/private?token=private-value\n"
                            ),
                        },
                    ]
                },
                "personalization": {"managed_files": []},
            }
            summary = {
                "generated_at": report["generated_at"],
                "channels": 1,
                "groups": {group: 1},
                "personalization": {"managed_files": []},
            }
            (root / "build_report.json").write_text(json.dumps(report), encoding="utf-8")
            (root / "build_summary.json").write_text(json.dumps(summary), encoding="utf-8")

            refresh(root)

            saved = json.loads((root / "build_report.json").read_text(encoding="utf-8"))
            saved_summary = json.loads((root / "build_summary.json").read_text(encoding="utf-8"))
            saved_text = (root / "build_report.json").read_text(encoding="utf-8")
            self.assertNotIn("private-value", saved_text)
            self.assertEqual(saved["schema_version"], 2)
            self.assertEqual(len(saved["channel_catalog"]), 1)
            self.assertEqual(len(saved["editor"]["channels"]), 1)
            self.assertEqual(saved["channel_catalog"][0]["url"], url)
            self.assertEqual(saved_summary["generated_at"], report["generated_at"])
            editor_row = saved["editor"]["channels"][0]
            main_channel = parse((root / "playlist.m3u").read_text(encoding="utf-8"))[0]
            published_group = main_channel.group
            self.assertEqual(saved_summary["groups"], {published_group: 1})
            self.assertEqual(editor_row["group"], published_group)
            self.assertEqual(main_channel.attrs["tvg-logo"], ICON_BASE_URL + "/movies.png")
            editor_channel = parse(editor_row["m3u"])[0]
            self.assertEqual(editor_channel.group, editor_row["group"])
            self.assertEqual(editor_channel.attrs["tvg-logo"], ICON_BASE_URL + "/movies.png")
            staged = Path(temp) / "pages-site"
            stage_site(root, root / ".cache/iptv/last_run.json", staged)
            html = (staged / "index.html").read_text(encoding="utf-8")
            self.assertIn("id:fixture.us", html)
            self.assertIn(published_group, html)

    def test_quick_refresh_seeds_an_independent_report_from_playlist_and_stats(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            playlist = (
                "#EXTM3U\n"
                '#EXTINF:-1 tvg-id="One.in" group-title="فیلم هندی",One\n'
                "https://stream.example/one.m3u8\n"
                '#EXTINF:-1 tvg-id="Two.in" group-title="موزیک هندی",Two\n'
                "https://stream.example/two.m3u8\n"
            )
            (root / "playlist.m3u").write_text(playlist, encoding="utf-8")
            (root / "build_stats.txt").write_text(
                "OK: 2 channels\nEPG: 1/2 covered (50.0%) | Missing: 1 | Rewritten IDs: 0\n"
                "Published: 2026-12-01T00:00:00Z\n",
                encoding="utf-8",
            )

            result = refresh(
                root, split_map={"movies.m3u": {"فیلم هندی"}, "music.m3u": {"موزیک هندی"}}
            )

            summary = json.loads((root / "build_summary.json").read_text(encoding="utf-8"))
            self.assertEqual(result["channels"], 2)
            self.assertEqual(summary["channels"], 2)
            self.assertEqual(len(summary["channel_catalog"]), 2)
            self.assertEqual(summary["epg"]["as_of_channels"], 2)
            self.assertTrue(summary["epg"]["stale"])
            self.assertIn("Last full-build EPG:", (root / "build_stats.txt").read_text())
            verify_manifest(root)

    def test_snapshot_tamper_and_explicit_restore(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            playlist = '#EXTM3U\n#EXTINF:-1 tvg-id="x" group-title="Example",Example\nhttps://example.com/a.m3u8\n'
            (root / "playlist.m3u").write_text(playlist)
            snapshot = archive_release(root)
            (root / "playlist.m3u").write_text("broken")
            with self.assertRaises(ValueError):
                verify_manifest(root)
            restore_release(root, snapshot)
            self.assertEqual((root / "playlist.m3u").read_text(), "broken")
            restore_release(root, snapshot, dry_run=False)
            self.assertEqual((root / "playlist.m3u").read_text(), playlist)
            verify_manifest(root)

    def test_restore_release_writes_staged_files_as_utf8(self):
        """Non-ASCII playlists must round-trip regardless of the OS locale encoding."""
        playlist = (
            '#EXTM3U\n#EXTINF:-1 tvg-id="x" group-title="فارسی - تلویزیون",شبکهٔ آزمایشی\n'
            "https://example.com/a.m3u8\n"
        )
        original_write_text = Path.write_text

        def utf8_required(self, data, *args, **kwargs):
            if not kwargs.get("encoding") and len(args) < 1:
                raise AssertionError("write_text without explicit encoding breaks Windows restores")
            return original_write_text(self, data, *args, **kwargs)

        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            (root / "playlist.m3u").write_text(playlist, encoding="utf-8")
            snapshot = archive_release(root)
            (root / "playlist.m3u").write_text("broken", encoding="utf-8")
            Path.write_text = utf8_required
            try:
                restore_release(root, snapshot, dry_run=False)
            finally:
                Path.write_text = original_write_text
            self.assertEqual((root / "playlist.m3u").read_text(encoding="utf-8"), playlist)
            verify_manifest(root)


class StageBudgetTests(unittest.TestCase):
    def test_stage_timeout_restores_parent_deadline(self):
        import time
        from types import SimpleNamespace

        from iptv_builder import budget

        with budget.build_budget(SimpleNamespace(max_seconds=60, max_http_bytes=100)) as active:
            with self.assertRaises(budget.BudgetExceeded):
                with budget.stage("sources", 10):
                    active.stage_deadline = time.monotonic() - 1
                    budget.check()
            self.assertIsNone(active.stage_deadline)
            budget.check()

    def test_invalid_maintenance_guide_cannot_replace_good_cache(self):
        from iptv_builder.maintenance import promote

        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            source = root / ".cache/maintenance/project-epg"
            target = root / ".cache/iptv/project-epg"
            source.mkdir(parents=True)
            target.mkdir(parents=True)
            (source / "guide.xml.gz").write_bytes(b"bad")
            (source / "coverage.json").write_text('{"sha256":"wrong"}')
            (target / "guide.xml.gz").write_bytes(b"last-good")
            promote(root)
            self.assertEqual((target / "guide.xml.gz").read_bytes(), b"last-good")
