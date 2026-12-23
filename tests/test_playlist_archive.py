"""Offline coverage for the dated playlist archive snapshot tool."""

import json
import os
import tempfile
import unittest
from datetime import datetime, timezone
from pathlib import Path

from tools.playlist_archive import main, snapshot, write_version_file


class PlaylistArchiveTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.source = self.root / "playlist.m3u"
        self.source.write_text("#EXTM3U\ncontent\n", encoding="utf-8")
        self.archive = self.root / "archive"

    def test_snapshot_uses_utc_timestamp_and_copies_content(self):
        now = datetime(2026, 12, 22, 15, 0, tzinfo=timezone.utc)
        target = snapshot(self.source, self.archive, keep=30, now=now)
        self.assertEqual(target.name, "playlist-20261222-1500.m3u")
        self.assertEqual(target.read_text(encoding="utf-8"), self.source.read_text(encoding="utf-8"))

    def test_snapshot_prunes_oldest_beyond_keep(self):
        self.archive.mkdir()
        for day in range(1, 6):
            (self.archive / f"playlist-202611{day:02d}-0300.m3u").write_text(
                f"old-{day}", encoding="utf-8"
            )
        now = datetime(2026, 12, 22, 15, 0, tzinfo=timezone.utc)
        snapshot(self.source, self.archive, keep=3, now=now)
        remaining = sorted(path.name for path in self.archive.iterdir())
        self.assertEqual(
            remaining,
            ["playlist-20261104-0300.m3u", "playlist-20261105-0300.m3u", "playlist-20261222-1500.m3u"],
        )
        # A malformed sibling never counts toward the archive.
        (self.archive / "playlist-EVIL.m3u").write_text("x", encoding="utf-8")
        snapshot(self.source, self.archive, keep=3, now=now)
        self.assertNotIn(
            "playlist-EVIL.m3u", [path.name for path in self.archive.iterdir() if path.name != "playlist-EVIL.m3u"]
        )

    def test_missing_source_returns_none(self):
        self.assertIsNone(snapshot(self.root / "absent.m3u", self.archive))

    def test_write_version_file_records_dated_archive_revision_and_channels(self):
        (self.root / "publication.json").write_text(
            json.dumps({"revision": "deadbeef", "files": {}, "schema_version": 1}), encoding="utf-8"
        )
        (self.root / "build_summary.json").write_text(
            json.dumps({"channels": 2, "generated_at": "2026-12-22T20:45:00+00:00"}), encoding="utf-8"
        )
        now = datetime(2026, 12, 22, 16, 40, tzinfo=timezone.utc)
        target = snapshot(self.source, self.archive, keep=30, now=now)
        version_path = write_version_file(self.root, target, self.source, now=now)
        data = json.loads(version_path.read_text(encoding="utf-8"))
        self.assertEqual(data["archive"], "archive/playlist-20261222-1640.m3u")
        self.assertEqual(data["revision"], "deadbeef")
        self.assertEqual(data["channels"], 2)
        self.assertEqual(data["generated_at"], "2026-12-22T16:40:00Z")
        self.assertEqual(data["playlist"], "playlist.m3u")
        self.assertIn(data["commit"], {"local", os.environ.get("GITHUB_SHA", "local")})

    def test_write_version_file_falls_back_to_line_count_without_summary(self):
        now = datetime(2026, 12, 22, 16, 40, tzinfo=timezone.utc)
        target = snapshot(self.source, self.archive, keep=30, now=now)
        version_path = write_version_file(self.root, target, self.source, now=now)
        data = json.loads(version_path.read_text(encoding="utf-8"))
        self.assertEqual(data["channels"], 0)

    def test_keep_must_be_positive(self):
        with self.assertRaises(ValueError):
            snapshot(self.source, self.archive, keep=0)

    def test_cli_reports_success_and_missing_source(self):
        self.assertEqual(main(["--source", str(self.source), "--dir", str(self.archive)]), 0)
        self.assertTrue((self.archive).is_dir())
        self.assertEqual(
            main(["--source", str(self.root / "absent.m3u"), "--dir", str(self.archive)]), 1
        )


if __name__ == "__main__":
    unittest.main()
