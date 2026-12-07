"""Tests for enhanced ffmpeg/ffprobe playback telemetry, parallel sampling, and bot /probe."""

import json
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from iptv_builder.builder import _stable_report, _stats_text, summary_report
from iptv_builder.config import PlaybackOptions, load_settings
from iptv_builder.formats_export import to_lineup_json
from iptv_builder.playback import _STDERR_MARKER, sample, sample_channels, summarize_playback
from iptv_builder.telegram import message_text
from tests.helpers import channel, settings

ROOT = Path(__file__).resolve().parents[1]
BOT_ROOT = str(ROOT / "local_bot")
if BOT_ROOT not in sys.path:
    sys.path.insert(0, BOT_ROOT)

from iptv_bot.app import Bot  # noqa: E402
from iptv_bot.config import Config  # noqa: E402
from iptv_bot.probe import find_channel_in_m3u, format_probe_result, probe_stream  # noqa: E402
from iptv_bot.views import alerts_view, compact_report, health_view, summary  # noqa: E402

RICH_STREAMS = json.dumps(
    {
        "streams": [
            {
                "codec_type": "video",
                "codec_name": "h264",
                "width": 1920,
                "height": 1080,
                "avg_frame_rate": "50/1",
                "pix_fmt": "yuv420p",
                "field_order": "progressive",
                "bit_rate": "4200000",
            },
            {
                "codec_type": "audio",
                "codec_name": "aac",
                "channels": 2,
                "bit_rate": "128000",
                "tags": {"language": "fas"},
            },
            {"codec_type": "subtitle", "codec_name": "webvtt"},
        ],
        "format": {"bit_rate": "4500000"},
    }
).encode()

HEVC_10BIT_VIDEO_ONLY = json.dumps(
    {
        "streams": [
            {
                "codec_type": "video",
                "codec_name": "hevc",
                "width": 3840,
                "height": 2160,
                "r_frame_rate": "30000/1001",
                "pix_fmt": "yuv420p10le",
                "field_order": "tt",
            }
        ]
    }
).encode()


class FfmpegTelemetryTests(unittest.TestCase):
    def test_playback_options_workers_validation_and_repo_config(self):
        repo_cfg = load_settings(ROOT / "config.json")
        self.assertEqual(repo_cfg.playback.workers, 4)
        self.assertEqual(repo_cfg.playback.timeout, 35)
        self.assertEqual(repo_cfg.playback.max_channels, 36)
        self.assertTrue(repo_cfg.playback.detect_anomalies)
        with tempfile.TemporaryDirectory() as tmp:
            for bad in ({"workers": 0}, {"workers": 9}, {"workers": 2.5}, {"detect_anomalies": 1}):
                p = Path(tmp) / "cfg.json"
                p.write_text(json.dumps({"playback": bad}), encoding="utf-8")
                with self.assertRaises(ValueError):
                    load_settings(p)

    @patch("iptv_builder.playback.shutil.which", side_effect=lambda name: "/bin/" + name)
    @patch(
        "iptv_builder.playback._run",
        side_effect=[
            (0, RICH_STREAMS),
            (
                0,
                b"out_time_us=3000000\nspeed=2.15x\nprogress=end\n"
                + _STDERR_MARKER
                + b"[blackdetect @ 0x1] black_start:0 black_end:0.4 black_duration:0.4\n",
            ),
        ],
    )
    def test_rich_ffprobe_fields_no_readrate_and_ignores_brief_fade(self, run, which):
        cfg = settings(playback=PlaybackOptions(enabled=True, seconds=3, timeout=35))
        res = sample(channel(), cfg)
        self.assertEqual(res["status"], "decoded")
        self.assertEqual(res["resolution"], 1080)
        self.assertEqual(res["width"], 1920)
        self.assertEqual(res["fps"], 50.0)
        self.assertEqual(res["bitrate"], 4500000)
        self.assertEqual(res["audio_channels"], 2)
        self.assertEqual(res["audio_languages"], ["fas"])
        self.assertEqual(res["subtitles"], 1)
        self.assertEqual(res["tv_compat"], "universal")
        self.assertEqual(res["speed"], 2.15)
        self.assertIn("probe_ms", res)
        self.assertNotIn("anomalies", res)
        ff_cmd = run.call_args_list[1].args[0]
        self.assertNotIn("-readrate", ff_cmd)
        self.assertIn("-vf", ff_cmd)
        self.assertIn("-af", ff_cmd)
        self.assertNotIn("file", ff_cmd[ff_cmd.index("-protocol_whitelist") + 1].split(","))

    @patch("iptv_builder.playback.shutil.which", side_effect=lambda name: "/bin/" + name)
    @patch(
        "iptv_builder.playback._run",
        side_effect=[
            (0, RICH_STREAMS),
            (
                0,
                b"out_time_us=3000000\nprogress=end\n"
                + _STDERR_MARKER
                + b"[blackdetect @ 0x1] black_start:0 black_end:2.8 black_duration:2.8\n"
                + b"[freezedetect @ 0x2] lavfi.freezedetect.freeze_start: 0.1\n"
                + b"[silencedetect @ 0x3] silence_start: 0 silence_duration: 2.9\n",
            ),
        ],
    )
    def test_detects_black_frozen_silent_without_changing_decoded_status(self, run, which):
        cfg = settings(playback=PlaybackOptions(enabled=True, seconds=3, timeout=35))
        res = sample(channel(), cfg)
        self.assertEqual(res["status"], "decoded")
        self.assertEqual(res["anomalies"], ["black", "frozen", "silent"])
        self.assertIn("anomalies:", res["reason"])

    @patch("iptv_builder.playback.shutil.which", side_effect=lambda name: "/bin/" + name)
    @patch(
        "iptv_builder.playback._run",
        side_effect=[
            (0, HEVC_10BIT_VIDEO_ONLY),
            (0, b"out_time_us=3000000\nprogress=end\n" + _STDERR_MARKER),
        ],
    )
    def test_hevc_10bit_interlaced_and_no_audio_anomaly(self, run, which):
        cfg = settings(playback=PlaybackOptions(enabled=True, seconds=3))
        res = sample(channel(), cfg)
        self.assertEqual(res["status"], "decoded")
        self.assertTrue(res["hdr_or_10bit"])
        self.assertTrue(res["interlaced"])
        self.assertEqual(res["tv_compat"], "modern")
        self.assertEqual(res["fps"], 29.97)
        self.assertEqual(res["anomalies"], ["no_audio"])
        ff_cmd = run.call_args_list[1].args[0]
        self.assertIn("-vf", ff_cmd)
        self.assertNotIn("-af", ff_cmd)

    @patch("iptv_builder.playback.sample")
    def test_parallel_priority_streaks_summary_and_backup_probe(self, mock_sample):
        fav = channel(tvg_id="Fav.ir", name="Fav", group="ورزشی", url="https://s.test/fav")
        backup = channel(tvg_id="Fav.ir", name="Fav [جایگزین]", group="ورزشی", url="https://b.test/secret")
        fa = channel(
            tvg_id="Iran.ir", name="Iran", group="فارسی - تلویزیون", url="https://s.test/ir"
        )
        other = channel(tvg_id="Other.us", name="Other", group="News", url="https://s.test/us")

        def fake_sample(ch, cfg):
            if ch.url == fav.url:
                return {"status": "timeout", "reason": "slow"}
            if ch.url == backup.url:
                return {"status": "decoded", "reason": "ok"}
            if ch.url == fa.url:
                return {"status": "decoded", "anomalies": ["silent"], "reason": "silent"}
            return {"status": "decoded", "reason": "ok"}

        mock_sample.side_effect = fake_sample
        cfg = settings(playback=PlaybackOptions(enabled=True, max_channels=3, workers=3))
        prev = {fav.probe_key: {"issue_streak": 1, "checked_at": "2026-12-01T00:00:00+00:00"}}
        rep, state = sample_channels(
            [other, fa, fav],
            cfg,
            prev,
            priority_ids={fav.identity},
            alternatives={fav.identity: backup},
        )
        self.assertEqual(
            [s["identity"] for s in rep["samples"]],
            [fav.identity, fa.identity, other.identity],
        )
        self.assertEqual(rep["samples"][0]["issue_streak"], 2)
        self.assertTrue(rep["samples"][0]["repeated_issue"])
        self.assertEqual(rep["samples"][0]["backup_status"], "decoded")
        self.assertNotIn("https://b.test/secret", json.dumps(rep))
        self.assertEqual(rep["summary"]["decoded"], 2)
        self.assertEqual(rep["summary"]["timeout"], 1)
        self.assertEqual(rep["summary"]["silent"], 1)
        self.assertEqual(rep["summary"]["repeated_issues"], 1)
        self.assertEqual(state[fav.probe_key]["issue_streak"], 2)

    def test_summary_stats_telegram_stable_report_and_lineup_hd_from_ffprobe(self):
        samples = [
            {
                "identity": "id:a.ir",
                "name": "Channel A",
                "status": "decoded",
                "resolution": 720,
                "probe_ms": 1200,
                "speed": 2.4,
                "checked_at": "2026-12-06T00:00:00Z",
            },
            {
                "identity": "id:b.ir",
                "name": "Channel B",
                "status": "decoded",
                "anomalies": ["black"],
                "issue_streak": 2,
                "repeated_issue": True,
                "backup_status": "decoded",
                "probe_ms": 3400,
                "speed": 1.1,
                "checked_at": "2026-12-06T00:00:05Z",
            },
        ]
        report = {
            "generated_at": "2026-12-06T00:00:00Z",
            "channels": 2,
            "added": 0,
            "removed": 0,
            "checked_links": 2,
            "retained_unverified": 0,
            "unavailable_links": [],
            "groups": {"فارسی - تلویزیون": 2},
            "channel_catalog": [
                {"identity": "id:a.ir", "name": "Channel A", "group": "فارسی - تلویزیون", "status": "healthy", "language": "fa", "resolution": 720},
                {"identity": "id:b.ir", "name": "Channel B", "group": "فارسی - تلویزیون", "status": "healthy", "language": "fa", "resolution": 480},
            ],
            "playback": {
                "enabled": True,
                "sampled": 2,
                "total_channels": 2,
                "summary": summarize_playback(samples),
                "samples": samples,
            },
        }
        sr = summary_report(report)
        self.assertTrue(sr["playback"]["enabled"])
        self.assertEqual(sr["playback"]["summary"]["black"], 1)
        self.assertEqual(len(sr["playback"]["issues"]), 1)
        self.assertEqual(sr["playback"]["issues"][0]["backup_status"], "decoded")
        self.assertIn("Playback (ffmpeg): 2/2 decoded", _stats_text(report))
        self.assertIn("black=1", _stats_text(report))
        tg = message_text(report, "owner/repo", "123")
        self.assertIn("تست واقعی پخش (ffmpeg): 2/2 سالم", tg)
        self.assertIn("سیاه: 1", tg)

        # Volatile probe_ms/speed/checked_at do not alter stable report equality.
        report2 = json.loads(json.dumps(report))
        report2["playback"]["samples"][0]["probe_ms"] = 9999
        report2["playback"]["samples"][0]["speed"] = 0.9
        self.assertEqual(_stable_report(report), _stable_report(report2))

        # lineup.json promotes Channel A (no 720p in name/URL) using catalog resolution from ffprobe.
        ch_a = channel(
            tvg_id="A.ir",
            name="Persiana Cinema",
            url="https://cinehls.persiana.live/hls/stream.m3u8",
        ).with_attribute("tvg-chno", "15")
        ch_b = channel(
            tvg_id="B.ir",
            name="SD Channel",
            url="https://sd.example.test/stream.m3u8",
        ).with_attribute("tvg-chno", "16")
        raw, count = to_lineup_json([ch_a, ch_b], report["channel_catalog"])
        self.assertEqual(count, 2)
        rows = json.loads(raw)
        self.assertEqual(rows[0]["HD"], 1)
        self.assertEqual(rows[1]["HD"], 0)


class LocalBotProbeTests(unittest.TestCase):
    SAMPLE_M3U = (
        '#EXTM3U\n'
        '#EXTINF:-1 tvg-chno="1" tvg-id="IRIB2.ir" group-title="فارسی - تلویزیون",IRIB 2\n'
        '#EXTVLCOPT:http-user-agent=TestAgent/1.0\n'
        'https://stream.example.test/irib2.m3u8|Referer=https://ref.test/\n'
        '#EXTINF:-1 tvg-chno="2" tvg-id="Bad.ir",Bad Local\n'
        'file:///etc/passwd\n'
    )

    def test_find_channel_parses_headers_and_rejects_file_scheme(self):
        ch, total = find_channel_in_m3u(self.SAMPLE_M3U, "#1")
        self.assertEqual(total, 1)
        self.assertEqual(ch["name"], "IRIB 2")
        self.assertEqual(ch["headers"]["user-agent"], "TestAgent/1.0")
        self.assertEqual(ch["headers"]["referer"], "https://ref.test/")
        ch_bad, _ = find_channel_in_m3u(self.SAMPLE_M3U, "Bad Local")
        self.assertIsNone(ch_bad)

    @patch("iptv_bot.probe._is_public_host", return_value=True)
    @patch("iptv_bot.probe.shutil.which", return_value=None)
    def test_probe_missing_ffmpeg_returns_install_guide(self, which, _pub):
        res, photo = probe_stream("https://stream.example.test/irib2.m3u8")
        self.assertEqual(res["status"], "unavailable")
        self.assertIsNone(photo)
        msg = format_probe_result({"name": "IRIB 2"}, res)
        self.assertIn("winget install Gyan.FFmpeg", msg)
        self.assertNotIn("stream.example.test", msg)

    @patch("iptv_bot.probe._is_public_host", return_value=True)
    @patch("iptv_bot.probe.shutil.which", side_effect=lambda name: "/bin/" + name)
    def test_probe_decoded_with_temporary_snapshot_and_bot_command(self, which, _pub):
        def fake_run(cmd, timeout):
            if cmd[0].endswith("ffprobe"):
                return 0, RICH_STREAMS, b""
            if "-frames:v" in cmd:
                Path(cmd[-1]).write_bytes(b"\xff\xd8\xff\xe0FAKEJPEG")
                return 0, b"", b""
            return 0, b"out_time_us=3000000\nspeed=1.8x\n", b""

        with patch("iptv_bot.probe._run_tool", side_effect=fake_run):
            res, img = probe_stream("https://stream.example.test/irib2.m3u8", snapshot=True)
        self.assertEqual(res["status"], "decoded")
        self.assertEqual(img, b"\xff\xd8\xff\xe0FAKEJPEG")
        formatted = format_probe_result({"name": "IRIB 2", "chno": "1"}, res)
        self.assertIn("1080p", formatted)
        self.assertIn("50.0 fps", formatted)
        self.assertNotIn("stream.example.test", formatted)

        class FakeTG:
            def __init__(self):
                self.sent = []
                self.photos = []
                self.answers = []

            def send(self, chat_id, text, markup=None):
                self.sent.append((chat_id, text, markup))

            def send_photo(self, chat_id, filename, data, caption=""):
                self.photos.append((chat_id, filename, data, caption))

            def answer_callback(self, cb_id, text=""):
                self.answers.append((cb_id, text))

        class FakeGH:
            def playlist_file(self, filename, *, maximum=4 * 1024 * 1024):
                return LocalBotProbeTests.SAMPLE_M3U.encode("utf-8")

        with tempfile.TemporaryDirectory() as tmp:
            cfg = Config(
                token="123456:TEST_TOKEN_PLACEHOLDER_NOT_REAL_0001",
                repository="4kings6114/IPTV",
                owner_chat_id=42,
            )
            tg = FakeTG()
            bot = Bot(cfg, Path(tmp), telegram=tg, github=FakeGH())
            with patch("iptv_bot.probe._run_tool", side_effect=fake_run):
                # Text probe shows inline screenshot button
                bot.handle_update(
                    {
                        "message": {
                            "chat": {"id": 42, "type": "private"},
                            "from": {"id": 42, "is_bot": False},
                            "text": "/probe irib 2",
                        }
                    }
                )
                self.assertEqual(len(tg.sent), 1)
                self.assertEqual(
                    tg.sent[0][2]["inline_keyboard"][0][0]["callback_data"], "probe:snap:1"
                )
                # Stranger callback is ignored
                bot.handle_update(
                    {
                        "callback_query": {
                            "id": "cb-bad",
                            "from": {"id": 999, "is_bot": False},
                            "message": {"chat": {"id": 999, "type": "private"}},
                            "data": "probe:snap:1",
                        }
                    }
                )
                self.assertEqual(len(tg.photos), 0)
                # Owner callback sends temporary snapshot photo
                bot.handle_update(
                    {
                        "callback_query": {
                            "id": "cb-ok",
                            "from": {"id": 42, "is_bot": False},
                            "message": {"chat": {"id": 42, "type": "private"}},
                            "data": "probe:snap:1",
                        }
                    }
                )
                self.assertEqual(len(tg.photos), 1)
                self.assertEqual(tg.photos[0][2], b"\xff\xd8\xff\xe0FAKEJPEG")
                self.assertNotIn("stream.example.test", tg.photos[0][3])
                # Ensure no stream URL was written into data dir
                for f in Path(tmp).rglob("*"):
                    if f.is_file():
                        self.assertNotIn("stream.example.test", f.read_text(errors="ignore"))

    def test_bot_views_surface_compact_playback_summary_and_issues(self):
        raw = {
            "channels": 10,
            "generated_at": "2026-12-06T00:00:00Z",
            "channel_catalog": [],
            "groups": {},
            "playback": {
                "enabled": True,
                "sampled": 36,
                "total_channels": 10,
                "summary": {"decoded": 34, "timeout": 1, "failed": 1, "black": 1},
                "issues": [
                    {
                        "identity": "id:x.ir",
                        "name": "Channel X",
                        "status": "decoded",
                        "anomalies": ["black"],
                        "issue_streak": 2,
                        "repeated_issue": True,
                        "backup_status": "decoded",
                    }
                ],
            },
        }
        rep = compact_report(raw)
        self.assertTrue(rep["playback"]["enabled"])
        self.assertIn("34/36 سالم", health_view(rep))
        self.assertIn("سیاه: 1", health_view(rep))
        alerts = alerts_view(rep)
        self.assertIn("Channel X", alerts)
        self.assertIn("تکراری ×2", alerts)
        self.assertIn("بکاپ: decoded", alerts)
        cfg = Config(
            token="123456:TEST_TOKEN_PLACEHOLDER_NOT_REAL_0001",
            repository="4kings6114/IPTV",
            owner_chat_id=42,
        )
        self.assertIn("تست واقعی ffmpeg: 34/36 سالم", summary(cfg, rep, "a" * 40))


if __name__ == "__main__":
    unittest.main()
