import io
import json
import tempfile
import unittest
from contextlib import redirect_stdout
from datetime import datetime, timedelta, timezone
from pathlib import Path
from unittest.mock import patch

from iptv_builder.builder import _stable_report, select_channels, update_history
from iptv_builder.config import HealthCacheOptions, load_settings
from iptv_builder.health import ProbeResult, _cached_dead_result, check_candidates
from iptv_builder.manual_audit import audit_manual, format_report, main as manual_audit_main
from iptv_builder.m3u import parse
from iptv_builder.personalization import load_personalization
from tests.helpers import channel, settings

ROOT = Path(__file__).resolve().parent.parent


class Phase3ConfigAndInputsTests(unittest.TestCase):
    def test_repo_config_and_indian_config_enable_backoff_and_persian_epg(self):
        cfg = load_settings(ROOT / "config.json")
        self.assertIn(
            "https://raw.githubusercontent.com/Samhouston010/sepehr-irib-epg/main/sepehr.xml.gz",
            cfg.epg_urls,
        )
        self.assertIn(
            "https://raw.githubusercontent.com/Samhouston010/persiana-tv-epg/main/persiana.xml.gz",
            cfg.epg_urls,
        )
        self.assertEqual(cfg.health_cache.dead_hours, 72)
        self.assertEqual(cfg.health_cache.dead_max_hours, 168)
        self.assertEqual(cfg.health_cache.dead_after_failures, 5)

        indian = load_settings(ROOT / "indian/config.json")
        self.assertEqual(indian.health_cache.dead_hours, 72)
        self.assertEqual(indian.health_cache.dead_max_hours, 168)
        self.assertEqual(indian.health_cache.dead_after_failures, 5)

    def test_epg_aliases_and_profiles_are_valid(self):
        aliases = json.loads((ROOT / "epg_aliases.json").read_text("utf-8"))["channels"]
        self.assertEqual(aliases["IRIB5.ir"], "TehranTV.ir")
        self.assertEqual(aliases["PersianaCinema.fr"], "cinema")
        self.assertEqual(aliases["PersianaSeries.fr"], "series")
        self.assertEqual(aliases["IranInternational.uk"], "iranintl.iitv")
        self.assertGreaterEqual(len(aliases), 17)

        cfg = load_settings(ROOT / "config.json")
        _favorites, profiles = load_personalization(cfg, ROOT)
        for name in ("fa-en", "low-bandwidth", "persian-clean"):
            self.assertIn(name, profiles)
            self.assertTrue(profiles[name]["exclude_drm"])
            self.assertTrue(profiles[name]["live_only"])

    def test_manual_general_irib_channels_are_in_persian_tv_group(self):
        entries = parse((ROOT / "manual.m3u").read_text("utf-8"))
        by_id = {c.attrs.get("tvg-id", "").split("@", 1)[0]: c.group for c in entries}
        for cid in ("IRIB2.ir", "IRIB3.ir", "Nasim.ir"):
            self.assertEqual(by_id.get(cid), "فارسی - تلویزیون")
        for movie_cid in ("NamayeshTV.ir", "Tamasha.ir", "iFilmPersian.ir", "iFilm2.ir"):
            self.assertEqual(by_id.get(movie_cid), "فارسی - فیلم و سریال")

    def test_health_cache_dead_validation_rejects_invalid_bounds(self):
        with tempfile.TemporaryDirectory() as tmp:
            bad_cases = [
                {"dead_hours": 200, "dead_max_hours": 168},
                {"dead_hours": 24, "dead_max_hours": 900},
                {"dead_hours": 24, "dead_after_failures": 1},
                {"dead_hours": 24, "dead_after_failures": 51},
                {"dead_hours": -1},
            ]
            for idx, hc in enumerate(bad_cases):
                path = Path(tmp) / f"cfg{idx}.json"
                path.write_text(json.dumps({"health_cache": hc}), encoding="utf-8")
                with self.assertRaises(ValueError):
                    load_settings(path)


class ProtocolCompatibilityRankingTests(unittest.TestCase):
    def test_prefers_hls_over_mpegts_dash_smooth_at_equal_resolution(self):
        smooth = channel(name="BBC Persian (1080p)", url="https://a.test/Manifest")
        dash = channel(name="BBC Persian (1080p)", url="https://b.test/hevc.mpd")
        ts = channel(name="BBC Persian (1080p)", url="https://c.test/live.ts")
        hls = channel(name="BBC Persian (1080p)", url="https://d.test/live.m3u8")
        results = {
            smooth.probe_key: ProbeResult("healthy", "smooth", 1080, protocol="smooth"),
            dash.probe_key: ProbeResult("healthy", "dash", 1080, protocol="dash"),
            ts.probe_key: ProbeResult("healthy", "mpegts", 1080, protocol="mpegts"),
            hls.probe_key: ProbeResult("healthy", "hls", 1080, protocol="hls"),
        }
        chosen = select_channels([smooth, dash, ts, hls], results, {}, [], settings()).channels[0]
        self.assertEqual(chosen.url, hls.url)

        chosen_no_hls = select_channels([smooth, dash, ts], results, {}, [], settings()).channels[0]
        self.assertEqual(chosen_no_hls.url, ts.url)

        chosen_dash_vs_smooth = select_channels(
            [smooth, dash], results, {}, [], settings()
        ).channels[0]
        self.assertEqual(chosen_dash_vs_smooth.url, dash.url)

    def test_higher_resolution_dash_still_beats_lower_resolution_hls(self):
        hls_720 = channel(name="News (720p)", url="https://a.test/720.m3u8")
        dash_1080 = channel(name="News (1080p)", url="https://b.test/1080.mpd")
        results = {
            hls_720.probe_key: ProbeResult("healthy", "hls", 720, protocol="hls"),
            dash_1080.probe_key: ProbeResult("healthy", "dash", 1080, protocol="dash"),
        }
        chosen = select_channels([hls_720, dash_1080], results, {}, [], settings()).channels[0]
        self.assertEqual(chosen.url, dash_1080.url)


class NegativeCacheBackoffTests(unittest.TestCase):
    def test_dead_backoff_applies_only_to_persistent_structural_failures(self):
        now = datetime(2026, 12, 5, 12, 0, tzinfo=timezone.utc)
        cfg = settings(
            health_cache=HealthCacheOptions(
                hours=6, max_hours=24, dead_hours=72, dead_max_hours=168, dead_after_failures=5
            )
        )
        old_checked = (now - timedelta(hours=24)).isoformat()

        # Eligible: HTTP 404 with 5 consecutive failures inside 72h window
        hit = _cached_dead_result(
            {"status": "http_error", "reason": "HTTP 404", "consecutive_failures": 5, "checked_at": old_checked},
            cfg,
            now,
        )
        self.assertIsNotNone(hit)
        self.assertTrue(hit.cached)
        self.assertFalse(hit.healthy)
        self.assertEqual(hit.reason, "HTTP 404")

        # Exponential step: 10 failures => 144h window covers 100h age; 5 failures expires at 72h
        age_100h = (now - timedelta(hours=100)).isoformat()
        self.assertIsNone(
            _cached_dead_result(
                {"status": "http_error", "reason": "HTTP 410", "consecutive_failures": 5, "checked_at": age_100h},
                cfg,
                now,
            )
        )
        self.assertIsNotNone(
            _cached_dead_result(
                {"status": "http_error", "reason": "HTTP 410", "consecutive_failures": 10, "checked_at": age_100h},
                cfg,
                now,
            )
        )

        # Capped at dead_max_hours (168h)
        age_170h = (now - timedelta(hours=170)).isoformat()
        self.assertIsNone(
            _cached_dead_result(
                {"status": "invalid", "reason": "HTML page", "consecutive_failures": 40, "checked_at": age_170h},
                cfg,
                now,
            )
        )

        # Eligible: network_error also gets backoff after threshold
        self.assertIsNotNone(
            _cached_dead_result(
                {"status": "network_error", "reason": "DNS failed", "consecutive_failures": 5, "checked_at": old_checked},
                cfg,
                now,
            )
        )

        # Excluded: below threshold or transient/geo-restricted codes
        for entry in (
            {"status": "http_error", "reason": "HTTP 404", "consecutive_failures": 4, "checked_at": old_checked},
            {"status": "restricted", "reason": "HTTP 403", "consecutive_failures": 20, "checked_at": old_checked},
            {"status": "restricted", "reason": "HTTP 451", "consecutive_failures": 20, "checked_at": old_checked},
            {"status": "http_error", "reason": "HTTP 429", "consecutive_failures": 20, "checked_at": old_checked},
            {"status": "http_error", "reason": "HTTP 503", "consecutive_failures": 20, "checked_at": old_checked},
            {"status": "timeout", "reason": "Timed out", "consecutive_failures": 20, "checked_at": old_checked},
        ):
            self.assertIsNone(_cached_dead_result(entry, cfg, now), entry)

    def test_check_candidates_skips_network_and_preserves_failure_count(self):
        dead_ch = channel(name="Gone TV", url="https://gone.test/live.m3u8")
        checked_at = (datetime.now(timezone.utc) - timedelta(hours=12)).isoformat()
        previous = {
            dead_ch.probe_key: {
                "status": "http_error",
                "reason": "HTTP 404",
                "consecutive_failures": 6,
                "consecutive_successes": 0,
                "checked_at": checked_at,
            }
        }
        cfg = settings(
            check_links=True,
            health_cache=HealthCacheOptions(dead_hours=72, dead_max_hours=168, dead_after_failures=5),
        )
        with (
            patch("iptv_builder.health.probe") as probe_mock,
            redirect_stdout(io.StringIO()),
        ):
            results = check_candidates([dead_ch], cfg, previous)
        probe_mock.assert_not_called()
        self.assertTrue(results[dead_ch.probe_key].cached)
        self.assertFalse(results[dead_ch.probe_key].healthy)

        updated = update_history(results, previous, datetime.now(timezone.utc).isoformat())
        self.assertEqual(updated[dead_ch.probe_key]["consecutive_failures"], 6)
        self.assertEqual(updated[dead_ch.probe_key]["checked_at"], checked_at)

    def test_stable_report_excludes_cached_dead_links(self):
        base = {"channels": 10, "cached_links": 5, "cached_dead_links": 0}
        later = {"channels": 10, "cached_links": 2, "cached_dead_links": 99}
        self.assertEqual(_stable_report(base), _stable_report(later))


class ManualAuditTests(unittest.TestCase):
    def test_audit_classifies_without_modifying_manual_file(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            manual_text = (
                "#EXTM3U\n"
                '#EXTINF:-1 tvg-id="Ok.ir" group-title="TV",Active One\n'
                "https://ok.test/1.m3u8\n"
                '#EXTINF:-1 tvg-id="Alt.ir" group-title="TV",Alt One\n'
                "https://alt.test/2.m3u8\n"
                '#EXTINF:-1 tvg-id="Dead.ir" group-title="TV",Dead 404\n'
                "https://dead.test/3.m3u8\n"
                '#EXTINF:-1 tvg-id="Geo.ir" group-title="TV",Geo 403\n'
                "https://geo.test/4.m3u8\n"
                '#EXTINF:-1 group-title="TV",No Id Timeout\n'
                "https://slow.test/5.m3u8\n"
                '#EXTINF:-1 tvg-id="Ok.ir" group-title="TV",Dup Active\n'
                "https://ok.test/1.m3u8\n"
            )
            manual = root / "manual.m3u"
            manual.write_text(manual_text, encoding="utf-8")
            playlist = root / "playlist.m3u"
            playlist.write_text("#EXTM3U\n#EXTINF:-1,Active One\nhttps://ok.test/1.m3u8\n", encoding="utf-8")
            alts = root / "playlist-alternatives.m3u"
            alts.write_text(
                "#EXTM3U\n#EXTINF:-1,Active One\nhttps://ok.test/1.m3u8\n"
                "#EXTINF:-1,Alt One [جایگزین]\nhttps://alt.test/2.m3u8\n",
                encoding="utf-8",
            )
            dead = root / "dead_links.txt"
            dead.write_text(
                "# Unavailable links (not necessarily dead)\n"
                "# count: 3\n\n"
                "Dead 404\n"
                "https://dead.test/3.m3u8\n"
                "http_error: HTTP 404\n"
                "last_success: unknown\n\n"
                "Geo 403\n"
                "https://geo.test/4.m3u8|User-Agent=Test\n"
                "restricted: HTTP 403\n"
                "last_success: unknown\n\n"
                "No Id Timeout\n"
                "https://slow.test/5.m3u8\n"
                "timeout: Timed out\n"
                "last_success: unknown\n",
                encoding="utf-8",
            )

            report = audit_manual(manual, playlist, alts, dead_path=dead)
            self.assertEqual(manual.read_text("utf-8"), manual_text)
            self.assertEqual(report["total_entries"], 6)
            self.assertEqual(report["active_primary"], 2)
            self.assertEqual(report["active_alternative"], 1)
            self.assertEqual(report["duplicate_count"], 1)
            self.assertEqual(report["missing_tvg_id_count"], 1)
            self.assertEqual(
                report["failing_counts"], {"likely_dead": 1, "restricted": 1, "transient": 1}
            )
            self.assertIn("do NOT auto-delete", format_report(report))

            buf = io.StringIO()
            with redirect_stdout(buf):
                rc = manual_audit_main(
                    ["--manual", str(manual), "--playlist", str(playlist), "--dead", str(dead), "--json"]
                )
            self.assertEqual(rc, 0)
            parsed = json.loads(buf.getvalue())
            self.assertEqual(parsed["failing_counts"]["likely_dead"], 1)


if __name__ == "__main__":
    unittest.main()
