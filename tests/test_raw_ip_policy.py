"""Offline coverage for the raw-IP host policy (demotion + optional drop)."""

import io
import tempfile
import unittest
from contextlib import redirect_stdout
from pathlib import Path
from unittest.mock import patch

from iptv_builder.builder import run_build, select_channels
from iptv_builder.config import Source
from iptv_builder.health import ProbeResult
from iptv_builder.m3u import render_m3u
from iptv_builder.sources import SourceResult
from tests.helpers import channel, settings

OK = ProbeResult("healthy", "valid HLS")


def _named(name, url, tvg_id, group="test", manual=False):
    return channel(name=name, url=url, tvg_id=tvg_id, group=group, manual=manual)


class RawIpRankTests(unittest.TestCase):
    def test_domain_endpoint_beats_raw_ip_at_equal_health_and_quality(self):
        raw = _named("Example (720p)", "http://203.0.113.7/live.m3u8", "Example.us")
        domain = _named("Example (720p)", "http://example.test/live.m3u8", "Example.us")
        results = {raw.probe_key: OK, domain.probe_key: OK}
        chosen = select_channels([raw, domain], results, {}, [], settings()).channels
        self.assertEqual([item.url for item in chosen], [domain.url])

    def test_https_preference_still_outranks_raw_ip_demotion(self):
        raw_https = _named("Example (720p)", "https://203.0.113.7/live.m3u8", "Example.us")
        domain_http = _named("Example (720p)", "http://example.test/live.m3u8", "Example.us")
        results = {raw_https.probe_key: OK, domain_http.probe_key: OK}
        chosen = select_channels([raw_https, domain_http], results, {}, [], settings()).channels
        self.assertEqual([item.url for item in chosen], [raw_https.url])

    def test_raw_ip_still_wins_when_it_is_the_only_healthy_option(self):
        raw = _named("Example (720p)", "http://203.0.113.7/live.m3u8", "Example.us")
        chosen = select_channels([raw], {raw.probe_key: OK}, {}, [], settings()).channels
        self.assertEqual([item.url for item in chosen], [raw.url])


class RawIpBuildTests(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.root = Path(self.directory.name)
        self.source = Source("https://source.test/playlist", country="us")

    def _run(self, channels, config=None):
        sources = [SourceResult(self.source, render_m3u(channels), "fresh")]

        def fake_check(candidates, settings_arg, previous=None):
            return {item.probe_key: OK for item in candidates}

        with (
            patch("iptv_builder.builder.fetch_sources", return_value=sources),
            patch("iptv_builder.builder.check_candidates", side_effect=fake_check),
            redirect_stdout(io.StringIO()),
        ):
            return run_build(config or settings(extra_sources=(self.source,)), self.root)

    def test_report_counts_published_raw_ip_channels(self):
        raw = _named("Raw", "http://203.0.113.7/live.m3u8", "Raw.us")
        domain = _named("Domain", "https://example.test/live.m3u8", "Domain.us")
        # Isolate the raw-IP report from the https-upgrade stage (which would
        # legitimately turn the healthy http raw-IP link into https).
        config = settings(extra_sources=(self.source,), upgrade_https=False)
        report = self._run([raw, domain], config=config)
        self.assertEqual(report["status"], "published")
        self.assertEqual(report["raw_ip"]["published"], 1)
        self.assertEqual(report["raw_ip"]["published_http"], 1)
        self.assertEqual(report["raw_ip"]["dropped_by_setting"], 0)

    def test_drop_raw_ip_setting_removes_non_manual_raw_ip_channels(self):
        raw = _named("Raw", "http://203.0.113.7/live.m3u8", "Raw.us")
        domain = _named("Domain", "https://example.test/live.m3u8", "Domain.us")
        config = settings(extra_sources=(self.source,), drop_raw_ip=True, upgrade_https=False)
        report = self._run([raw, domain], config=config)
        self.assertEqual(report["raw_ip"]["published"], 0)
        self.assertEqual(report["raw_ip"]["dropped_by_setting"], 1)
        from iptv_builder.m3u import parse

        published = parse((self.root / "playlist.m3u").read_text(encoding="utf-8"))
        self.assertEqual([item.channel_id for item in published], ["Domain.us"])

    def test_drop_raw_ip_default_off_keeps_channels(self):
        raw = _named("Raw", "http://203.0.113.7/live.m3u8", "Raw.us")
        config = settings(extra_sources=(self.source,), upgrade_https=False)
        report = self._run([raw], config=config)
        self.assertEqual(report["channels"], 1)
        self.assertEqual(report["raw_ip"]["published"], 1)
