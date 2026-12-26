import io
import json
import socket
import ssl
import tempfile
import unittest
from contextlib import redirect_stdout
from datetime import datetime, timedelta, timezone
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch
from urllib.error import URLError

from iptv_builder.builder import _stable_report, select_channels, update_history
from iptv_builder.config import EPGOptions, HealthCacheOptions, load_settings
from iptv_builder.epg import parse_xmltv, validate_epg
from iptv_builder.health import ProbeResult, _cached_dead_result, check_candidates, probe
from iptv_builder.m3u import display_separator, parse
from iptv_builder.manual_audit import audit_manual, format_report
from iptv_builder.manual_audit import main as manual_audit_main
from iptv_builder.personalization import load_personalization
from iptv_builder.project_epg import SOURCES as PROJECT_EPG_SOURCES
from tests.helpers import channel, settings

ROOT = Path(__file__).resolve().parent.parent


class Phase3ConfigAndInputsTests(unittest.TestCase):
    def test_repo_config_and_indian_config_enable_backoff_and_persian_epg(self):
        cfg = load_settings(ROOT / "config.json")
        # sepehr-irib-epg was pruned after zero covered channels in four
        # consecutive published runs (see docs/epg-source-evidence.md).
        self.assertNotIn(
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

        verified_persian = [
            source for source in cfg.extra_sources if "Momo1530/iptv-iran" in source.url
        ]
        self.assertEqual(len(verified_persian), 1)
        self.assertTrue(verified_persian[0].allow_unknown_country)
        self.assertFalse(verified_persian[0].country)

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

    def test_manual_general_irib_channels_are_in_persian_movies_group(self):
        entries = parse((ROOT / "manual.m3u").read_text("utf-8"))
        by_id = {c.attrs.get("tvg-id", "").split("@", 1)[0]: c.group for c in entries}
        # The old Persian - TV group was deleted; its channels now sit in
        # Persian - Movies & Series alongside the dedicated movie channels.
        for cid in ("IRIB2.ir", "IRIB3.ir", "Nasim.ir"):
            self.assertEqual(by_id.get(cid), "فارسی - فیلم و سریال")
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
            {
                "status": "http_error",
                "reason": "HTTP 404",
                "consecutive_failures": 5,
                "checked_at": old_checked,
            },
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
                {
                    "status": "http_error",
                    "reason": "HTTP 410",
                    "consecutive_failures": 5,
                    "checked_at": age_100h,
                },
                cfg,
                now,
            )
        )
        self.assertIsNotNone(
            _cached_dead_result(
                {
                    "status": "http_error",
                    "reason": "HTTP 410",
                    "consecutive_failures": 10,
                    "checked_at": age_100h,
                },
                cfg,
                now,
            )
        )

        # Capped at dead_max_hours (168h)
        age_170h = (now - timedelta(hours=170)).isoformat()
        self.assertIsNone(
            _cached_dead_result(
                {
                    "status": "invalid",
                    "reason": "HTML page",
                    "consecutive_failures": 40,
                    "checked_at": age_170h,
                },
                cfg,
                now,
            )
        )

        # Eligible: network_error also gets backoff after threshold
        self.assertIsNotNone(
            _cached_dead_result(
                {
                    "status": "network_error",
                    "reason": "DNS failed",
                    "consecutive_failures": 5,
                    "checked_at": old_checked,
                },
                cfg,
                now,
            )
        )

        # Excluded: below threshold or transient/geo-restricted codes
        for entry in (
            {
                "status": "http_error",
                "reason": "HTTP 404",
                "consecutive_failures": 4,
                "checked_at": old_checked,
            },
            {
                "status": "restricted",
                "reason": "HTTP 403",
                "consecutive_failures": 20,
                "checked_at": old_checked,
            },
            {
                "status": "restricted",
                "reason": "HTTP 451",
                "consecutive_failures": 20,
                "checked_at": old_checked,
            },
            {
                "status": "http_error",
                "reason": "HTTP 429",
                "consecutive_failures": 20,
                "checked_at": old_checked,
            },
            {
                "status": "http_error",
                "reason": "HTTP 503",
                "consecutive_failures": 20,
                "checked_at": old_checked,
            },
            {
                "status": "timeout",
                "reason": "Timed out",
                "consecutive_failures": 20,
                "checked_at": old_checked,
            },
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
            health_cache=HealthCacheOptions(
                dead_hours=72, dead_max_hours=168, dead_after_failures=5
            ),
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
            playlist.write_text(
                "#EXTM3U\n#EXTINF:-1,Active One\nhttps://ok.test/1.m3u8\n", encoding="utf-8"
            )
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
                    [
                        "--manual",
                        str(manual),
                        "--playlist",
                        str(playlist),
                        "--dead",
                        str(dead),
                        "--json",
                    ]
                )
            self.assertEqual(rc, 0)
            parsed = json.loads(buf.getvalue())
            self.assertEqual(parsed["failing_counts"]["likely_dead"], 1)


class PerformanceOptimizationTests(unittest.TestCase):
    def test_repeat_failures_use_single_attempt_unless_force_checked(self):
        flaky = channel(name="Slow TV", url="https://slow.test/live.m3u8")
        fresh = channel(name="Fresh TV", url="https://fresh.test/live.m3u8")
        checked_at = (datetime.now(timezone.utc) - timedelta(hours=12)).isoformat()
        previous = {
            flaky.probe_key: {
                "status": "timeout",
                "reason": "Request timed out",
                "consecutive_failures": 3,
                "checked_at": checked_at,
            }
        }
        seen_attempts = {}

        def fake_probe(ch, cfg, _limiter):
            seen_attempts[ch.name] = cfg.link_attempts
            return ProbeResult("timeout", "Request timed out")

        cached_cfg = settings(
            check_links=True,
            link_attempts=2,
            health_cache=HealthCacheOptions(hours=6, max_hours=48),
        )
        with (
            patch("iptv_builder.health.probe", side_effect=fake_probe),
            redirect_stdout(io.StringIO()),
        ):
            check_candidates([flaky, fresh], cached_cfg, previous)
        self.assertEqual(seen_attempts, {"Slow TV": 1, "Fresh TV": 2})

        # With --force-check (hours=0, dead_hours=0), full retries are preserved.
        seen_attempts.clear()
        forced_cfg = settings(
            check_links=True,
            link_attempts=2,
            health_cache=HealthCacheOptions(hours=0, dead_hours=0),
        )
        with (
            patch("iptv_builder.health.probe", side_effect=fake_probe),
            redirect_stdout(io.StringIO()),
        ):
            check_candidates([flaky, fresh], forced_cfg, previous)
        self.assertEqual(seen_attempts, {"Slow TV": 2, "Fresh TV": 2})

    def test_permanent_dns_and_tls_errors_do_not_retry(self):
        ch = channel(name="Bad Host", url="https://nonexistent.invalid/live.m3u8")
        cfg = settings(check_links=True, link_attempts=3)
        for reason in (
            ssl.SSLCertVerificationError(1, "cert verify failed"),
            socket.gaierror(socket.EAI_NONAME, "Name or service not known"),
        ):
            with patch("iptv_builder.health._open_read", side_effect=URLError(reason)) as mocked:
                result = probe(ch, cfg)
            self.assertEqual(result.status, "network_error")
            self.assertEqual(mocked.call_count, 1)

    def test_display_separator_and_cached_channel_properties_on_replace(self):
        s1 = '#EXTINF:-1 tvg-name="A, B",Show, Live'
        self.assertEqual(s1[display_separator(s1) + 1 :], "Show, Live")
        s2 = "#EXTINF:-1 tvg-name='A, \"B\"',Show"
        self.assertEqual(s2[display_separator(s2) + 1 :], "Show")
        self.assertEqual(display_separator('#EXTINF:-1 tvg-name="unclosed,comma'), -1)

        ch = channel(name="Old", group="G1", tvg_id="One.ir")
        self.assertEqual((ch.name, ch.group, ch.identity), ("Old", "G1", "id:one.ir"))
        updated = ch.with_group("G2").with_attribute("tvg-id", "Two.ir").renamed("New")
        self.assertEqual(
            (updated.name, updated.group, updated.identity), ("New", "G2", "id:two.ir")
        )
        # Original remains untouched.
        self.assertEqual((ch.name, ch.group, ch.identity), ("Old", "G1", "id:one.ir"))

    def test_epg_case_insensitive_exact_id_match_preserves_regional_safety(self):
        now = datetime(2026, 12, 5, 12, 0, tzinfo=timezone.utc)
        xml = (
            b'<?xml version="1.0" encoding="UTF-8"?><tv>'
            b'<channel id="IFilmPersian.ir"><display-name>iFilm</display-name></channel>'
            b'<programme start="20261205113000 +0000" stop="20261205130000 +0000" '
            b'channel="IFilmPersian.ir"><title>Movie</title></programme>'
            b"</tv>"
        )
        fake_resource = SimpleNamespace(
            url="https://guide.test/tv.xml.gz",
            status="fresh",
            value=parse_xmltv(xml),
            error="",
        )
        ch_match = channel(name="iFilm", tvg_id="iFilmPersian.ir@SD")
        ch_region = channel(name="iFilm East", tvg_id="iFilmPersian.ir@East")
        cfg = settings(
            epg=EPGOptions(enabled=True),
            epg_urls=("https://guide.test/tv.xml.gz",),
        )
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            with patch("iptv_builder.epg.fetch_resource", return_value=fake_resource):
                rewritten, _urls, report, statuses = validate_epg(
                    cfg, [ch_match, ch_region], root / "cache", root, now=now
                )
        self.assertEqual(report["covered"], 1)
        self.assertEqual(statuses[ch_match.identity], "covered")
        self.assertEqual(rewritten[0].attrs["tvg-id"], "IFilmPersian.ir")
        self.assertEqual(rewritten[0].attrs["x-original-tvg-id"], "iFilmPersian.ir@SD")
        self.assertEqual(statuses[ch_region.identity], "missing_id")

    def test_project_epg_sources_drop_stale_and_include_verified_guides(self):
        for expected in (
            "https://raw.githubusercontent.com/Samhouston010/persiana-tv-epg/main/persiana.xml.gz",
            "https://raw.githubusercontent.com/mitthu786/tvepg/main/jiotv/epg.xml.gz",
            "https://raw.githubusercontent.com/matthuisman/i.mjh.nz/master/PlutoTV/us.xml.gz",
            "https://raw.githubusercontent.com/matthuisman/i.mjh.nz/master/SamsungTVPlus/us.xml.gz",
            "https://raw.githubusercontent.com/kozmali/sk-cz-epg/main/epg.xml.gz",
            "https://raw.githubusercontent.com/acidjesuz/epg-pl-pjm4h/main/pl_guide.xml.gz",
            "https://raw.githubusercontent.com/Brock92/ITVX-EPG/main/guide.xml.gz",
            "https://epgshare01.online/epgshare01/epg_ripper_US2.xml.gz",
            "https://epgshare01.online/epgshare01/epg_ripper_UK1.xml.gz",
            "https://epg.lat/files/ae.xml.gz",
            "https://epgshare01.online/epgshare01/epg_ripper_CA2.xml.gz",
            "https://epgshare01.online/epgshare01/epg_ripper_DE1.xml.gz",
            "https://epgshare01.online/epgshare01/epg_ripper_FR1.xml.gz",
            "https://epg.lat/files/tr.xml.gz",
            "https://epg.lat/files/ua.xml.gz",
            "https://epg.lat/files/au.xml.gz",
            "https://epg.lat/files/br.xml.gz",
            "https://epg.lat/files/pl.xml.gz",
        ):
            self.assertIn(expected, PROJECT_EPG_SOURCES)
        for stale in (
            "anclist.github.io",
            "texassoftwarehub-dev.github.io",
            "tedwin-main.github.io",
            "andreiyurik.github.io",
            "Kaimandura/epg-de",
            # Pruned in the December 2026 source audit: failed / zero covered
            # channels in four consecutive published runs.
            "sepehr-irib-epg",
            "epg_ripper_US_LOCALS1",
        ):
            self.assertFalse(any(stale in u for u in PROJECT_EPG_SOURCES), stale)


if __name__ == "__main__":
    unittest.main()
