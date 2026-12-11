"""Unit tests for post-PR #30 improvements (items 1-6)."""

import json
import tempfile
import unittest
from dataclasses import replace
from datetime import datetime, timedelta, timezone
from pathlib import Path
from types import SimpleNamespace
from unittest import mock

from iptv_builder import builder, epg, health
from iptv_builder import catalog as g
from iptv_builder.classification import classify, load_overrides, prepare_channels
from iptv_builder.config import EPGOptions, HealthCacheOptions, Source, load_settings
from iptv_builder.personalization import load_personalization, personalized_outputs
from local_bot.iptv_bot.config import Config
from local_bot.iptv_bot.views import compact_report, stats, summary
from tests.helpers import ROOT, channel, settings


class EpgCountingBugfixTests(unittest.TestCase):
    def test_duplicate_identities_never_double_count_or_overwrite_covered(self):
        now = datetime(2026, 12, 5, 20, 0, tzinfo=timezone.utc)
        xml = (
            b'<?xml version="1.0" encoding="utf-8"?><tv>'
            b'<channel id="Foo.us"><display-name>Foo</display-name></channel>'
            b'<programme start="20261205190000 +0000" stop="20261205210000 +0000" '
            b'channel="Foo.us"><title>Now Playing</title></programme>'
            b"</tv>"
        )
        parsed = epg.parse_xmltv(xml)
        cfg = replace(
            settings(),
            epg_urls=("https://guide.test/a.xml",),
            epg=EPGOptions(enabled=True, freshness_hours=24),
        )
        # Candidate 1 misses, Candidate 2 matches, Candidate 3 misses — all same identity!
        c1 = channel(name="Foo", tvg_id="Foo.us@SD", url="https://a.test/1.m3u8")
        c2 = channel(name="Foo", tvg_id="Foo.us", url="https://a.test/2.m3u8")
        c3 = channel(name="Foo", tvg_id="Foo.us@720p", url="https://a.test/3.m3u8")
        c4 = channel(name="Bar", tvg_id="Bar.us", url="https://a.test/4.m3u8")
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            fake_res = SimpleNamespace(
                url="https://guide.test/a.xml",
                status="fresh",
                error="",
                value=parsed,
            )
            with mock.patch("iptv_builder.epg.fetch_resource", return_value=fake_res):
                _rewritten, _urls, report, status = epg.validate_epg(
                    cfg, [c1, c2, c3, c4], root / "cache", root, now=now
                )
        self.assertEqual(status[c1.identity], "covered")
        self.assertEqual(status[c4.identity], "missing_id")
        self.assertEqual(report["covered"], 1)
        self.assertEqual(report["missing"], 1)
        self.assertEqual(report["covered"] + report["missing"], len(status))
        self.assertEqual([item["identity"] for item in report["missing_channels"]], [c4.identity])

    def test_summary_report_includes_compact_epg_gap_counters(self):
        rep = {
            "generated_at": "2026-12-05T20:00:00+00:00",
            "channels": 3,
            "channel_catalog": [
                {"name": "A", "group": "فارسی - تلویزیون", "epg": "covered"},
                {"name": "B", "group": "فارسی - تلویزیون", "epg": "missing_id"},
                {"name": "C", "group": "سرگرمی - اروپا", "epg": "no_id"},
            ],
            "epg": {
                "enabled": True,
                "covered": 1,
                "missing": 2,
                "rewritten_ids": 1,
                "important_coverage": {
                    "configured": 24,
                    "present": 23,
                    "covered": 18,
                    "missing": 5,
                    "absent": 1,
                },
                "important_persian_coverage": {
                    "configured": 18,
                    "present": 17,
                    "covered": 12,
                    "missing": 5,
                    "absent": 1,
                },
                "guides": [],
                "missing_channels": [
                    {"identity": "id:b.ir", "id": "B.ir@HD", "status": "missing_id"},
                    {"identity": "name:c", "id": "", "status": "no_id"},
                ],
            },
            "sources": [],
            "groups": {},
            "health": {},
            "alternatives": {},
            "personalization": {},
            "changes": {},
        }
        out = builder.summary_report(rep)
        self.assertEqual(out["epg"]["no_id"], 1)
        self.assertEqual(out["epg"]["missing_id"], 1)
        self.assertEqual(out["epg"]["persian_covered"], 1)
        self.assertEqual(out["epg"]["persian_total"], 2)
        self.assertEqual(
            out["epg"]["important_coverage"],
            {"configured": 24, "present": 23, "covered": 18, "missing": 5, "absent": 1},
        )
        self.assertEqual(
            out["epg"]["important_persian_coverage"],
            {"configured": 18, "present": 17, "covered": 12, "missing": 5, "absent": 1},
        )
        self.assertEqual(out["epg"]["missing_by_country"], {"ir": 1})
        self.assertEqual(
            out["epg"]["missing_by_group"],
            {"سرگرمی - اروپا": 1, "فارسی - تلویزیون": 1},
        )


class RestrictedBackoffTests(unittest.TestCase):
    def test_restricted_backoff_opt_in_and_capped(self):
        now = datetime(2026, 12, 5, 20, 0, tzinfo=timezone.utc)
        old = {
            "status": "restricted",
            "reason": "HTTP 403",
            "consecutive_failures": 5,
            "checked_at": (now - timedelta(hours=12)).isoformat(),
        }
        # Default restricted_hours=0 never caches restricted entries.
        default_cfg = replace(
            settings(),
            health_cache=HealthCacheOptions(dead_hours=72, dead_after_failures=5),
        )
        self.assertIsNone(health._cached_dead_result(old, default_cfg, now))

        # Enabled restricted_hours=24 caches at 12h, expires past 24h on 5 failures.
        enabled_cfg = replace(
            settings(),
            health_cache=HealthCacheOptions(
                dead_hours=72, dead_max_hours=168, dead_after_failures=5, restricted_hours=24
            ),
        )
        hit = health._cached_dead_result(old, enabled_cfg, now)
        self.assertIsNotNone(hit)
        self.assertEqual(hit.status, "restricted")
        self.assertTrue(hit.cached)

        stale = {**old, "checked_at": (now - timedelta(hours=25)).isoformat()}
        self.assertIsNone(health._cached_dead_result(stale, enabled_cfg, now))

        # High consecutive failures cap at restricted_hours * 2 (48h), not dead_max_hours (168h).
        heavy_ok = {
            **old,
            "consecutive_failures": 50,
            "checked_at": (now - timedelta(hours=40)).isoformat(),
        }
        heavy_expired = {
            **old,
            "consecutive_failures": 50,
            "checked_at": (now - timedelta(hours=50)).isoformat(),
        }
        self.assertIsNotNone(health._cached_dead_result(heavy_ok, enabled_cfg, now))
        self.assertIsNone(health._cached_dead_result(heavy_expired, enabled_cfg, now))


class ClassificationAndBlockedLanguageTests(unittest.TestCase):
    def test_language_fallback_for_general_entertainment(self):
        self.assertEqual(classify("America TeVe (1080p)", "us", "es"), g.ENT_LATAM)
        self.assertEqual(classify("Alkarma TV (1080p)", "us", "ar"), g.ENT_ME)
        self.assertEqual(classify("3ABN French", "us", "fr"), g.ENT_EU)
        # Preserve music invariant.
        self.assertEqual(classify("Example Music", "us", "es"), g.MUS_OTHER)

    def test_blocked_languages_filters_auto_sources_but_keeps_manual(self):
        cfg = replace(settings(), blocked_languages=("hi", "pan", "tam"))
        src = Source("https://s.test/us.m3u", country="us")
        auto_m3u = (
            '#EXTM3U\n#EXTINF:-1 tvg-id="5AAB.ca" tvg-language="pan",5AAB TV\n'
            "https://s.test/pan.m3u8\n"
        )
        keep_m3u = (
            '#EXTM3U\n#EXTINF:-1 tvg-id="Ex.us" tvg-language="en",Example EN\n'
            "https://s.test/en.m3u8\n"
        )
        overrides = load_overrides(ROOT / "nonexistent-overrides.json")
        self.assertEqual(prepare_channels(auto_m3u, src, cfg, overrides, (set(), set())), [])
        self.assertEqual(len(prepare_channels(keep_m3u, src, cfg, overrides, (set(), set()))), 1)
        # Manual entries remain protected.
        manual_res = prepare_channels(auto_m3u, src, cfg, overrides, (set(), set()), manual=True)
        self.assertEqual(len(manual_res), 1)


class HttpsOnlyProfileTests(unittest.TestCase):
    def test_https_only_profile_filters_http_streams(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            (root / "favorites.json").write_text('{"channels": []}', encoding="utf-8")
            (root / "profiles.json").write_text(
                json.dumps(
                    {
                        "profiles": {
                            "https-hls": {
                                "https_only": True,
                                "protocols": ["hls"],
                                "exclude_drm": True,
                                "live_only": True,
                            }
                        }
                    }
                ),
                encoding="utf-8",
            )
            cfg = settings()
            favs, profs = load_personalization(cfg, root)
            self.assertTrue(profs["https-hls"]["https_only"])

            c_https = channel(name="Safe", tvg_id="Safe.us", url="https://ok.test/a.m3u8")
            c_http = channel(name="Plain", tvg_id="Plain.us", url="http://plain.test/b.m3u8")
            c_dash = channel(name="Dash", tvg_id="Dash.us", url="https://dash.test/c.mpd")
            results = {
                c_https.probe_key: health.ProbeResult("healthy", "OK", protocol="hls"),
                c_http.probe_key: health.ProbeResult("healthy", "OK", protocol="hls"),
                c_dash.probe_key: health.ProbeResult("healthy", "OK", protocol="dash"),
            }
            outputs, report = personalized_outputs(
                cfg,
                [c_https, c_http, c_dash],
                [c_https, c_http, c_dash],
                results,
                {},
                [],
                favs,
                profs,
                (),
                lambda cands, *_args: SimpleNamespace(channels=cands),
            )
            self.assertIn("https://ok.test/a.m3u8", outputs["profile-https-hls.m3u"])
            self.assertNotIn("http://plain.test/b.m3u8", outputs["profile-https-hls.m3u"])
            self.assertNotIn("https://dash.test/c.mpd", outputs["profile-https-hls.m3u"])
            self.assertEqual(report["profiles"]["https-hls"]["channels"], 1)
            self.assertEqual(report["profiles"]["https-hls"]["http_omitted"], 1)
            self.assertEqual(report["profiles"]["https-hls"]["protocol_omitted"], 1)

    def test_repo_config_and_profiles_load_cleanly(self):
        cfg = load_settings(ROOT / "config.json")
        self.assertEqual(cfg.health_cache.restricted_hours, 24)
        self.assertIn("hi", cfg.blocked_languages)
        self.assertIn("https://epgshare01.online/epgshare01/epg_ripper_RO1.xml.gz", cfg.epg_urls)
        _favs, profs = load_personalization(cfg, ROOT)
        self.assertIn("https-hls", profs)
        self.assertTrue(profs["https-hls"]["https_only"])
        self.assertEqual(profs["https-hls"]["protocols"], ["hls"])


class LocalBotNewMetricsTests(unittest.TestCase):
    def test_compact_report_summary_and_stats_render_new_metrics(self):
        raw = {
            "channels": 4983,
            "generated_at": "2026-12-05T20:00:00Z",
            "checked_links": 900,
            "cached_links": 6200,
            "cached_dead_links": 1850,
            "unavailable_count": 2800,
            "sources": {"total": 43, "fresh": 42, "cached": 1, "failed": 0},
            "epg": {
                "enabled": True,
                "covered": 1800,
                "missing": 3183,
                "rewritten_ids": 130,
                "guides_total": 32,
                "guides_failed": 0,
            },
            "groups": {"فارسی - تلویزیون": 98},
            "channel_catalog": [],
        }
        comp = compact_report(raw)
        self.assertEqual(comp["cached_dead_links"], 1850)
        self.assertEqual(comp["sources"]["total"], 43)
        self.assertEqual(comp["epg"]["covered"], 1800)

        msg = summary(Config("123456789:synthetic_test_token_not_for_telegram"), comp, "deadbeef")
        self.assertIn("بک‌آف کش: 1850", msg)
        self.assertIn("لینک‌های ناموفق: 2800", msg)
        self.assertIn("پوشش EPG: 1800/4983 (36.1%)", msg)
        self.assertIn("منابع: 42 تازه / 1 کش / 0 ناموفق (کل: 43)", msg)

        st = stats(comp)
        self.assertIn("پوشش EPG: 1800/4983", st)
        self.assertIn("منابع سالم: 43/43", st)
        self.assertIn("بک‌آف کش: 1850", st)


if __name__ == "__main__":
    unittest.main()
