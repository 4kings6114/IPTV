"""Offline coverage for the health-gated http -> https upgrade."""

import io
import tempfile
import unittest
from contextlib import redirect_stdout
from dataclasses import replace
from pathlib import Path
from unittest.mock import patch

from iptv_builder.builder import run_build
from iptv_builder.config import Source
from iptv_builder.health import ProbeResult
from iptv_builder.https_upgrade import apply_upgrades, https_variant, plan_upgrades
from iptv_builder.m3u import parse, render_m3u
from iptv_builder.sources import SourceResult
from tests.helpers import channel, settings

OK = ProbeResult("healthy", "valid HLS")
BAD = ProbeResult("http_error", "HTTP 404")


def _named(name, url, tvg_id, group="test"):
    return channel(name=name, url=url, tvg_id=tvg_id, group=group)


class HttpsVariantTests(unittest.TestCase):
    def test_plain_http_url_is_upgraded(self):
        self.assertEqual(
            https_variant("http://example.test/live.m3u8"),
            "https://example.test/live.m3u8",
        )

    def test_port_80_is_dropped_but_explicit_other_ports_are_left_alone(self):
        self.assertEqual(https_variant("http://example.test:80/x"), "https://example.test/x")
        self.assertEqual(https_variant("http://example.test:8080/x"), "")

    def test_https_and_non_http_urls_are_untouched(self):
        self.assertEqual(https_variant("https://example.test/x"), "")
        self.assertEqual(https_variant("rtmp://example.test/x"), "")
        self.assertEqual(https_variant(""), "")

    def test_query_and_pipe_headers_survive(self):
        self.assertEqual(
            https_variant("http://example.test/live.m3u8?token=a|User-Agent=Test/1.0"),
            "https://example.test/live.m3u8?token=a|User-Agent=Test/1.0",
        )

    def test_ipv6_literal_keeps_brackets(self):
        self.assertEqual(https_variant("http://[2001:db8::1]/x"), "https://[2001:db8::1]/x")


class UpgradePlanApplyTests(unittest.TestCase):
    def test_plan_prioritizes_watched_then_persian_and_skips_known_results(self):
        watched = _named("Important", "http://a.test/1", "Important.us")
        persian = _named("Persian", "http://b.test/2", "Persian.ir", group="فارسی - تلویزیون")
        plain = _named("Plain", "http://c.test/3", "Plain.us")
        done = _named("Done", "http://d.test/4", "Done.us")
        done_variant = replace(done, url="https://d.test/4")
        results = {done_variant.probe_key: OK}
        planned, http_count = plan_upgrades(
            [plain, done, persian, watched],
            results,
            {},
            {"id:important.us"},
        )
        self.assertEqual(http_count, 4)
        self.assertEqual(
            [item.url for item in planned],
            ["https://a.test/1", "https://b.test/2", "https://c.test/3"],
        )

    def test_apply_swaps_only_healthy_variants_and_never_duplicates_urls(self):
        healthy = _named("A", "http://a.test/1", "A.us")
        dead = _named("B", "http://b.test/2", "B.us")
        collider = _named("C", "http://c.test/3", "C.us")
        existing_https = _named("Other", "https://c.test/3", "Other.us")
        ok_variant = replace(healthy, url="https://a.test/1")
        dead_variant = replace(dead, url="https://b.test/2")
        coll_variant = replace(collider, url="https://c.test/3")
        results = {
            ok_variant.probe_key: OK,
            dead_variant.probe_key: BAD,
            coll_variant.probe_key: OK,
        }
        final, upgraded = apply_upgrades([healthy, dead, collider, existing_https], results)
        urls = [item.url for item in final]
        self.assertIn("https://a.test/1", urls)
        self.assertIn("http://b.test/2", urls)
        # The https twin already published for another channel blocks adoption.
        self.assertIn("http://c.test/3", urls)
        self.assertEqual(urls.count("https://c.test/3"), 1)
        self.assertEqual([item["identity"] for item in upgraded], ["id:a.us"])
        self.assertNotIn("http://a.test/1", urls)


class UpgradeBuildTests(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.root = Path(self.directory.name)
        self.source = Source("https://source.test/playlist", country="us")

    def _run(self, channels, health_by_url, config=None):
        sources = [SourceResult(self.source, render_m3u(channels), "fresh")]

        def fake_check(candidates, settings_arg, previous=None):
            return {
                item.probe_key: health_by_url.get(item.url, BAD) for item in candidates
            }

        with (
            patch("iptv_builder.builder.fetch_sources", return_value=sources),
            patch("iptv_builder.builder.check_candidates", side_effect=fake_check),
            redirect_stdout(io.StringIO()),
        ):
            return run_build(config or settings(extra_sources=(self.source,)), self.root)

    def test_healthy_https_variant_replaces_http_in_published_playlist(self):
        item = _named("Chan", "http://a.test/live.m3u8", "Chan.us")
        health = {"http://a.test/live.m3u8": OK, "https://a.test/live.m3u8": OK}
        report = self._run([item], health)
        self.assertEqual(report["status"], "published")
        self.assertEqual(report["https_upgrade"]["upgraded"], 1)
        published = parse((self.root / "playlist.m3u").read_text(encoding="utf-8"))
        self.assertEqual([c.url for c in published], ["https://a.test/live.m3u8"])
        self.assertEqual(published[0].channel_id, "Chan.us")

    def test_dead_https_variant_keeps_http(self):
        item = _named("Chan", "http://a.test/live.m3u8", "Chan.us")
        health = {"http://a.test/live.m3u8": OK, "https://a.test/live.m3u8": BAD}
        report = self._run([item], health)
        published = parse((self.root / "playlist.m3u").read_text(encoding="utf-8"))
        self.assertEqual([c.url for c in published], ["http://a.test/live.m3u8"])
        self.assertEqual(report["https_upgrade"]["upgraded"], 0)

    def test_upgrade_can_be_disabled(self):
        item = _named("Chan", "http://a.test/live.m3u8", "Chan.us")
        health = {"http://a.test/live.m3u8": OK, "https://a.test/live.m3u8": OK}
        config = settings(extra_sources=(self.source,), upgrade_https=False)
        report = self._run([item], health, config=config)
        self.assertFalse(report["https_upgrade"]["enabled"])
        published = parse((self.root / "playlist.m3u").read_text(encoding="utf-8"))
        self.assertEqual([c.url for c in published], ["http://a.test/live.m3u8"])
