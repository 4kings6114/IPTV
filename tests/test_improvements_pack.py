"""Tests covering the 13-item IPTV reliability, EPG, UX, DVR, and bot upgrade pack."""

import gzip
import json
import sys
import tempfile
import unittest
from datetime import datetime, timedelta, timezone
from pathlib import Path
from unittest.mock import patch

from iptv_builder import catalog as g
from iptv_builder.builder import Selection, select_channels
from iptv_builder.classification import load_excludes, load_overrides, prepare_channels
from iptv_builder.config import PlaybackOptions, Settings, Source, load_settings
from iptv_builder.dashboard import render_dashboard
from iptv_builder.formats_export import export_all, to_dvr_m3u, to_lineup_json
from iptv_builder.health import ProbeResult, is_webpage_video_url, probe
from iptv_builder.hls_probe import is_webpage_video_url as hls_is_webpage
from iptv_builder.m3u import Channel, parse
from iptv_builder.personalization import load_personalization, personalized_outputs
from iptv_builder.playback import sample_channels
from iptv_builder.project_epg import SOURCES as PROJECT_EPG_SOURCES
from iptv_builder.project_epg import create as create_project_epg
from iptv_builder.project_epg import file_digest
from iptv_builder.selection import (
    assign_channel_numbers,
    dedupe_by_name,
    disambiguate_names,
    is_not_24_7,
    is_raw_ip_url,
)

ROOT = Path(__file__).resolve().parent.parent


def _ch(name: str, url: str, *, tvg_id: str = "", group: str = g.FA_TV, country: str = "ir", lang: str = "fa", chno: str = "") -> Channel:
    attrs = []
    if tvg_id:
        attrs.append(f'tvg-id="{tvg_id}"')
    if country:
        attrs.append(f'tvg-country="{country}"')
    if lang:
        attrs.append(f'tvg-language="{lang}"')
    if chno:
        attrs.append(f'tvg-chno="{chno}"')
    if group:
        attrs.append(f'group-title="{group}"')
    return Channel((f"#EXTINF:-1 {' '.join(attrs)},{name}",), url, source="https://src.test/a.m3u")


class SelectionAndNumberingTests(unittest.TestCase):
    def test_disambiguate_names_tags_only_duplicates(self):
        channels = [
            _ch("FOX (1080p)", "https://a.test/1.m3u8", tvg_id="Fox.us@WTVT", group=g.ENT_EN, country="us", lang="en"),
            _ch("FOX (720p)", "https://a.test/2.m3u8", tvg_id="Fox.us@KTTV", group=g.ENT_EN, country="us", lang="en"),
            _ch("Eurosport 1", "https://a.test/3.m3u8", tvg_id="Eurosport1.de", group=g.SPORT, country="de", lang="de"),
            _ch("Eurosport 1", "https://a.test/4.m3u8", tvg_id="Eurosport1.fr", group=g.SPORT, country="fr", lang="fr"),
            _ch("Unique Channel (1080p)", "https://a.test/5.m3u8", tvg_id="Unique.us", group=g.ENT_EN, country="us", lang="en"),
        ]
        out = disambiguate_names(channels)
        self.assertEqual(out[0].name, "FOX [WTVT] (1080p)")
        self.assertEqual(out[1].name, "FOX [KTTV] (720p)")
        self.assertEqual(out[2].name, "Eurosport 1 [DE]")
        self.assertEqual(out[3].name, "Eurosport 1 [FR]")
        self.assertEqual(out[4].name, "Unique Channel (1080p)")

    def test_dedupe_by_name_keeps_first_entry(self):
        a = _ch("Now 80s (1080p)", "https://a.test/1.m3u8", tvg_id="Now80s.uk")
        b = _ch("Now 80's (720p)", "https://a.test/2.m3u8", tvg_id="Now80s.pl")
        c = _ch("Now 70s", "https://a.test/3.m3u8", tvg_id="Now70s.uk")
        out = dedupe_by_name([a, b, c])
        self.assertEqual([x.url for x in out], [a.url, c.url])

    def test_assign_channel_numbers_reserves_favorites_and_blocks(self):
        fav = _ch("IRIB 1", "https://a.test/1.m3u8", tvg_id="IRIB1.ir", group=g.FA_TV)
        fa2 = _ch("IRIB 2", "https://a.test/2.m3u8", tvg_id="IRIB2.ir", group=g.FA_TV)
        sp = _ch("Sport 1", "https://a.test/3.m3u8", tvg_id="Sport1.us", group=g.SPORT, country="us", lang="en")
        out = assign_channel_numbers([fav, fa2, sp], favorites={fav.identity})
        nums = [int(c.attrs["tvg-chno"]) for c in out]
        self.assertEqual(len(nums), len(set(nums)))
        self.assertEqual(nums[0], 1)
        self.assertGreaterEqual(nums[1], 100)
        self.assertGreaterEqual(nums[2], 900)

    def test_raw_ip_and_not_24_7_helpers(self):
        self.assertTrue(is_raw_ip_url("http://185.9.2.18/live.m3u8"))
        self.assertTrue(is_raw_ip_url("https://[2001:db8::1]/live.m3u8"))
        self.assertFalse(is_raw_ip_url("https://cdn.example.com/live.m3u8"))
        self.assertTrue(is_not_24_7("Tin TV (720p) [Not 24/7]"))
        self.assertFalse(is_not_24_7("IRIB 1 (1080p)"))
        self.assertIs(is_webpage_video_url, hls_is_webpage)
        self.assertIsNotNone(Selection)


class SmartProfilesTests(unittest.TestCase):
    def test_repo_profiles_favorites_and_watched_load_cleanly(self):
        with tempfile.TemporaryDirectory():
            settings = load_settings(ROOT / "config.json")
            favs, profiles = load_personalization(settings, ROOT)
        self.assertGreaterEqual(len(favs), 20)
        watched = json.loads((ROOT / "important_channels.json").read_text(encoding="utf-8"))["channels"]
        self.assertGreaterEqual(len(watched), 20)
        self.assertEqual(len(watched), len(set(watched)))
        for name in ("fa-en", "low-bandwidth", "persian-clean", "https-hls", "smart-tv", "music-pack", "cinema-hd", "4k-fhd"):
            self.assertIn(name, profiles)

    def test_new_profile_filters_groups_min_res_raw_ip_not_24_7_dedupe(self):
        ch_ok = _ch("Movie One (1080p)", "https://cdn.test/1.m3u8", tvg_id="Mov1.us", group=g.MOV_EN, country="us", lang="en", chno="1200")
        ch_dup = _ch("Movie One (720p)", "https://cdn.test/dup.m3u8", tvg_id="Mov1Dup.uk", group=g.MOV_EN, country="uk", lang="en", chno="1201")
        ch_low = _ch("Movie SD (480p)", "https://cdn.test/low.m3u8", tvg_id="MovLow.us", group=g.MOV_EN, country="us", lang="en")
        ch_ip = _ch("Movie IP (1080p)", "https://203.0.113.5/ip.m3u8", tvg_id="MovIp.us", group=g.MOV_EN, country="us", lang="en")
        ch_pt = _ch("Movie PT (1080p) [Not 24/7]", "https://cdn.test/pt.m3u8", tvg_id="MovPt.us", group=g.MOV_EN, country="us", lang="en")
        ch_news = _ch("News HD (1080p)", "https://cdn.test/news.m3u8", tvg_id="News.us", group=g.EN_NEWS, country="us", lang="en")
        cands = [ch_ok, ch_dup, ch_low, ch_ip, ch_pt, ch_news]
        results = {
            c.probe_key: ProbeResult("healthy", "ok", protocol="hls", resolution=480 if c is ch_low else (720 if c is ch_dup else 1080))
            for c in cands
        }
        history = {c.probe_key: {"consecutive_failures": 0} for c in cands}
        profiles = {
            "cinema": {
                "languages": [],
                "countries": [],
                "groups": [g.MOV_EN],
                "max_resolution": 0,
                "min_resolution": 720,
                "include_unknown_resolution": False,
                "max_bitrate": 0,
                "https_only": True,
                "exclude_raw_ip": True,
                "exclude_not_24_7": True,
                "dedupe_names": True,
            }
        }
        outputs, rep = personalized_outputs(
            Settings(), cands, cands, results, history, [], set(), profiles, (), select_channels
        )
        parsed = parse(outputs["profile-cinema.m3u"])
        self.assertEqual([c.identity for c in parsed], [ch_ok.identity])
        self.assertEqual(parsed[0].attrs.get("tvg-chno"), "1200")
        self.assertEqual(rep["profiles"]["cinema"]["raw_ip_omitted"], 1)
        self.assertEqual(rep["profiles"]["cinema"]["part_time_omitted"], 1)
        self.assertEqual(rep["profiles"]["cinema"]["under_limit_omitted"], 1)

    def test_invalid_min_greater_than_max_resolution_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "profiles.json").write_text(
                json.dumps({"profiles": {"bad": {"min_resolution": 1080, "max_resolution": 720}}}),
                encoding="utf-8",
            )
            with self.assertRaises(ValueError):
                load_personalization(Settings(), root)


class WebpageRejectionAndPlaybackPriorityTests(unittest.TestCase):
    @patch("iptv_builder.health.urlopen")
    def test_webpage_video_urls_rejected_without_network_call(self, opened):
        for url in (
            "https://www.youtube.com/watch?v=abc",
            "https://youtu.be/abc",
            "https://www.twitch.tv/somechannel",
            "https://vimeo.com/123456",
            "https://www.dailymotion.com/video/x8abc",
        ):
            res = probe(_ch("Web", url), Settings(check_links=True))
            self.assertEqual(res.status, "invalid")
            self.assertEqual(res.reason, "Webpage URL, not a direct stream")
        opened.assert_not_called()
        self.assertFalse(is_webpage_video_url("https://www.youtube.com/live/stream.m3u8"))

    @patch("iptv_builder.playback.sample")
    def test_playback_samples_priority_watched_channels_first(self, mock_sample):
        mock_sample.return_value = {"status": "decoded", "reason": "ok"}
        c1 = _ch("Alpha", "https://a.test/1.m3u8", tvg_id="Alpha.us")
        c2 = _ch("Zulu Watched", "https://a.test/2.m3u8", tvg_id="Zulu.ir")
        c3 = _ch("Beta", "https://a.test/3.m3u8", tvg_id="Beta.us")
        settings = Settings(playback=PlaybackOptions(enabled=True, max_channels=1))
        rep, _ = sample_channels([c1, c2, c3], settings, {}, priority_ids={c2.identity})
        self.assertEqual(rep["sampled"], 1)
        self.assertEqual(rep["samples"][0]["identity"], c2.identity)


class DvrExportAndIndianGuideTests(unittest.TestCase):
    def test_dvr_m3u_and_lineup_json_exclude_private_urls(self):
        pub = _ch("IRIB 1 (1080p)", "https://cdn.test/irib1.m3u8", tvg_id="IRIB1.ir", chno="1")
        priv = _ch("Secret", "https://cdn.test/live.m3u8?token=abc123secret", tvg_id="Secret.us", chno="2")
        m3u, m3u_n = to_dvr_m3u([pub, priv], epg_url="epg/guide.xml.gz")
        self.assertEqual(m3u_n, 1)
        self.assertIn('channel-id="IRIB1.ir"', m3u)
        self.assertIn('tvg-chno="1"', m3u)
        self.assertIn('tvc-guide-stationid="IRIB1.ir"', m3u)
        self.assertNotIn("abc123secret", m3u)

        lineup_txt, lineup_n = to_lineup_json([pub, priv])
        self.assertEqual(lineup_n, 1)
        rows = json.loads(lineup_txt)
        self.assertEqual(rows[0]["GuideNumber"], "1")
        self.assertEqual(rows[0]["HD"], 1)
        self.assertEqual(rows[0]["Favorite"], 1)
        self.assertEqual(rows[0]["TvgId"], "IRIB1.ir")

    def test_export_all_includes_dvr_and_lineup_with_indian_epg_ref(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            src = root / "playlist.m3u"
            src.write_text('#EXTM3U\n#EXTINF:-1 tvg-id="Sony.in" tvg-chno="101",Sony (1080p)\nhttps://cdn.test/sony.m3u8\n', encoding="utf-8")
            out = root / "out"
            summary = export_all(src, out, prefix="indian/")
            self.assertIn("indian/playlist-dvr.m3u", summary)
            self.assertIn("indian/lineup.json", summary)
            self.assertIn('x-tvg-url="indian/guide.xml.gz"', (out / "playlist-dvr.m3u").read_text(encoding="utf-8"))

    def test_project_epg_writes_compact_indian_guide_with_multiline_xml(self):
        now = datetime(2026, 12, 5, 12, 0, tzinfo=timezone.utc)
        st = (now - timedelta(minutes=15)).strftime("%Y%m%d%H%M%S +0000")
        en = (now + timedelta(minutes=45)).strftime("%Y%m%d%H%M%S +0000")
        xml = (
            '<?xml version="1.0" encoding="UTF-8"?>\n<tv>'
            '<channel id="Main.us"><display-name>Main</display-name></channel>'
            '<channel id="144"><display-name>B4U Music</display-name></channel>'
            f'<programme start="{st}" stop="{en}" channel="Main.us"><title>News</title></programme>'
            f'<programme start="{st}" stop="{en}" channel="144"><title>Bollywood\nHits</title></programme>'
            "</tv>\n"
        ).encode()

        def fake_fetch(_url, dest):
            dest.write_bytes(gzip.compress(xml))

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            main_m3u = root / "main.m3u"
            in_m3u = root / "indian.m3u"
            main_m3u.write_text('#EXTM3U\n#EXTINF:-1 tvg-id="Main.us",Main\nhttps://a.test/m.m3u8\n', encoding="utf-8")
            in_m3u.write_text('#EXTM3U\n#EXTINF:-1 tvg-id="144",B4U Music\nhttps://a.test/i.m3u8\n', encoding="utf-8")
            out = root / "epg"
            report = create_project_epg({"main": main_m3u, "indian": in_m3u}, out, sources=("https://fake.test/g.xml.gz",), now=now, fetch=fake_fetch)
            in_guide = out / "indian-guide.xml.gz"
            self.assertTrue(in_guide.is_file())
            self.assertEqual(report["indian_sha256"], file_digest(in_guide))
            body = gzip.decompress(in_guide.read_bytes()).decode("utf-8")
            self.assertIn('channel="144"', body)
            self.assertIn("Bollywood\nHits", body)
            self.assertNotIn('channel="Main.us"', body)

    def test_xmltv_strips_only_standard_xmltv_dtd_prolog_and_rejects_all_other_doctypes(self):
        from iptv_builder.epg import parse_xmltv
        from iptv_builder.resources import ResourceValidationError

        safe = (
            b'<?xml version="1.0" encoding="UTF-8"?>'
            b'<!DOCTYPE tv SYSTEM "xmltv.dtd">'
            b'<tv><channel id="GBBC2300003ZQ"><display-name>Hub</display-name></channel></tv>'
        )
        parsed = parse_xmltv(safe)
        self.assertIn("GBBC2300003ZQ", parsed["channels"])

        for unsafe in (
            b"<!DOCTYPE tv><tv/>",
            b'<!DOCTYPE tv [<!ENTITY x "boom">]><tv/>',
            b'<!DOCTYPE tv SYSTEM "http://evil.test/x.dtd"><tv/>',
            b'<!DOCTYPE tv SYSTEM "xmltv.dtd" [<!ENTITY x "1">]><tv/>',
            b'<!DOCTYPE tv SYSTEM "xmltv.dtd"><!DOCTYPE evil><tv/>',
            b'<!DOCTYPE tv SYSTEM "xmltv.dtd"><tv><!ENTITY x "1"/></tv>',
        ):
            with self.assertRaises(ResourceValidationError):
                parse_xmltv(unsafe)


class ManualPlaylistAndWorkflowContractsTests(unittest.TestCase):
    def test_manual_m3u_clean_fast_tagged_and_mbc_persia_present(self):
        text = (ROOT / "manual.m3u").read_text(encoding="utf-8")
        self.assertNotIn("stream.mcquack.net", text)
        self.assertNotIn("channels.trace.plus", text)
        self.assertNotIn("cdne.folxplay.tv", text)
        entries = parse(text, "manual.m3u", manual=True)
        untagged_jmp = [c for c in entries if "jmp2.uk/" in c.request_url and not c.attrs.get("tvg-id")]
        self.assertEqual(untagged_jmp, [], f"Untagged jmp2.uk entries: {[c.name for c in untagged_jmp]}")
        s = load_settings(ROOT / "config.json")
        prepared = prepare_channels(
            text, Source("manual.m3u", ""), s, load_overrides(ROOT / "overrides.json"), load_excludes(ROOT / "exclude.txt"), manual=True
        )
        self.assertEqual(len(prepared), len(entries))
        mbc = [c for c in prepared if c.attrs.get("tvg-id") == "shahid-418308"]
        self.assertGreaterEqual(len(mbc), 2)

    def test_workflow_schedule_is_twice_daily_with_weekly_playback_and_indian_guide(self):
        wf = (ROOT / ".github/workflows/main.yml").read_text(encoding="utf-8")
        guide_script = (ROOT / "tools/stage_pages_guide.py").read_text(encoding="utf-8")
        self.assertIn('cron: "0 3,15 * * *"', wf)
        self.assertIn("weekly_playback=true", wf)
        self.assertIn("== '3'", wf)
        self.assertIn('10#$(date -u +%H) == 15', wf)
        self.assertIn("indian-guide.xml.gz", guide_script)
        self.assertIn("matthuisman/i.mjh.nz/master/PlutoTV/us.xml.gz", "\n".join(PROJECT_EPG_SOURCES))

    def test_dashboard_epg_alias_download_and_stable_playlist_link(self):
        html = render_dashboard(
            {
                "channels": 1,
                "channel_catalog": [],
                "stable": {"channels": 5, "uptime_min": 90, "days_min": 7},
                "epg": {
                    "enabled": True,
                    "name_suggestions": [
                        {"id": "z.in", "name": "Zee TV", "candidates": ["guide.zee"]}
                    ],
                    "aliases": {"old.in": "guide.old"},
                },
            }
        )
        self.assertIn('"stable":{"channels":5', html)
        self.assertIn('"name_suggestions":[{"id":"z.in"', html)
        self.assertIn("دانلود epg_aliases.json", html)
        self.assertIn("if(report.stable)", html)
        plain = render_dashboard({"channels": 1, "channel_catalog": []})
        self.assertNotIn('"stable":', plain)
        self.assertNotIn('"name_suggestions":', plain)

    def test_dashboard_contains_ux_upgrades_without_unsafe_sinks(self):
        html = render_dashboard({"channels": 1, "channel_catalog": []})
        self.assertNotIn("innerHTML", html)
        self.assertNotIn("fetch(", html)
        for token in (
            'id="theme-toggle"',
            'id="qr-dialog"',
            'id="app-setup-guide"',
            'id="tv-guide-panel"',
            'id="edit-group"',
            'id="edit-min-resolution"',
            'id="edit-exclude-raw-ip"',
            'id="edit-exclude-not-24-7"',
            'id="edit-dedupe-names"',
            'id="edit-remember-favs"',
            'id="detail-copy-url"',
            'id="detail-dl-m3u"',
            'data-sort="chno"',
            "prefers-color-scheme:light",
        ):
            self.assertIn(token, html)


class LocalBotNewCommandsTests(unittest.TestCase):
    def setUp(self):
        bot_root = str(ROOT / "local_bot")
        if bot_root not in sys.path:
            sys.path.insert(0, bot_root)

    def test_now_get_alerts_and_gated_trigger_commands(self):
        from iptv_bot.app import Bot
        from iptv_bot.config import Config

        class FakeTelegram:
            def __init__(self):
                self.messages = []
                self.edits = []
                self.callbacks = []
                self.docs = []

            def send(self, chat_id, text, keyboard=None):
                self.messages.append((chat_id, text, keyboard))

            def edit_message(self, chat_id, message_id, text, keyboard=None):
                self.edits.append((chat_id, message_id, text, keyboard))
                self.messages.append((chat_id, text, keyboard))

            def answer_callback(self, callback_query_id, text=""):
                self.callbacks.append((callback_query_id, text))

            def send_document(self, chat_id, filename, data, caption=""):
                self.docs.append((chat_id, filename, data, caption))

        class FakeGitHub:
            def __init__(self):
                self.dispatches = []

            def playlist_file(self, filename):
                return f"#EXTM3U\n# {filename}\n".encode()

            def pages_report(self):
                now = datetime.now(timezone.utc)
                return {
                    "channel_catalog": [
                        {
                            "name": "BBC Persian",
                            "group": "اخبار - فارسی",
                            "identity": "id:bbcpersian.uk",
                            "programmes": [
                                {
                                    "start": (now - timedelta(minutes=10)).isoformat(),
                                    "stop": (now + timedelta(minutes=20)).isoformat(),
                                    "title": "60 Minutes",
                                },
                                {
                                    "start": (now + timedelta(minutes=20)).isoformat(),
                                    "stop": (now + timedelta(minutes=50)).isoformat(),
                                    "title": "News Hour",
                                },
                            ],
                        }
                    ],
                    "indian_catalog": [],
                }

            def dispatch_workflow(
                self,
                token,
                *,
                force_check=False,
                playback_checks=False,
                mode="normal",
                dry_run=False,
                skip_indian=False,
            ):
                self.dispatches.append(
                    (token, force_check, playback_checks, mode, dry_run, skip_indian)
                )
                return True

        def msg(text, uid=1, chat_id=42):
            return {
                "update_id": uid,
                "message": {
                    "chat": {"id": chat_id, "type": "private"},
                    "from": {"id": chat_id, "is_bot": False},
                    "text": text,
                },
            }

        with tempfile.TemporaryDirectory() as tmp:
            cfg = Config(token="123456:abcdefghijklmnopqrstuvwxyz0123", owner_chat_id=42)
            tg, gh = FakeTelegram(), FakeGitHub()
            bot = Bot(cfg, Path(tmp), telegram=tg, github=gh)
            bot.report = {
                "channels": 10,
                "channel_catalog": [],
                "watched_failures": [{"identity": "id:irib1.ir", "name": "IRIB 1", "status": "timeout", "reason": "Timed out"}],
            }
            bot.handle_update(msg("/get smart-tv"))
            self.assertEqual(len(tg.docs), 1)
            self.assertEqual(tg.docs[0][1], "profile-smart-tv.m3u")

            bot.handle_update(msg("/now bbc"))
            self.assertIn("60 Minutes", tg.messages[-1][1])
            self.assertIn("News Hour", tg.messages[-1][1])

            bot.handle_update(msg("/alerts"))
            self.assertIn("IRIB 1", tg.messages[-1][1])

            # Default config blocks /trigger
            bot.handle_update(msg("/trigger"))
            self.assertEqual(gh.dispatches, [])
            self.assertIn("allow_workflow_dispatch=false", tg.messages[-1][1])

            # Opt-in config enables /trigger with cooldown
            cfg_on = Config(
                token="123456:abcdefghijklmnopqrstuvwxyz0123",
                owner_chat_id=42,
                allow_workflow_dispatch=True,
                github_token="ghp_test_token_12345",
            )
            bot2 = Bot(cfg_on, Path(tmp), telegram=tg, github=gh)
            bot2.handle_update(msg("/trigger force"))
            self.assertEqual(len(gh.dispatches), 1)
            self.assertEqual(gh.dispatches[0][1:], (True, False, "normal", False, False))
            # Second call within cooldown is blocked
            bot2.handle_update(msg("/trigger"))
            self.assertEqual(len(gh.dispatches), 1)

            # Inline keyboard on bare /get and callback_query handling
            bot.handle_update(msg("/get"))
            last_kb = tg.messages[-1][2]
            self.assertIn("inline_keyboard", last_kb)
            self.assertTrue(
                any(btn["callback_data"] == "get:smart-tv" for row in last_kb["inline_keyboard"] for btn in row)
            )
            docs_before = len(tg.docs)
            bot.handle_update({
                "callback_query": {
                    "id": "cb-1",
                    "from": {"id": 42, "is_bot": False},
                    "message": {"message_id": 7, "chat": {"id": 42, "type": "private"}},
                    "data": "get:lineup",
                }
            })
            self.assertEqual(len(tg.docs), docs_before + 1)
            self.assertEqual(tg.docs[-1][1], "lineup.json")

            # Stranger callback_query is silently ignored
            bot.handle_update({
                "callback_query": {
                    "id": "cb-bad",
                    "from": {"id": 999, "is_bot": False},
                    "message": {"message_id": 8, "chat": {"id": 999, "type": "private"}},
                    "data": "get:smart-tv",
                }
            })
            self.assertEqual(len(tg.docs), docs_before + 1)

            # Bare /now sends inline keyboard with filters, callback navigates cleanly
            bot.handle_update(msg("/now"))
            now_kb = tg.messages[-1][2]
            self.assertIn("inline_keyboard", now_kb)
            bot.handle_update({
                "callback_query": {
                    "id": "cb-2",
                    "from": {"id": 42, "is_bot": False},
                    "message": {"message_id": 9, "chat": {"id": 42, "type": "private"}},
                    "data": "now:news:0",
                }
            })
            self.assertIn("الآن در پخش", tg.messages[-1][1])


class NextStepSixUpgradesTests(unittest.TestCase):
    def test_infer_fast_tvg_id_for_pluto_and_jmp2_only(self):
        from iptv_builder.classification import infer_fast_tvg_id

        self.assertEqual(
            infer_fast_tvg_id(
                "https://service-stitcher.clusters.pluto.tv/v1/stitch/embed/hls/channel/6231EC4B62CD1F0007093C7B/master.m3u8?app=web"
            ),
            "6231ec4b62cd1f0007093c7b",
        )
        self.assertEqual(
            infer_fast_tvg_id("https://jmp2.uk/plu-62cbef9ebb857100072fc187.m3u8"),
            "62cbef9ebb857100072fc187",
        )
        self.assertEqual(
            infer_fast_tvg_id("https://jmp2.uk/stvp-usba3300018a5"),
            "USBA3300018A5",
        )
        self.assertEqual(infer_fast_tvg_id("https://jmp2.uk/rok-123456.m3u8"), "123456")
        self.assertEqual(infer_fast_tvg_id("https://example.com/live/channel/12345/master.m3u8"), "")

    def test_unicode_normalized_name_key_preserves_cyrillic_greek_hindi(self):
        from iptv_builder.selection import dedupe_by_name, normalized_name_key

        self.assertEqual(normalized_name_key("Муз союз (576p)"), "музсоюз")
        self.assertEqual(normalized_name_key("КИНОТВ"), "кинотв")
        self.assertEqual(normalized_name_key("شبکه یک (1080p)"), "شبکهیک")
        self.assertNotEqual(normalized_name_key("Муз союз"), normalized_name_key("КИНОТВ"))
        chs = [
            parse('#EXTINF:-1 tvg-id="a.ru",КИНОТВ (1080p)\nhttps://a.test/1.m3u8\n')[0],
            parse('#EXTINF:-1 tvg-id="b.ru",КИНОТВ (576p)\nhttps://b.test/2.m3u8\n')[0],
            parse('#EXTINF:-1 tvg-id="c.ru",Звезда\nhttps://c.test/3.m3u8\n')[0],
        ]
        self.assertEqual(len(dedupe_by_name(chs)), 2)

    def test_lineup_json_sorted_numerically_and_detects_url_path_hd(self):
        chs = parse(
            '#EXTINF:-1 tvg-id="Late.ir" tvg-chno="120" group-title="فارسی",4U TV\n'
            "https://cdn.test/live/480p/index.m3u8\n"
            '#EXTINF:-1 tvg-id="IRIB2.ir" tvg-chno="1" group-title="فارسی",IRIB 2\n'
            "https://ncdn.test/ek/tv2/live/1080p/index.m3u8\n"
            '#EXTINF:-1 tvg-id="IRIB3.ir" tvg-chno="2" group-title="فارسی",IRIB 3\n'
            "https://ncdn.test/ek/tv3/live/108050p/index.m3u8\n"
            '#EXTINF:-1 tvg-id="Num.in" tvg-chno="10" group-title="هندی",Channel 1080\n'
            "https://cdn.test/channels/1080/index.m3u8\n"
        )
        raw, count = to_lineup_json(chs)
        self.assertEqual(count, 4)
        rows = json.loads(raw)
        self.assertEqual([r["GuideNumber"] for r in rows], ["1", "2", "10", "120"])
        self.assertEqual([r["HD"] for r in rows], [1, 1, 0, 0])
        self.assertEqual([r["Favorite"] for r in rows], [1, 1, 1, 0])

    def test_persian_real_logos_and_aliases_present(self):
        overrides = json.loads((ROOT / "overrides.json").read_text(encoding="utf-8"))["channels"]
        for key in ("4Music.fr", "shahid-418308", "RaheNejatTV.us", "ArvanTV.ir"):
            self.assertTrue(overrides[key]["logo"].startswith("https://"))
        aliases = json.loads((ROOT / "epg_aliases.json").read_text(encoding="utf-8"))["channels"]
        self.assertEqual(aliases["4Music.fr"], "music")
        self.assertEqual(aliases["PersianaMusic.fr"], "music")
        self.assertIn("PlutoTV/it.xml.gz", "\n".join(PROJECT_EPG_SOURCES))
        self.assertIn("PlutoTV/ca.xml.gz", "\n".join(PROJECT_EPG_SOURCES))

    def test_profile_assigns_unique_tvg_chno_even_when_identity_differs_from_final(self):
        from iptv_builder.health import ProbeResult
        from iptv_builder.personalization import personalized_outputs
        from iptv_builder.selection import select_channels

        settings = load_settings(ROOT / "config.json")
        c_main = parse('#EXTINF:-1 tvg-id="Cheddar.us" tvg-chno="4340",Cheddar\nhttps://cdn.test/ch.m3u8\n')[0]
        c_alt = parse('#EXTINF:-1 tvg-id="CheddarNews.us",Cheddar News\nhttps://cdn.test/ch.m3u8\n')[0]
        c_extra = parse('#EXTINF:-1 tvg-id="Extra.us",Extra TV\nhttps://cdn.test/extra.m3u8\n')[0]
        ok = ProbeResult(status="healthy", reason="ok", resolution=1080, protocol="hls")
        results = {c.probe_key: ok for c in (c_main, c_alt, c_extra)}
        outputs, _ = personalized_outputs(
            settings,
            [c_alt, c_extra],
            [c_main],
            results,
            {},
            [],
            set(),
            {"test-prof": {"countries": [], "languages": [], "max_resolution": 0, "max_bitrate": 0}},
            (),
            select_channels,
        )
        prof_chs = parse(outputs["profile-test-prof.m3u"])
        chnos = [c.attrs.get("tvg-chno") for c in prof_chs]
        self.assertTrue(all(chnos))
        self.assertEqual(len(set(chnos)), len(prof_chs))
        self.assertIn("4340", chnos)


if __name__ == "__main__":
    unittest.main()
