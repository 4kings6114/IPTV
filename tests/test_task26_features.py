"""Unit tests for Task 26 IPTV upgrades: HLS/HEVC ranking, bitrate fix, gaming/poker, English groups, profiles, and bot /clip."""

import json
import sys
import tempfile
import unittest
from datetime import datetime, timedelta, timezone
from pathlib import Path
from unittest import mock

from iptv_builder import catalog as g
from iptv_builder.classification import classify, load_overrides
from iptv_builder.config import load_settings
from iptv_builder.formats_export import export_all, to_english_groups_m3u
from iptv_builder.health import ProbeResult, is_webpage_video_url
from iptv_builder.icons import ICON_SLUGS, icon_slug_for
from iptv_builder.m3u import parse
from iptv_builder.personalization import load_personalization, personalized_outputs
from iptv_builder.playback import _parse_ffprobe
from iptv_builder.selection import assign_channel_numbers, select_channels
from iptv_builder.site import BASE_PLAYLISTS
from tests.helpers import channel, settings

ROOT = Path(__file__).resolve().parents[1]
if str(ROOT / "local_bot") not in sys.path:
    sys.path.insert(0, str(ROOT / "local_bot"))

from iptv_bot.app import Bot  # noqa: E402
from iptv_bot.config import Config  # noqa: E402
from iptv_bot.probe import (  # noqa: E402
    clamp_clip_seconds,
    format_clip_caption,
    parse_clip_argument,
    probe_stream,
    record_clip,
)
from iptv_bot.views import links_text, resolve_download  # noqa: E402


def _stable_history(probe_key: str, days: int = 5) -> dict:
    now = datetime.now(timezone.utc)
    daily = [
        {"date": (now - timedelta(days=i)).date().isoformat(), "ok": 4, "failed": 0}
        for i in range(days)
    ]
    return {probe_key: {"daily": daily, "checked_at": now.isoformat(), "consecutive_failures": 0}}


class SelectionCompatAndQualityTests(unittest.TestCase):
    def test_hls_beats_older_higher_stability_hevc_dash(self):
        mpd = channel(
            tvg_id="BBCPersian.uk@SD",
            name="BBC Persian (1080p)",
            url="https://cdn.example/bbc/hevc_iptv_mse_v0.mpd",
        )
        hls = channel(
            tvg_id="BBCPersian.uk@SD",
            name="BBC Persian (1080p)",
            url="https://cdn.example/bbc/mobile_wifi_main_hd_abr_v2.m3u8",
        )
        results = {
            mpd.probe_key: ProbeResult("healthy", "dash", 1080, protocol="dash"),
            hls.probe_key: ProbeResult("healthy", "hls", 1080, protocol="hls"),
        }
        history = _stable_history(mpd.probe_key, days=10)
        chosen = select_channels([mpd, hls], results, history, [mpd], settings()).channels[0]
        self.assertEqual(chosen.url, hls.url)

    def test_hevc_dash_still_selected_when_sole_healthy_stream(self):
        mpd = channel(
            tvg_id="BBCPersian.uk@SD",
            name="BBC Persian (1080p)",
            url="https://cdn.example/bbc/hevc_iptv_mse_v0.mpd",
        )
        results = {mpd.probe_key: ProbeResult("healthy", "dash", 1080, protocol="dash")}
        chosen = select_channels([mpd], results, {}, [], settings()).channels
        self.assertEqual(len(chosen), 1)
        self.assertEqual(chosen[0].url, mpd.url)

    def test_url_resolution_hint_and_sub_sd_demotion(self):
        low_240 = channel(
            tvg_id="IRIB4.ir",
            name="IRIB TV4",
            url="https://live-a.example/tv4/live/240p/index.m3u8",
        )
        mid_576 = channel(
            tvg_id="IRIB4.ir",
            name="IRIB TV4",
            url="https://live-z.example/tv4/live/576p/index.m3u8",
        )
        results = {
            low_240.probe_key: ProbeResult("healthy", "hls", 0, protocol="hls"),
            mid_576.probe_key: ProbeResult("healthy", "hls", 0, protocol="hls"),
        }
        history = _stable_history(low_240.probe_key, days=7)
        chosen = select_channels([low_240, mid_576], results, history, [low_240], settings()).channels[0]
        self.assertEqual(chosen.url, mid_576.url)

        # If 576p fails, healthy 240p is still retained.
        results[mid_576.probe_key] = ProbeResult("http_error", "HTTP 404", 0)
        fallback = select_channels([low_240, mid_576], results, history, [], settings()).channels[0]
        self.assertEqual(fallback.url, low_240.url)

    def test_url_resolution_hint_ranks_1080p_above_540p_at_equal_stability(self):
        sd = channel(
            tvg_id="iFilmPersian.ir",
            name="iFilm Persian",
            url="https://a.example/hls/ifilmfa.m3u8",
        )
        fhd = channel(
            tvg_id="iFilmPersian.ir",
            name="iFilm Persian",
            url="https://z.example/ek/ifilm/live/1080p/index.m3u8",
        )
        results = {
            sd.probe_key: ProbeResult("healthy", "hls", 540, protocol="hls"),
            fhd.probe_key: ProbeResult("healthy", "hls", 0, protocol="hls"),
        }
        chosen = select_channels([sd, fhd], results, {}, [], settings()).channels[0]
        self.assertEqual(chosen.url, fhd.url)


class AudioOnlyBitrateFixTests(unittest.TestCase):
    def test_builder_ffprobe_skips_audio_only_bitrate_for_video_stream(self):
        data = {
            "format": {},
            "streams": [
                {"codec_type": "video", "codec_name": "h264", "width": 1920, "height": 1080},
                {"codec_type": "audio", "codec_name": "aac", "bit_rate": "127875", "channels": 2},
            ],
        }
        parsed = _parse_ffprobe(data)
        self.assertNotIn("bitrate", parsed)
        self.assertEqual(parsed["resolution"], 1080)

    def test_builder_ffprobe_keeps_bitrate_when_video_or_format_present_or_audio_only(self):
        with_video_br = _parse_ffprobe(
            {
                "format": {},
                "streams": [
                    {"codec_type": "video", "codec_name": "h264", "height": 1080, "bit_rate": "3000000"},
                    {"codec_type": "audio", "codec_name": "aac", "bit_rate": "128000"},
                ],
            }
        )
        self.assertEqual(with_video_br["bitrate"], 3128000)

        audio_only = _parse_ffprobe(
            {
                "format": {},
                "streams": [
                    {"codec_type": "audio", "codec_name": "aac", "bit_rate": "128000"},
                ],
            }
        )
        self.assertEqual(audio_only["bitrate"], 128000)

    def test_local_bot_probe_skips_audio_only_bitrate_for_video_stream(self):
        ffprobe_json = json.dumps(
            {
                "format": {},
                "streams": [
                    {"codec_type": "video", "codec_name": "h264", "width": 1920, "height": 1080},
                    {"codec_type": "audio", "codec_name": "aac", "bit_rate": "127875", "channels": 2},
                ],
            }
        ).encode("utf-8")

        def fake_run(cmd, timeout):
            if "ffprobe" in cmd[0]:
                return 0, ffprobe_json, b""
            return 0, b"out_time_us=3000000\nspeed=1.0x\n", b""

        with (
            mock.patch("iptv_bot.probe._is_public_host", return_value=True),
            mock.patch("iptv_bot.probe.shutil.which", side_effect=lambda x: f"/usr/bin/{x}"),
            mock.patch("iptv_bot.probe._run_tool", side_effect=fake_run),
        ):
            res, _ = probe_stream("https://stream.example/live.m3u8")
        self.assertEqual(res["status"], "decoded")
        self.assertNotIn("bitrate", res)


class GamingPokerAndEnglishGroupsTests(unittest.TestCase):
    def test_gaming_esports_and_poker_classification_and_non_esports_exclusion(self):
        gaming_samples = [
            ("Team Liquid (1080p)", "us", "en", ""),
            ("PokerGO", "us", "en", "sports"),
            ("Triton Poker", "us", "en", "sports"),
            ("World Poker Tour (1080p)", "us", "en", "sports"),
            ("Gametoon (720p)", "nl", "en", "entertainment"),
            ("Super! Gaming – Pluto TV", "it", "it", "kids"),
            ("Retake E-sport Live", "se", "sv", "sports"),
            ("Pluto TV E-Sports", "mx", "es", "sports"),
            ("Esports Edge (1080p)", "us", "en", ""),
            ("Game Streaming Live", "us", "en", "sports"),
            ("Gaming Stream TV", "us", "en", "sports"),
            ("Video Game Heroes (1080p)", "uk", "en", ""),
            ("IGN Video Games", "us", "en", ""),
            ("ESTV Esports TV", "us", "en", ""),
            ("Pluto TV Pixel World", "us", "en", ""),
            ("pocket.watch Game-On", "us", "en", "kids"),
            ("Sensical Gaming (1080p)", "us", "en", ""),
            ("Dungeons & Dragons Adventures (1080p)", "us", "en", ""),
        ]
        for name, country, lang, cat in gaming_samples:
            self.assertEqual(
                classify(name, country, lang, cat),
                g.GAMING,
                f"Expected GAMING for {name!r} (cat={cat!r})",
            )

        # Regional general/entertainment channels named ES TV / ESTV must NOT match gaming.
        self.assertNotEqual(classify("ES TV (720p)", "tr", "tr", ""), g.GAMING)
        self.assertNotEqual(classify("ESTV (420p)", "hu", "hu", "general"), g.GAMING)
        self.assertNotEqual(classify("ES.TV", "us", "en", "entertainment"), g.GAMING)
        self.assertNotEqual(classify("Game Show Network", "us", "en", "sports"), g.GAMING)

    def test_catalog_split_icon_chno_and_english_group_completeness(self):
        self.assertIn(g.GAMING, g.ORDER)
        self.assertEqual(g.SPLIT["gaming.m3u"], {g.GAMING})
        self.assertIn("gaming.m3u", BASE_PLAYLISTS)
        self.assertIn("gaming", ICON_SLUGS)
        ch = channel(name="PokerGO", group=g.GAMING, url="https://cdn.example/poker.m3u8")
        self.assertEqual(icon_slug_for(ch), "gaming")
        numbered = assign_channel_numbers([ch], set())
        self.assertEqual(numbered[0].attrs["tvg-chno"], "1120")
        for group_name in g.ORDER:
            self.assertIn(group_name, g.ENGLISH_GROUPS)
            self.assertTrue(g.ENGLISH_GROUPS[group_name].isascii())

    def test_to_english_groups_m3u_and_export_all(self):
        raw = (
            '#EXTM3U url-tvg="https://example.org/guide.xml.gz"\n'
            f'#EXTINF:-1 tvg-id="IRIB1.ir" tvg-chno="1" group-title="{g.FA_TV}",IRIB TV1\n'
            "https://public.example/tv1.m3u8\n"
            f'#EXTINF:-1 tvg-id="PokerGo.us" tvg-chno="1120" group-title="{g.GAMING}",PokerGO\n'
            "https://public.example/pokergo.m3u8\n"
            '#EXTINF:-1 tvg-id="Priv.us" group-title="ورزشی",Private\n'
            "https://private.example/live.m3u8?token=secret123\n"
        )
        rendered, count = to_english_groups_m3u(raw)
        self.assertEqual(count, 2)
        self.assertIn('group-title="Persian - Movies & Series"', rendered)
        self.assertIn('group-title="esport -poker"', rendered)
        self.assertNotIn("secret123", rendered)
        self.assertIn('tvg-chno="1120"', rendered)

        with tempfile.TemporaryDirectory() as tmp:
            src = Path(tmp) / "playlist.m3u"
            out = Path(tmp) / "out"
            src.write_text(raw, encoding="utf-8")
            summary = export_all(src, out)
            self.assertEqual(summary["playlist-en-groups.m3u"], 2)
            self.assertTrue((out / "playlist-en-groups.m3u").is_file())

    def test_prefer_high_fps_profile_sorting_and_repo_configs_valid(self):
        a = channel(tvg_id="SportA.us", name="Alpha Sport (1080p)", group=g.SPORT, url="https://s.test/a.m3u8")
        b = channel(tvg_id="SportB.us", name="Beta Sport (1080p)", group=g.SPORT, url="https://s.test/b.m3u8")
        c = channel(tvg_id="SportC.us", name="Gamma Sport (1080p)", group=g.SPORT, url="https://s.test/c.m3u8")
        results = {
            a.probe_key: ProbeResult("healthy", "hls", 1080, protocol="hls"),
            b.probe_key: ProbeResult("healthy", "hls", 1080, protocol="hls"),
            c.probe_key: ProbeResult("healthy", "hls", 1080, protocol="hls"),
        }
        fps_map = {a.probe_key: 25.0, b.probe_key: 50.0, c.probe_key: 60.0}
        profiles = {
            "sports-hd": {
                "languages": [],
                "countries": [],
                "groups": [g.SPORT],
                "max_resolution": 0,
                "min_resolution": 720,
                "max_bitrate": 0,
                "prefer_high_fps": True,
            }
        }
        outs, _ = personalized_outputs(
            settings(),
            [a, b, c],
            [a, b, c],
            results,
            {},
            [],
            set(),
            profiles,
            (),
            select_channels,
            playback_fps=fps_map,
        )
        names = [item.name for item in parse(outs["profile-sports-hd.m3u"])]
        self.assertEqual(names, ["Gamma Sport (1080p)", "Beta Sport (1080p)", "Alpha Sport (1080p)"])

        # Validate actual repository config files!
        cfg = load_settings(ROOT / "config.json")
        _, loaded_profiles = load_personalization(cfg, ROOT)
        for pname in ("persian-hd", "sports-hd", "gaming-poker"):
            self.assertIn(pname, loaded_profiles)
        overrides = load_overrides(ROOT / "overrides.json")
        self.assertIn("thats80s.uk", overrides["channels"])
        self.assertIn("stingray euro hits", overrides["names"])
        aliases = json.loads((ROOT / "epg_aliases.json").read_text(encoding="utf-8"))
        self.assertEqual(aliases["channels"]["PokerGo.us"], "5fc54366b04b2300072e31af")
        manual_channels = parse((ROOT / "manual.m3u").read_text(encoding="utf-8"))
        self.assertFalse(any(is_webpage_video_url(ch.request_url) for ch in manual_channels))


class _FakeTelegram:
    def __init__(self):
        self.messages = []
        self.videos = []
        self.answers = []

    def send(self, chat_id, text, keyboard=None):
        self.messages.append((chat_id, text, keyboard))

    def send_video(self, chat_id, filename, data, caption="", duration=0):
        self.videos.append((chat_id, filename, data, caption, duration))

    def answer_callback(self, cb_id, text=""):
        self.answers.append((cb_id, text))


class _FakeGitHub:
    def __init__(self, m3u_text: str):
        self._m3u = m3u_text.encode("utf-8")

    def playlist_file(self, filename, *, maximum=4 * 1024 * 1024):
        return self._m3u


class LocalBotClipAndLinksTests(unittest.TestCase):
    def test_clip_seconds_clamping_and_argument_parsing(self):
        self.assertEqual(clamp_clip_seconds(2), 5)
        self.assertEqual(clamp_clip_seconds(10), 10)
        self.assertEqual(clamp_clip_seconds(99), 15)
        self.assertEqual(clamp_clip_seconds("bad"), 8)

        self.assertEqual(parse_clip_argument("#1 12"), ("#1", 12))
        self.assertEqual(parse_clip_argument("12 #1"), ("#1", 12))
        self.assertEqual(parse_clip_argument("irib 2 20"), ("irib 2", 15))
        self.assertEqual(parse_clip_argument("irib 2 3"), ("irib 2", 5))
        self.assertEqual(parse_clip_argument("#5"), ("#5", 8))
        self.assertEqual(parse_clip_argument(""), ("", 8))

    def test_record_clip_fallback_transcode_size_cap_and_temp_cleanup(self):
        bad_res, bad_bytes = record_clip("file:///etc/passwd", seconds=8)
        self.assertEqual(bad_res["status"], "failed")
        self.assertIsNone(bad_bytes)

        created_dirs = []

        def fake_run(cmd, timeout):
            out_path = Path(cmd[-1])
            created_dirs.append(out_path.parent)
            if "copy" in cmd:
                return 1, b"", b"mux error"
            out_path.write_bytes(b"\x00\x00\x00\x18ftypmp42FAKECLIP")
            return 0, b"", b""

        with (
            mock.patch("iptv_bot.probe._is_public_host", return_value=True),
            mock.patch("iptv_bot.probe.shutil.which", return_value="/usr/bin/ffmpeg"),
            mock.patch("iptv_bot.probe._run_tool", side_effect=fake_run),
        ):
            res, data = record_clip("https://secret.example/token=xyz/live.m3u8", seconds=10)
        self.assertEqual(res["status"], "ok")
        self.assertEqual(res["mode"], "transcode")
        self.assertEqual(res["seconds"], 10)
        self.assertIsNotNone(data)
        self.assertTrue(created_dirs and all(not d.exists() for d in created_dirs))
        caption = format_clip_caption({"name": "IRIB TV1", "chno": "1"}, res)
        self.assertNotIn("secret.example", caption)
        self.assertNotIn("token=xyz", caption)

        # Oversized (>12 MB) clip rejected
        def fake_huge(cmd, timeout):
            Path(cmd[-1]).write_bytes(b"0" * (12 * 1024 * 1024 + 1))
            return 0, b"", b""

        with (
            mock.patch("iptv_bot.probe._is_public_host", return_value=True),
            mock.patch("iptv_bot.probe.shutil.which", return_value="/usr/bin/ffmpeg"),
            mock.patch("iptv_bot.probe._run_tool", side_effect=fake_huge),
        ):
            over_res, over_data = record_clip("https://cdn.example/live.m3u8", seconds=8)
        self.assertEqual(over_res["status"], "failed")
        self.assertIsNone(over_data)

    def test_bot_clip_command_callback_owner_only_and_aliases(self):
        m3u = (
            "#EXTM3U\n"
            '#EXTINF:-1 tvg-chno="1" tvg-id="IRIB1.ir" group-title="فارسی - تلویزیون",IRIB TV1\n'
            "https://cdn.example/tv1.m3u8\n"
        )
        cfg = Config(
            token="123456:TEST_TOKEN_PLACEHOLDER_NOT_REAL_0001",
            repository="4kings6114/IPTV",
            branch="main",
            owner_chat_id=42,
        )
        tg = _FakeTelegram()
        gh = _FakeGitHub(m3u)
        with tempfile.TemporaryDirectory() as tmp:
            bot = Bot(cfg, Path(tmp), telegram=tg, github=gh)
            # Non-owner is silently ignored for /clip and callback
            bot.handle_update(
                {
                    "message": {
                        "chat": {"id": 999, "type": "private"},
                        "from": {"id": 999, "is_bot": False},
                        "text": "/clip #1 8",
                    }
                }
            )
            bot.handle_update(
                {
                    "callback_query": {
                        "id": "cb-bad",
                        "from": {"id": 999, "is_bot": False},
                        "message": {"chat": {"id": 999, "type": "private"}},
                        "data": "probe:clip:1",
                    }
                }
            )
            self.assertFalse(tg.videos)
            self.assertFalse(tg.messages)

            fake_clip = ({"status": "ok", "seconds": 10, "bytes": 1024, "mode": "copy"}, b"MP4DATA")
            with mock.patch("iptv_bot.app.record_clip", return_value=fake_clip):
                bot.handle_update(
                    {
                        "message": {
                            "chat": {"id": 42, "type": "private"},
                            "from": {"id": 42, "is_bot": False},
                            "text": "/clip #1 10",
                        }
                    }
                )
            self.assertEqual(len(tg.videos), 1)
            self.assertEqual(tg.videos[0][1], "clip.mp4")
            self.assertEqual(tg.videos[0][4], 10)
            self.assertNotIn("cdn.example", tg.videos[0][3])

            # /probe exposes both snap and clip buttons
            fake_probe = ({"status": "decoded", "video": True, "resolution": 1080}, None)
            with mock.patch("iptv_bot.app.probe_stream", return_value=fake_probe):
                bot.handle_update(
                    {
                        "message": {
                            "chat": {"id": 42, "type": "private"},
                            "from": {"id": 42, "is_bot": False},
                            "text": "/probe #1",
                        }
                    }
                )
            kb_row = tg.messages[-1][2]["inline_keyboard"][0]
            self.assertEqual([b["callback_data"] for b in kb_row], ["probe:snap:1", "probe:clip:1"])

            # Callback probe:clip:1 triggers clip
            with mock.patch("iptv_bot.app.record_clip", return_value=fake_clip):
                bot.handle_update(
                    {
                        "callback_query": {
                            "id": "cb-ok",
                            "from": {"id": 42, "is_bot": False},
                            "message": {"chat": {"id": 42, "type": "private"}},
                            "data": "probe:clip:1",
                        }
                    }
                )
            self.assertEqual(len(tg.videos), 2)

        # Verify download aliases & GitHub Pages URL for playlist-en-groups.m3u
        self.assertEqual(resolve_download("gaming"), "gaming.m3u")
        self.assertEqual(resolve_download("esports"), "gaming.m3u")
        self.assertEqual(resolve_download("poker"), "gaming.m3u")
        self.assertEqual(resolve_download("gaming-poker"), "profile-gaming-poker.m3u")
        self.assertEqual(resolve_download("persian-hd"), "profile-persian-hd.m3u")
        self.assertEqual(resolve_download("sports-hd"), "profile-sports-hd.m3u")
        self.assertEqual(resolve_download("en-groups"), "playlist-en-groups.m3u")
        self.assertEqual(resolve_download("ltr"), "playlist-en-groups.m3u")
        all_links = links_text(cfg)
        self.assertIn("https://4kings6114.github.io/IPTV/playlist-en-groups.m3u", all_links)
        self.assertNotIn("raw.githubusercontent.com/4kings6114/IPTV/main/playlist-en-groups.m3u", all_links)


if __name__ == "__main__":
    unittest.main()
