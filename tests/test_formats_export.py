"""Tests for optional public export formats, site staging extras, and profile protocol/DRM/VOD filters."""

import csv
import gzip
import io
import json
import tempfile
import unittest
import xml.etree.ElementTree as ET
from contextlib import redirect_stdout
from pathlib import Path

from iptv_builder.alerts import load_watch_ids
from iptv_builder.builder import select_channels
from iptv_builder.config import load_settings
from iptv_builder.formats_export import (
    export_all,
    to_channels_csv,
    to_channels_json,
    to_m3u8,
    to_pipe_m3u,
    to_tvbox_txt,
    to_xspf,
)
from iptv_builder.formats_export import (
    main as formats_main,
)
from iptv_builder.health import ProbeResult
from iptv_builder.m3u import Channel, parse, render_m3u
from iptv_builder.personalization import (
    editor_manifest,
    load_personalization,
    personalized_outputs,
)
from iptv_builder.project_epg import file_digest
from iptv_builder.site import stage_site
from iptv_builder.storage import atomic_write, json_text, read_json
from tests.helpers import ROOT, channel, settings


class FormatsExportTests(unittest.TestCase):
    def setUp(self):
        self.vlc = Channel(
            (
                '#EXTINF:-1 tvg-id="News.ir" tvg-country="ir" tvg-language="fa" '
                'tvg-logo="https://logos.test/news.png" group-title="اخبار, جهان",=CMD(\'x\'), News',
                "#EXTVLCOPT:http-user-agent=Player/1.0",
                "#EXTVLCOPT:http-referrer=https://site.test/",
                "#EXTVLCOPT:http-origin=https://site.test",
            ),
            "https://streams.test/news.m3u8",
            "fixture",
        )
        self.plain = Channel(
            (
                '#EXTINF:-1 tvg-id="Sport.us" tvg-country="us" tvg-language="en" '
                'tvg-logo="http://insecure.test/logo.png" group-title="ورزش",+Sport Live',
            ),
            "https://streams.test/sport.m3u8?quality=high",
            "fixture",
        )
        self.query_logo = Channel(
            (
                '#EXTINF:-1 tvg-id="Music.uk" tvg-country="uk" tvg-language="en" '
                'tvg-logo="https://logos.test/music.png?v=1" group-title="موسیقی",Music TV',
            ),
            "https://streams.test/music.mpd",
            "fixture",
        )
        self.private_token = channel(
            name="Private Token",
            tvg_id="Secret.us",
            url="https://streams.test/secret.m3u8?token=abc123",
        )
        self.private_creds = channel(
            name="Credentialed",
            tvg_id="Cred.us",
            url="https://alice:hunter2@streams.test/live.ts",
        )
        self.private_auth = channel(
            name="Auth Channel",
            tvg_id="Auth.us",
            url="https://streams.test/auth.m3u8|Authorization=Bearer%20xyz",
        )
        self.text = render_m3u(
            [
                self.vlc,
                self.plain,
                self.query_logo,
                self.private_token,
                self.private_creds,
                self.private_auth,
            ],
            ("https://epg.test/guide.xml.gz", "https://epg.test/private.xml?token=secret"),
        )
        self.catalog = [
            {
                "identity": self.vlc.identity,
                "resolution": 1080,
                "bitrate": 4500000,
                "protocol": "hls",
                "drm": False,
                "vod": False,
                "epg": "covered",
            },
            {
                "identity": self.query_logo.identity,
                "resolution": 720,
                "bitrate": 2000000,
                "protocol": "dash",
                "drm": True,
                "vod": True,
                "epg": "missing_id",
            },
        ]

    def test_m3u8_and_pipe_m3u_strip_private_and_translate_vlc_headers(self):
        m3u8_text, count = to_m3u8(self.text)
        self.assertEqual(count, 3)
        self.assertIn("https://epg.test/guide.xml.gz", m3u8_text)
        self.assertNotIn("token=secret", m3u8_text)
        self.assertNotIn("abc123", m3u8_text)
        self.assertNotIn("hunter2", m3u8_text)
        self.assertNotIn("Bearer", m3u8_text)

        pipe_text, pipe_count = to_pipe_m3u(self.text)
        self.assertEqual(pipe_count, 3)
        self.assertNotIn("#EXTVLCOPT:", pipe_text)
        entries = parse(pipe_text)
        self.assertEqual(entries[0].headers["user-agent"], "Player/1.0")
        self.assertEqual(entries[0].headers["referer"], "https://site.test/")
        self.assertEqual(entries[0].headers["origin"], "https://site.test")
        self.assertIn("|", entries[0].url)

    def test_json_csv_xspf_and_tvbox_outputs(self):
        items = parse(self.text)
        js_text, js_count = to_channels_json(items, self.catalog, "2026-12-05T00:00:00Z")
        self.assertEqual(js_count, 3)
        payload = json.loads(js_text)
        self.assertEqual(payload["schema_version"], 1)
        self.assertEqual(payload["count"], 3)
        self.assertEqual(payload["channels"][0]["protocol"], "hls")
        self.assertEqual(payload["channels"][0]["headers"]["User-Agent"], "Player/1.0")
        self.assertTrue(payload["channels"][2]["drm"])
        self.assertTrue(payload["channels"][2]["vod"])
        self.assertNotIn("abc123", js_text)

        csv_text, csv_count = to_channels_csv(items, self.catalog)
        self.assertEqual(csv_count, 3)
        self.assertTrue(csv_text.startswith("\ufeff"))
        rows = list(csv.DictReader(io.StringIO(csv_text.lstrip("\ufeff"))))
        self.assertEqual(len(rows), 3)
        self.assertTrue(rows[0]["name"].startswith("'=CMD"))
        self.assertTrue(rows[1]["name"].startswith("'+Sport"))
        self.assertEqual(rows[2]["drm"], "true")
        self.assertEqual(rows[2]["vod"], "true")

        xspf_text, xspf_count = to_xspf(items, title="Demo List")
        self.assertEqual(xspf_count, 3)
        root = ET.fromstring(xspf_text)
        ns = {"x": "http://xspf.org/ns/0/"}
        tracks = root.findall("x:trackList/x:track", ns)
        self.assertEqual(len(tracks), 3)
        self.assertEqual(tracks[0].findtext("x:image", "", ns), "https://logos.test/news.png")
        self.assertIsNone(tracks[1].find("x:image", ns))
        self.assertIsNone(tracks[2].find("x:image", ns))

        tvbox_text, tvbox_count = to_tvbox_txt(items)
        self.assertEqual(tvbox_count, 3)
        self.assertIn("اخبار  جهان,#genre#", tvbox_text)
        self.assertIn("=CMD('x')  News,https://streams.test/news.m3u8", tvbox_text)
        self.assertNotIn("abc123", tvbox_text)

    def test_empty_after_privacy_filter_and_no_overwrite_guards(self):
        only_private = render_m3u([self.private_token])
        with self.assertRaises(ValueError):
            to_m3u8(only_private)
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            src = root / "playlist.m3u"
            src.write_text(self.text, encoding="utf-8")
            out = root / "out"
            summary = export_all(src, out, catalog_rows=self.catalog)
            self.assertEqual(len(summary), 9)
            self.assertIn("playlist-en-groups.m3u", summary)
            self.assertIn("playlist-dvr.m3u", summary)
            self.assertIn("lineup.json", summary)
            self.assertTrue(all(v == 3 for v in summary.values()))
            with self.assertRaises(ValueError):
                export_all(src, out)

            cli_out = root / "cli"
            buf = io.StringIO()
            with redirect_stdout(buf):
                rc = formats_main([str(src), "--output-dir", str(cli_out)])
            self.assertEqual(rc, 0)
            self.assertEqual(json.loads(buf.getvalue())["channels.json"], 3)

    def test_stage_site_writes_extra_formats_and_epg_gaps(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            atomic_write(root / "playlist.m3u", self.text)
            atomic_write(root / "build_stats.txt", "ok\n")
            atomic_write(
                root / "build_report.json",
                json_text(
                    {
                        "channels": 6,
                        "generated_at": "2026-12-05T00:00:00Z",
                        "channel_catalog": self.catalog,
                        "segment_verification": {
                            "enabled": True,
                            "segment_probe_bytes": 4096,
                            "checked": 3,
                            "healthy": 3,
                            "failed": 0,
                            "replaced": 0,
                        },
                    }
                ),
            )
            atomic_write(root / "indian/playlist.m3u", render_m3u([self.plain]))
            atomic_write(
                root / "indian/build_report.json",
                json_text({"channels": 1, "channel_catalog": []}),
            )
            guide = root / ".cache/iptv/project-epg/guide.xml.gz"
            guide.parent.mkdir(parents=True, exist_ok=True)
            guide.write_bytes(gzip.compress(b"<tv></tv>"))
            coverage = root / ".cache/iptv/project-epg/coverage.json"
            atomic_write(
                coverage,
                json_text(
                    {
                        "sha256": file_digest(guide),
                        "generated_at": "2026-12-05T00:00:00Z",
                        "playlists": {"main": {"missing_ids": ["Music.uk"]}},
                    }
                ),
            )
            runtime = root / ".cache/iptv/last_run.json"
            atomic_write(
                runtime,
                json_text(
                    {
                        "channels": 6,
                        "generated_at": "2026-12-05T00:00:00Z",
                        "status": "published",
                    }
                ),
            )

            dest = root / "site"
            stage_site(root, runtime, dest)
            staged_report = read_json(dest / "build_report.json")
            extra = staged_report["site"]["extra_formats"]
            for name in (
                "playlist.m3u8",
                "playlist-pipe.m3u",
                "channels.json",
                "channels.csv",
                "playlist.xspf",
                "playlist-tvbox.txt",
            ):
                self.assertEqual(extra[name], 3)
                self.assertTrue((dest / name).is_file())
                self.assertEqual(extra[f"indian/{name}"], 1)
                self.assertTrue((dest / "indian" / name).is_file())
            self.assertEqual(staged_report["site"]["epg_gaps_file"], "epg/gaps.json")
            gaps_json = read_json(dest / "epg/gaps.json")
            self.assertEqual(gaps_json["missing"], 1)
            self.assertEqual(gaps_json["channels"][0]["id"], "Music.uk")
            self.assertEqual(staged_report["segment_verification"]["checked"], 3)
            self.assertNotIn("editor", staged_report)
            self.assertEqual(
                len((dest / "build_report.json").read_text(encoding="utf-8").splitlines()), 1
            )


class ProfileStreamFiltersAndRepoListsTests(unittest.TestCase):
    def test_profile_exclude_drm_live_only_and_protocols(self):
        hls_live = channel(name="Live HLS", tvg_id="A.us", url="https://s.test/a.m3u8")
        dash_drm = channel(name="DRM DASH", tvg_id="B.us", url="https://s.test/b.mpd")
        hls_vod = channel(name="VOD HLS", tvg_id="C.us", url="https://s.test/c.m3u8")
        ts_live = channel(name="Live TS", tvg_id="D.us", url="https://s.test/d.ts")
        items = [hls_live, dash_drm, hls_vod, ts_live]
        results = {
            hls_live.probe_key: ProbeResult("healthy", "ok", 1080, protocol="hls"),
            dash_drm.probe_key: ProbeResult("healthy", "ok", 1080, protocol="dash", drm=True),
            hls_vod.probe_key: ProbeResult("healthy", "ok", 720, protocol="hls", vod=True),
            ts_live.probe_key: ProbeResult("healthy", "ok", 720, protocol="mpegts"),
        }
        with tempfile.TemporaryDirectory() as tmp:
            tdir = Path(tmp)
            pfile = tdir / "profiles.json"
            (tdir / "favorites.json").write_text('{"channels": []}', encoding="utf-8")
            pfile.write_text(
                json_text(
                    {
                        "profiles": {
                            "clean-hls": {
                                "exclude_drm": True,
                                "live_only": True,
                                "protocols": ["HLS"],
                            }
                        }
                    }
                ),
                encoding="utf-8",
            )
            cfg = settings()
            favs, loaded = load_personalization(cfg, tdir)
            self.assertEqual(loaded["clean-hls"]["protocols"], ["hls"])
            outputs, report = personalized_outputs(
                cfg, items, items, results, {}, [], favs, loaded, (), select_channels
            )
            chosen = parse(outputs["profile-clean-hls.m3u"])
            self.assertEqual([c.identity for c in chosen], [hls_live.identity])
            meta = report["profiles"]["clean-hls"]
            self.assertEqual(meta["drm_omitted"], 1)
            self.assertEqual(meta["vod_omitted"], 1)
            self.assertEqual(meta["protocol_omitted"], 1)

            manifest = editor_manifest(items, results, {}, (), favs, loaded)
            by_id = {row["identity"]: row for row in manifest["channels"]}
            self.assertEqual(by_id[dash_drm.identity]["protocol"], "dash")
            self.assertTrue(by_id[dash_drm.identity]["drm"])
            self.assertTrue(by_id[hls_vod.identity]["vod"])

            for bad in (
                {"bad": {"exclude_drm": "yes"}},
                {"bad": {"live_only": 1}},
                {"bad": {"protocols": ["rtmp-unknown"]}},
            ):
                pfile.write_text(json_text({"profiles": bad}), encoding="utf-8")
                with self.assertRaises(ValueError):
                    load_personalization(cfg, tdir)

    def test_repository_favorites_and_important_channels_are_valid(self):
        cfg = load_settings(ROOT / "config.json")
        favs, _ = load_personalization(cfg, ROOT)
        important = load_watch_ids(ROOT / "important_channels.json")
        self.assertGreaterEqual(len(favs), 12)
        self.assertEqual(favs, important)
        self.assertIn("id:irib1.ir", favs)
        self.assertIn("id:irib3.ir", favs)
        self.assertIn("id:varzeshtv.ir", favs)
        self.assertIn("id:bbcpersian.uk", favs)
        self.assertIn("id:iraninternational.uk", favs)
