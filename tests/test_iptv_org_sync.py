"""iptv-org database sync: fast closed-channel removal + official logo enrichment."""

import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from iptv_builder.iptv_org import _parse_channels, _parse_closed, sync_iptv_org
from tests.helpers import channel, settings

CLOSED_DOC = json.dumps([{"id": "GoneTV.ir", "closed": "2026-01-01"}, {"id": "Other.ar"}]).encode()
CHANNELS_DOC = json.dumps(
    [
        {"id": "GoneTV.ir", "name": "Gone TV", "logo": "https://logo.example/gone.png"},
        {"id": "NewsTV.ir", "name": "News TV", "logo": "https://logo.example/news.png"},
        {"id": "NoLogo.ir", "name": "No Logo", "logo": "http://insecure.example/x.png"},
    ]
).encode()


class ParseTests(unittest.TestCase):
    def test_closed_ids_are_normalized_casefolded(self):
        self.assertEqual(_parse_closed(CLOSED_DOC), {"ids": ["gonetv.ir", "other.ar"]})

    def test_only_https_logos_are_kept(self):
        self.assertEqual(_parse_channels(CHANNELS_DOC), {"logos": {"gonetv.ir": "https://logo.example/gone.png", "newstv.ir": "https://logo.example/news.png"}})

    def test_malformed_documents_raise(self):
        with self.assertRaises(ValueError):
            _parse_closed(b'{"not": "a list"}')
        with self.assertRaises(ValueError):
            _parse_channels(b'{"not": "a list"}')
        # lists of junk items are tolerated (fail-open), not errors
        self.assertEqual(_parse_channels(b"[1, 2, 3]"), {"logos": {}})
        self.assertEqual(_parse_closed(b"[1, 2, 3]"), {"ids": []})


class SyncTests(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.cache = Path(self._tmp.name)

    def tearDown(self):
        self._tmp.cleanup()

    def test_disabled_is_noop(self):
        report, closed, logos = sync_iptv_org(settings(), self.cache)
        self.assertFalse(report["enabled"])
        self.assertEqual((closed, logos), (set(), {}))

    def test_fetch_failures_are_fail_open_and_reported(self):
        st = settings(sync_iptv_org=True)
        with patch("iptv_builder.iptv_org.fetch_resource", side_effect=RuntimeError("network down")):
            report, closed, logos = sync_iptv_org(st, self.cache)
        self.assertTrue(report["enabled"])
        self.assertEqual((closed, logos), (set(), {}))
        self.assertIn("closed_error", report)
        self.assertIn("channels_error", report)

    def test_successful_fetch_returns_both_documents(self):
        st = settings(sync_iptv_org=True)
        def fake_fetch(url, namespace, settings, cache_dir, parser, max_bytes):
            return parser(CLOSED_DOC if "closed" in namespace else CHANNELS_DOC)
        with patch("iptv_builder.iptv_org.fetch_resource", side_effect=fake_fetch):
            report, closed, logos = sync_iptv_org(st, self.cache)
        self.assertEqual(report["fetched"], ["closed", "channels"])
        self.assertEqual(closed, {"gonetv.ir", "other.ar"})
        self.assertEqual(logos["newstv.ir"], "https://logo.example/news.png")


class BuildIntegrationTests(unittest.TestCase):
    def _build_with_docs(self, channels, closed_doc, channels_doc):
        import io
        from contextlib import redirect_stdout

        from iptv_builder.builder import run_build
        from iptv_builder.config import Source
        from iptv_builder.health import ProbeResult
        from iptv_builder.m3u import render_m3u
        from iptv_builder.sources import SourceResult

        src = Source("https://source.test/playlist", country="us")
        cfg = settings(extra_sources=(src,), max_drop_ratio=1, sync_iptv_org=True)

        def fake_fetch(url, namespace, settings, cache_dir, parser, max_bytes):
            body = closed_doc if "closed" in namespace else channels_doc
            return parser(body)

        def checks(candidates, settings, previous, priority_ids=None):
            return {item.probe_key: ProbeResult("healthy", "fixture") for item in candidates}

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            with (
                patch("iptv_builder.builder.fetch_sources", return_value=[SourceResult(src, render_m3u(channels), "fresh")]),
                patch("iptv_builder.builder.check_candidates", side_effect=checks),
                patch("iptv_builder.iptv_org.fetch_resource", side_effect=fake_fetch),
                redirect_stdout(io.StringIO()),
            ):
                result = run_build(cfg, root)
            playlist = (root / "playlist.m3u").read_text(encoding="utf-8")
            return result, playlist

    def test_closed_channel_is_removed_and_missing_logo_is_enriched(self):
        gone = channel(name="Gone TV", tvg_id="GoneTV.ir", url="https://s.test/gone")
        news = channel(name="News TV", tvg_id="NewsTV.ir", url="https://s.test/news")
        # کانال‌های بدون لوگو: ensure_logos در انتها fallback می‌گذارد؛ لوگوی رسمی باید بنشیند
        result, playlist = self._build_with_docs([gone, news], CLOSED_DOC, CHANNELS_DOC)
        self.assertEqual(result["iptv_org"]["closed_removed"], 1)
        self.assertEqual(result["iptv_org"]["logos_added"], 1)
        self.assertNotIn("Gone TV", playlist)
        self.assertIn("https://logo.example/news.png", playlist)

    def test_manual_channels_survive_closed_removal(self):
        import io
        from contextlib import redirect_stdout

        from iptv_builder.builder import run_build
        from iptv_builder.config import Source
        from iptv_builder.health import ProbeResult
        from iptv_builder.m3u import render_m3u
        from iptv_builder.sources import SourceResult

        src = Source("https://source.test/playlist", country="us")
        cfg = settings(extra_sources=(src,), max_drop_ratio=1, sync_iptv_org=True)
        news = channel(name="News TV", tvg_id="NewsTV.ir", url="https://s.test/news")

        def fake_fetch(url, namespace, settings, cache_dir, parser, max_bytes):
            return parser(CLOSED_DOC if "closed" in namespace else CHANNELS_DOC)

        def checks(candidates, settings, previous, priority_ids=None):
            return {item.probe_key: ProbeResult("healthy", "fixture") for item in candidates}

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            input_dir = root / "input"
            input_dir.mkdir(parents=True)
            # a real manual.m3u whose tvg-id is listed closed upstream
            (input_dir / "manual.m3u").write_text(
                '#EXTM3U\n#EXTINF:-1 tvg-id="GoneTV.ir",My Manual\nhttps://s.test/manual\n',
                encoding="utf-8",
            )
            with (
                patch("iptv_builder.builder.fetch_sources", return_value=[SourceResult(src, render_m3u([news]), "fresh")]),
                patch("iptv_builder.builder.check_candidates", side_effect=checks),
                patch("iptv_builder.iptv_org.fetch_resource", side_effect=fake_fetch),
                redirect_stdout(io.StringIO()),
            ):
                run_build(cfg, root, input_dir=input_dir)
            playlist = (root / "playlist.m3u").read_text(encoding="utf-8")
        self.assertIn("My Manual", playlist)

    def test_data_that_would_empty_the_pool_is_ignored(self):
        only = channel(name="Gone TV", tvg_id="GoneTV.ir", url="https://s.test/gone")
        result, playlist = self._build_with_docs([only], CLOSED_DOC, CHANNELS_DOC)
        self.assertIn("Gone TV", playlist)  # fail-open: never empty the playlist

    def test_dashboard_telegram_and_main_config(self):
        from iptv_builder.dashboard import render_dashboard
        from iptv_builder.telegram import message_text
        report = {
            "channels": 5,
            "added": 0,
            "removed": 1,
            "iptv_org": {"enabled": True, "fetched": ["closed", "channels"], "closed_removed": 2, "logos_added": 7},
        }
        html = render_dashboard(dict(report, channel_catalog=[]))
        self.assertIn("همگام‌سازی iptv-org", html)
        text = message_text(report, "o/r", "1", changed=True)
        self.assertIn("حذف کانال‌های تعطیل‌شده در iptv-org: 2", text)
        cfg = json.loads((Path(__file__).resolve().parents[1] / "config.json").read_text(encoding="utf-8"))
        self.assertTrue(cfg["sync_iptv_org"])


if __name__ == "__main__":
    unittest.main()
