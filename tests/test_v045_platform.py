"""Tests for v0.4.5 platform improvements: source scoring, trend history, reporting refactor,
dashboard APK card / SVG trends, expanded Persian EPG aliases, and local_bot /important & PAT auth.
"""

import json
import sys
import tempfile
import unittest
from datetime import datetime, timezone
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[1]
if str(ROOT / "local_bot") not in sys.path:
    sys.path.insert(0, str(ROOT / "local_bot"))

from iptv_bot.app import Bot  # noqa: E402
from iptv_bot.config import Config, ConfigurationError  # noqa: E402
from iptv_bot.network import GitHub  # noqa: E402

from iptv_builder import builder, health  # noqa: E402
from iptv_builder.dashboard import render_dashboard  # noqa: E402
from iptv_builder.manifest_inspect import inspect_dash, inspect_smooth  # noqa: E402
from iptv_builder.reporting import _stable_report, summary_report  # noqa: E402
from iptv_builder.source_scoring import (  # noqa: E402
    score_sources,
    summarize_source_scores,
    update_trend_history,
)


class SourceScoringAndTrendTests(unittest.TestCase):
    def test_score_sources_identifies_unique_healthy_and_prune_candidates(self):
        ch_a1 = SimpleNamespace(source="https://s1.test/a.m3u", identity="id:ch1", probe_key="k1")
        ch_a2 = SimpleNamespace(source="https://s1.test/a.m3u", identity="id:ch2", probe_key="k2")
        ch_b = [
            SimpleNamespace(source="https://dead.test/b.m3u", identity=f"id:d{i}", probe_key=f"d{i}")
            for i in range(6)
        ]
        ch_dup = SimpleNamespace(source="https://dup.test/c.m3u", identity="id:ch1", probe_key="k3")
        results = {
            "k1": SimpleNamespace(status="healthy", healthy=True),
            "k2": SimpleNamespace(status="healthy", healthy=True),
            "k3": SimpleNamespace(status="healthy", healthy=True),
            **{f"d{i}": SimpleNamespace(status="http_error", healthy=False) for i in range(6)},
        }
        source_rows = [
            {"url": "https://s1.test/a.m3u", "status": "fresh"},
            {"url": "https://dead.test/b.m3u", "status": "fresh"},
            {"url": "https://dup.test/c.m3u", "status": "cached"},
        ]
        scored = score_sources([ch_a1, ch_a2, *ch_b, ch_dup], results, [ch_a1, ch_a2], source_rows)
        by_url = {row["url"]: row for row in scored}
        self.assertEqual(by_url["https://s1.test/a.m3u"]["unique_healthy"], 1)  # ch2 sole source
        self.assertEqual(by_url["https://s1.test/a.m3u"]["recommendation"], "keep")
        self.assertGreater(by_url["https://s1.test/a.m3u"]["score"], 75)
        self.assertEqual(by_url["https://dead.test/b.m3u"]["unique_healthy"], 0)
        self.assertEqual(by_url["https://dead.test/b.m3u"]["recommendation"], "prune-candidate")
        summary = summarize_source_scores(scored)
        self.assertEqual(summary["total"], 3)
        self.assertEqual(summary["prune_candidates"], 1)

    def test_update_trend_history_deduplicates_same_day_and_caps_entries(self):
        prev = [
            {"date": f"2026-11-{d:02d}", "channels": 100 + d, "healthy": 90, "unavailable": 10, "epg_covered": 50}
            for d in range(1, 31)
        ]
        updated = update_trend_history(
            prev,
            generated_at="2026-12-01T12:00:00+00:00",
            channels=200,
            healthy=180,
            unavailable=20,
            epg_covered=120,
            persian_covered=60,
            persian_total=170,
            max_entries=30,
        )
        self.assertEqual(len(updated), 30)
        self.assertEqual(updated[0]["date"], "2026-11-02")
        self.assertEqual(updated[-1]["channels"], 200)
        replaced = update_trend_history(
            {"points": updated},
            generated_at="2026-12-01T18:00:00+00:00",
            channels=205,
            healthy=185,
            unavailable=15,
            epg_covered=125,
            max_entries=30,
        )
        self.assertEqual(len(replaced), 30)
        self.assertEqual(replaced[-1]["channels"], 205)

    def test_stable_report_ignores_trend_history_and_normalizes_source_score_status(self):
        base = {
            "generated_at": "2026-12-07T10:00:00Z",
            "channels": 1,
            "sources": [{"url": "https://a.test/m.m3u", "status": "fresh"}],
            "source_scores": [{"url": "https://a.test/m.m3u", "status": "fresh", "score": 90}],
            "trend_history": [{"date": "2026-12-07", "channels": 1}],
            "channel_catalog": [],
            "unavailable_links": [],
        }
        other = {
            **base,
            "generated_at": "2026-12-08T10:00:00Z",
            "sources": [{"url": "https://a.test/m.m3u", "status": "cached"}],
            "source_scores": [{"url": "https://a.test/m.m3u", "status": "cached", "score": 90}],
            "trend_history": [{"date": "2026-12-07", "channels": 1}, {"date": "2026-12-08", "channels": 1}],
        }
        self.assertEqual(_stable_report(base), _stable_report(other))
        # Re-exports remain intact on builder & health modules
        self.assertIs(builder.summary_report, summary_report)
        self.assertTrue(callable(health._inspect_dash))
        self.assertTrue(callable(health._inspect_smooth))

    def test_manifest_inspect_dash_and_smooth_helpers(self):
        mpd = b'<MPD type="dynamic"><Period><AdaptationSet mimeType="video/mp4"><Representation height="1080" bandwidth="5000000"/></AdaptationSet></Period></MPD>'
        res = inspect_dash(mpd, health.ProbeResult, health.ProbeFailure)
        self.assertEqual(res.protocol, "dash")
        self.assertEqual(res.resolution, 1080)
        ism = b'<SmoothStreamingMedia IsLive="true"><StreamIndex Type="video"><QualityLevel MaxHeight="720" Bitrate="2500000"/></StreamIndex></SmoothStreamingMedia>'
        sres = inspect_smooth(ism, health.ProbeResult, health.ProbeFailure)
        self.assertEqual(sres.protocol, "smooth")
        self.assertEqual(sres.resolution, 720)


class EpgAndDashboardTests(unittest.TestCase):
    def test_additional_verified_telewebion_aliases_and_kgkaku_config(self):
        aliases = json.loads((ROOT / "epg_aliases.json").read_text(encoding="utf-8"))["channels"]
        self.assertEqual(list(aliases.keys()), sorted(aliases.keys()))
        self.assertGreaterEqual(len(aliases), 56)
        for key, target in {
            "AlKawtharTV.ir": "kawthar",
            "HabibTV.ir": "habib",
            "TelewebionSport1.ir": "sport1",
            "TelewebionSport2.ir": "sport2",
            "TelewebionSport3.ir": "sport3",
        }.items():
            self.assertEqual(aliases.get(key), target)
        self.assertNotIn("Bigtime.pl", aliases)
        cfg = json.loads((ROOT / "config.json").read_text(encoding="utf-8"))
        self.assertIn(
            "https://raw.githubusercontent.com/kgkaku/IRIB-Live-Channels-Playlist/main/epg.xml",
            cfg["epg_urls"],
        )

    def test_dashboard_includes_apk_card_trend_panel_and_source_scores_offline(self):
        html = render_dashboard(
            {
                "channels": 2,
                "generated_at": "2026-12-07T00:00:00Z",
                "health": {"healthy": 2, "timeout": 1},
                "epg": {"enabled": True, "covered": 1, "missing": 1, "persian_covered": 1, "persian_total": 1},
                "sources": [{"url": "https://s.test/a.m3u", "status": "fresh"}],
                "source_scores": [
                    {
                        "url": "https://s.test/a.m3u",
                        "label": "s.test/a.m3u",
                        "status": "fresh",
                        "parsed": 2,
                        "healthy": 2,
                        "failed": 0,
                        "primary": 2,
                        "unique_healthy": 2,
                        "score": 100,
                        "recommendation": "keep",
                    }
                ],
                "trend_history": [
                    {"date": "2026-12-06", "channels": 1, "epg_covered": 1},
                    {"date": "2026-12-07", "channels": 2, "epg_covered": 1},
                ],
                "channel_catalog": [],
            }
        )
        self.assertIn("id=\"android-app-card\"", html)
        self.assertIn("releases/latest/download/SHA256SUMS.txt", html)
        self.assertIn('id="windows-app-card"', html)
        self.assertIn("releases?q=Android&amp;expanded=true", html)
        self.assertIn("releases?q=Windows&amp;expanded=true", html)
        self.assertIn("id=\"trends-panel\"", html)
        self.assertIn("connect-src https: http:", html)
        self.assertIn("media-src https: http: blob:", html)

    def test_android_and_windows_releases_stay_on_separate_pages(self):
        root = Path(__file__).resolve().parents[1]
        workflows = root / ".github" / "workflows"
        android = (workflows / "android-apk.yml").read_text(encoding="utf-8")
        desktop = (workflows / "desktop-windows.yml").read_text(encoding="utf-8")
        # The pages are text filters, so a release must not mention the other platform by its filter word.
        notes = (root / "desktop" / "RELEASE_NOTES.md").read_text(encoding="utf-8")
        self.assertNotIn("android", notes.lower())
        body = android.split("cat > \"${NOTE_FILE}\" <<'EOF'", 1)[1].split("\n          EOF\n", 1)[0]
        self.assertNotIn("windows", body.lower())
        self.assertIn('--title "📱 Android · 4Kings TV ${TAG}"', android)
        self.assertEqual(desktop.count("🪟 Windows · 4Kings TV Desktop v${RELEASE_VERSION}"), 2)
        # The Android app looks for updates in the "Latest" release only.
        self.assertIn("--latest", android)
        self.assertIn("-F draft=false -f make_latest=false", desktop)


class LocalBotImportantAndAuthTests(unittest.TestCase):
    def test_config_daily_important_check_hour_validation(self):
        cfg = Config("123456:ABCDEFGHIJKLMNOPQRSTUVWXYZ1234", daily_important_check_hour=6)
        self.assertEqual(cfg.data()["daily_important_check_hour"], 6)
        with self.assertRaises(ConfigurationError):
            Config("123456:ABCDEFGHIJKLMNOPQRSTUVWXYZ1234", daily_important_check_hour=24)

    def test_github_sends_bearer_only_when_token_set(self):
        cfg_pub = Config("123456:ABCDEFGHIJKLMNOPQRSTUVWXYZ1234")
        gh_pub = GitHub(cfg_pub)
        self.assertIsNone(gh_pub._api_auth())
        cfg_priv = Config("123456:ABCDEFGHIJKLMNOPQRSTUVWXYZ1234", github_token="ghp_testtoken123")
        gh_priv = GitHub(cfg_priv)
        self.assertEqual(gh_priv._api_auth()["Authorization"], "Bearer ghp_testtoken123")

    def test_important_command_and_daily_digest_never_leak_stream_urls(self):
        secret_url = "https://cdn.example.com/secret-token-xyz/live.m3u8"
        m3u = f'#EXTM3U\n#EXTINF:-1 tvg-id="IRIB1.ir" tvg-chno="1",IRIB TV1\n{secret_url}\n'.encode()
        sent = []
        with tempfile.TemporaryDirectory() as tmp:
            cfg = Config(
                "123456:ABCDEFGHIJKLMNOPQRSTUVWXYZ1234",
                owner_chat_id=999,
                daily_important_check_hour=8,
            )
            fake_tg = SimpleNamespace(send=lambda cid, text, kb=None: sent.append(text))
            fake_gh = SimpleNamespace(
                important_channels=lambda: ["IRIB1.ir", "Missing.ir"],
                playlist_file=lambda name, maximum=0: m3u,
            )
            bot = Bot(cfg, Path(tmp), telegram=fake_tg, github=fake_gh)
            with patch(
                "iptv_bot.app.probe_stream",
                return_value=({"status": "decoded", "resolution": 1080, "fps": 50}, None),
            ):
                bot._run_important_check("5")
                self.assertEqual(len(sent), 1)
                self.assertIn("IRIB TV1", sent[0])
                self.assertIn("1080p", sent[0])
                self.assertIn("Missing.ir", sent[0])
                self.assertNotIn(secret_url, sent[0])
                self.assertNotIn("secret-token-xyz", sent[0])

                # Daily digest runs once at or after configured UTC hour
                early = datetime(2026, 12, 7, 7, 30, tzinfo=timezone.utc)
                self.assertFalse(bot.check_daily_important(early))
                due = datetime(2026, 12, 7, 8, 5, tzinfo=timezone.utc)
                self.assertTrue(bot.check_daily_important(due))
                self.assertFalse(bot.check_daily_important(due))  # idempotent same day


if __name__ == "__main__":
    unittest.main()
