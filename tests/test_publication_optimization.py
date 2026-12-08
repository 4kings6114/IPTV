"""Offline regression coverage for fast mode and coherent rollback."""

import json
import shutil
import tempfile
import unittest
from pathlib import Path

from iptv_builder.publication import archive_release, restore_release, verify_manifest
from iptv_builder.quick_refresh import refresh
from iptv_builder.site import stage_site


class PublicationOptimizationTests(unittest.TestCase):
    def test_quick_refresh_and_pages_preserve_health_timestamp(self):
        source = Path(__file__).resolve().parents[1]
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp) / "root"
            root.mkdir()
            for path in source.glob("*.m3u"):
                shutil.copy(path, root / path.name)
            shutil.copy(source / "build_summary.json", root / "build_summary.json")
            stamp = json.loads((root / "build_summary.json").read_text())["generated_at"]
            before = (root / "playlist.m3u").read_text()
            refresh(root)
            self.assertEqual(
                json.loads((root / "build_summary.json").read_text())["generated_at"], stamp
            )
            verify_manifest(root)
            stage_site(root, root / ".cache/iptv/last_run.json", Path(temp) / "site")
            self.assertEqual((root / "playlist.m3u").read_text(), before)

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
