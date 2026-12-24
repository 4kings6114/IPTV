"""Standalone Persian end-user guide published to Pages as guide.html."""

import tempfile
import unittest
from pathlib import Path

from iptv_builder.dashboard import render_dashboard
from iptv_builder.m3u import render_m3u
from iptv_builder.site import stage_site
from iptv_builder.storage import json_text, read_json
from iptv_builder.user_guide import render_user_guide
from tests.helpers import channel


class UserGuideContentTests(unittest.TestCase):
    def test_guide_covers_required_players_and_files(self):
        html = render_user_guide({"channels": 4900, "generated_at": "2026-12-24T12:00:00Z"})
        for needle in (
            'lang="fa"',
            'dir="rtl"',
            "TiviMate",
            "Televizo",
            "Smarters",
            "VLC",
            "Kodi",
            "Apple TV",
            "Jellyfin",
            "Emby",
            "Plex",
            "4Kings TV",
            "playlist.m3u",
            "persian.m3u",
            "profile-smart-tv.m3u",
            "profile-https-hls.m3u",
            "profile-low-bandwidth.m3u",
            "playlist-stable.m3u",
            "playlist-simple.m3u",
            "playlist-pipe.m3u",
            "playlist-dvr.m3u",
            "lineup.json",
            "playlist.xspf",
            "epg/guide.xml.gz",
            "indian/guide.xml.gz",
            "tvg-chno",
            "عیب‌یابی",
            "4900",
        ):
            self.assertIn(needle, html, needle)

    def test_guide_is_script_free_and_strictly_self_contained(self):
        html = render_user_guide({})
        self.assertIn("script-src 'none'", html)
        self.assertIn("default-src 'none'", html)
        self.assertNotIn("<script", html)
        self.assertNotIn("fetch(", html)
        self.assertNotIn("innerHTML", html)
        self.assertNotIn("cdn.jsdelivr", html)
        self.assertNotIn("unpkg.com", html)
        # Only explicit hyperlinks leave the origin; nothing loads automatically.
        self.assertNotIn('<img src="http', html)
        self.assertIn('href="index.html"', html)

    def test_dynamic_values_are_escaped_and_optional(self):
        html = render_user_guide(
            {"channels": "<script>alert(1)</script>", "generated_at": '"><img src=x onerror=y>'}
        )
        self.assertNotIn("<script>alert", html)
        self.assertNotIn("<img src=x", html)
        empty = render_user_guide(None)
        self.assertIn("شروع سریع", empty)
        self.assertNotIn("کانال در آخرین ساخت", empty)

    def test_honest_no_hosting_notice_present(self):
        html = render_user_guide({})
        self.assertIn("میزبان هیچ ویدیویی نیست", html)
        self.assertIn("مسئولیت نحوهٔ استفاده", html)


class UserGuideStagingTests(unittest.TestCase):
    def test_site_stages_guide_and_dashboard_links_it(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            source, output = root / "source", root / "site"
            source.mkdir()
            item = channel()
            snapshot = {
                "generated_at": "2026-12-24T10:00:00+00:00",
                "channels": 1,
                "channel_catalog": [{"identity": item.identity, "name": item.name}],
                "personalization": {"managed_files": []},
            }
            runtime = {**snapshot, "status": "unchanged", "checked_links": 0, "cached_links": 1}
            (source / "playlist.m3u").write_text(render_m3u([item]), encoding="utf-8")
            (source / "build_report.json").write_text(json_text(snapshot), encoding="utf-8")
            (source / "runtime.json").write_text(json_text(runtime), encoding="utf-8")
            stage_site(source, source / "runtime.json", output)
            guide = output / "guide.html"
            self.assertTrue(guide.is_file())
            body = guide.read_text(encoding="utf-8")
            self.assertIn("TiviMate", body)
            self.assertIn("script-src 'none'", body)
            report = read_json(output / "build_report.json")
            self.assertEqual(report["site"]["user_guide"], "guide.html")
            dashboard = (output / "index.html").read_text(encoding="utf-8")
            self.assertIn('href="guide.html"', dashboard)
            # The guide is a page, not a playlist asset: never inside the manifest.
            manifest = read_json(output / "publication.json")
            self.assertNotIn("guide.html", manifest.get("files", {}))

    def test_dashboard_offers_guide_link_next_to_setup_cards(self):
        html = render_dashboard({"channels": 1, "channel_catalog": []})
        self.assertIn('<a class="download" href="guide.html">', html)
        self.assertIn('id="app-setup-guide"', html)


if __name__ == "__main__":
    unittest.main()
