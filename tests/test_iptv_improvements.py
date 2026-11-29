import gzip
import json
import tempfile
import unittest
from datetime import datetime, timedelta, timezone
from pathlib import Path

from iptv_builder.changes import channel_changes
from iptv_builder.classification import language_code, prepare_channels
from iptv_builder.compatibility import audit
from iptv_builder.config import Source
from iptv_builder.epg_gaps import gaps
from iptv_builder.health import ProbeResult
from iptv_builder.m3u import render_m3u
from iptv_builder.project_epg import file_digest
from iptv_builder.site import stage_site
from iptv_builder.site_extras import guide_programmes
from iptv_builder.storage import json_text, read_json
from iptv_builder.telegram import message_text
from tests.helpers import channel, settings


class ImprovementsTests(unittest.TestCase):
    def test_language_and_invalid_logo_fallback(self):
        class Reference:
            def lookup(self, c):
                return {"logo": "https://logos.test/valid.png", "name": c.name}

        item = channel().with_attribute("tvg-logo", "not-a-url")
        result = prepare_channels(
            render_m3u([item]),
            Source("https://source.test/", allow_unknown_country=True),
            settings(),
            {"channels": {}, "names": {}},
            (set(), set()),
            reference=Reference(),
        )
        self.assertEqual(result[0].attrs["tvg-logo"], "https://logos.test/valid.png")
        self.assertEqual(language_code("دری"), "fa")
        self.assertEqual(language_code("hindi"), "hi")

    def test_rename_and_bounded_telegram_summary(self):
        old = channel(name="Old")
        new = old.renamed("New")
        changes = channel_changes(
            [old], [new], {new.probe_key: ProbeResult("healthy", "ok")}, {}, {}
        )
        self.assertEqual(changes["name_changes"][0]["before"], "Old")
        self.assertEqual(changes["name_changes"][0]["after"], "New")
        self.assertFalse(changes["added_channels"])
        text = message_text({"changes": changes, "channels": 1}, "owner/repo", "12", changed=True)
        self.assertIn("تغییر نام: New", text)

    def test_site_stages_indian_and_verified_guide_without_combining_playlists(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp) / "repo"
            root.mkdir()
            main = channel(name="Main", tvg_id="Main.us", url="https://stream.test/a")
            india = channel(name="India", tvg_id="India.in", url="https://stream.test/b")
            secret = channel(
                name="Secret", tvg_id="Secret.in", url="https://stream.test/b?token=secret"
            )
            (root / "playlist.m3u").write_text(render_m3u([main]))
            (root / "indian").mkdir()
            (root / "indian/playlist.m3u").write_text(render_m3u([india, secret]))
            report = {
                "channels": 1,
                "channel_catalog": [{"identity": main.identity, "name": "Main"}],
            }
            (root / "build_report.json").write_text(json_text(report))
            runtime = {**report, "status": "published"}
            (root / "runtime.json").write_text(json_text(runtime))
            now = datetime.now(timezone.utc)

            def stamp(t):
                return t.strftime("%Y%m%d%H%M%S +0000")

            xml = f'''<tv><channel id="Main.us"><display-name>Main</display-name></channel>
            <channel id="India.in"><display-name>India</display-name></channel>
            <programme channel="Main.us" start="{stamp(now - timedelta(minutes=5))}" stop="{stamp(now + timedelta(minutes=30))}"><title>Main show</title></programme>
            <programme channel="India.in" start="{stamp(now)}" stop="{stamp(now + timedelta(hours=1))}"><title>India show</title></programme></tv>'''
            epg = root / ".cache/iptv/project-epg"
            epg.mkdir(parents=True)
            (epg / "guide.xml.gz").write_bytes(gzip.compress(xml.encode()))
            (epg / "coverage.json").write_text(
                json_text({"sha256": file_digest(epg / "guide.xml.gz")})
            )
            out = Path(tmp) / "site"
            stage_site(root, root / "runtime.json", out)
            staged = read_json(out / "build_report.json")
            self.assertEqual(staged["channels"], 1)
            self.assertEqual(staged["channel_catalog"][0]["programmes"][0]["title"], "Main show")
            self.assertEqual(staged["indian_catalog"][0]["programmes"][0]["title"], "India show")
            self.assertEqual(len(staged["indian_catalog"]), 1)
            self.assertNotIn("secret", (out / "indian/playlist.m3u").read_text())
            self.assertNotIn("India", (out / "playlist.m3u").read_text())
            self.assertIn("playlist-compatible.m3u", staged["site"]["compatible_playlists"])
            self.assertIn("indian/playlist-compatible.m3u", staged["site"]["compatible_playlists"])
            self.assertNotIn("secret", (out / "indian/playlist-compatible.m3u").read_text())
            self.assertEqual(
                (out / "playlist.m3u").read_text().partition("\n")[2],
                (out / "playlist-compatible.m3u").read_text().partition("\n")[2],
            )
            (epg / "coverage.json").write_text("{}")
            self.assertEqual(guide_programmes(epg, {"Main.us"}), {})

    def test_invalid_indian_does_not_block_main_pages(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp) / "repo"
            root.mkdir()
            main = channel()
            (root / "playlist.m3u").write_text(render_m3u([main]))
            (root / "indian").mkdir()
            (root / "indian/playlist.m3u").write_text("not an m3u")
            report = {"channels": 1, "channel_catalog": [], "status": "published"}
            (root / "build_report.json").write_text(json_text(report))
            (root / "runtime.json").write_text(json_text(report))
            out = Path(tmp) / "site"
            stage_site(root, root / "runtime.json", out)
            self.assertTrue((out / "index.html").is_file())
            self.assertEqual(read_json(out / "build_report.json")["indian_catalog"], [])
            self.assertFalse((out / "indian/playlist.m3u").exists())

    def test_invalid_epg_is_omitted_even_with_matching_digest(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "guide.xml.gz").write_bytes(gzip.compress(b"<!DOCTYPE tv><tv/>"))
            (root / "coverage.json").write_text(
                json_text({"sha256": file_digest(root / "guide.xml.gz")})
            )
            self.assertEqual(guide_programmes(root, {"Example.us"}), {})

    def test_compatibility_and_missing_epg_report(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            item = channel(tvg_id="Foo.us", directives=("#EXTVLCOPT:http-user-agent=demo",))
            path = root / "list.m3u"
            path.write_text(render_m3u([item], ("https://epg.test/xml",)))
            result = audit(path)
            self.assertEqual(result["epg_urls"], 1)
            self.assertEqual(result["features"]["vlc_directives"], 1)
            coverage = root / "coverage.json"
            coverage.write_text(json.dumps({"playlists": {"main": {"missing_ids": ["Foo.us"]}}}))
            result = gaps(path, coverage, "main")
            self.assertEqual(result["channels"][0]["id"], "Foo.us")
            self.assertNotIn("stream", json.dumps(result))


if __name__ == "__main__":
    unittest.main()
