"""Offline coverage for the watched/Persian link-repair stage."""

import io
import json
import tempfile
import unittest
from contextlib import redirect_stdout
from pathlib import Path
from unittest.mock import patch

from iptv_builder.builder import run_build
from iptv_builder.config import Source
from iptv_builder.health import ProbeResult
from iptv_builder.m3u import parse, render_m3u
from iptv_builder.repair import (
    apply_repairs,
    collect_repair_candidates,
    repair_targets,
)
from iptv_builder.sources import SourceResult
from iptv_builder.storage import atomic_write, read_json
from tests.helpers import channel, settings

OK = ProbeResult("healthy", "valid HLS")
BAD = ProbeResult("http_error", "HTTP 404")


def _named(name, url, tvg_id, group="test", source="fixture", directives=()):
    return channel(
        name=name, url=url, tvg_id=tvg_id, group=group, source=source, directives=directives
    )


class RepairTargetTests(unittest.TestCase):
    def test_missing_watched_and_unhealthy_retained_are_targets(self):
        healthy = _named("Healthy", "https://s.test/ok", "Healthy.us")
        retained = _named("Important", "https://s.test/old", "Important.us")
        results = {healthy.probe_key: OK, retained.probe_key: BAD}
        final = [healthy, retained]
        watched = {"id:important.us", "id:gone.us"}
        targets = repair_targets(watched, final, [], results)
        self.assertEqual(targets, ["id:gone.us", "id:important.us"])

    def test_healthy_watched_channel_is_not_a_target(self):
        item = _named("Important", "https://s.test/ok", "Important.us")
        targets = repair_targets({"id:important.us"}, [item], [], {item.probe_key: OK})
        self.assertEqual(targets, [])

    def test_dropped_persian_channel_is_a_target_but_healthy_one_is_not(self):
        from iptv_builder.classification import prepare_channels

        config = settings()
        overrides = {"channels": {}, "names": {}}
        text = render_m3u(
            [
                _named("Persian One", "https://s.test/1", "PersianOne.ir", group="فارسی - تلویزیون"),
                _named("Persian Two", "https://s.test/2", "PersianTwo.ir", group="فارسی - تلویزیون"),
            ]
        )
        previous = prepare_channels(
            text,
            Source("__previous__", allow_unknown_country=True),
            config,
            overrides,
            (set(), set()),
            manual=True,
        )
        # Second Persian channel survives; first one dropped this build.
        final = [item for item in previous if item.name == "Persian Two"]
        results = {item.probe_key: OK for item in final}
        targets = repair_targets(set(), final, previous, results)
        self.assertEqual(targets, [previous[0].identity])


class RepairCandidateTests(unittest.TestCase):
    def test_same_identity_and_same_name_candidates_are_collected(self):
        config = settings()
        published = _named("Important", "https://old.test/dead", "Important.us")
        same_identity = _named("Important HD", "https://new.test/live", "Important.us")
        same_name = _named("Important", "https://other.test/live", "ImportantTV.us")
        unrelated = _named("Other", "https://x.test/live", "Other.us")
        healthy, pending = collect_repair_candidates(
            ["id:important.us"],
            [published],
            [same_identity, same_name, unrelated],
            {},
            set(),
            config,
        )
        urls = {item.url for item in pending}
        self.assertEqual(healthy, [])
        self.assertEqual(urls, {same_identity.url, same_name.url})

    def test_known_dead_candidates_are_never_reprobed_and_final_urls_reserved(self):
        config = settings()
        published = _named("Important", "https://old.test/dead", "Important.us")
        dead = _named("Important", "https://dead.test/live", "Important.us")
        taken = _named("Important", "https://taken.test/live", "Important.us")
        healthy, pending = collect_repair_candidates(
            ["id:important.us"],
            [published],
            [dead, taken],
            {dead.probe_key: BAD},
            {taken.request_url},
            config,
        )
        self.assertEqual(healthy, [])
        self.assertEqual(pending, [])


class RepairApplyTests(unittest.TestCase):
    def test_adoption_keeps_published_identity_and_swaps_endpoint(self):
        config = settings()
        published = _named("Important", "https://old.test/dead", "Important.us", group="فارسی - تلویزیون")
        candidate = _named(
            "Important HD",
            "https://fresh.test/live.m3u8",
            "Important.us",
            directives=("#EXTVLCOPT:http-user-agent=Test/1.0",),
        )
        results = {candidate.probe_key: OK}
        repaired, report = apply_repairs(
            ["id:important.us"], [published], [candidate], results, config
        )
        self.assertEqual(len(repaired), 1)
        adopted = repaired[0]
        self.assertEqual(adopted.identity, "id:important.us")
        self.assertEqual(adopted.name, published.name)
        self.assertEqual(adopted.group, published.group)
        self.assertEqual(adopted.url, candidate.url)
        self.assertEqual(adopted.headers.get("user-agent"), "Test/1.0")
        self.assertEqual(adopted.probe_key, candidate.probe_key)
        self.assertEqual(report["repaired_count"], 1)
        self.assertEqual(report["still_missing_count"], 0)

    def test_cross_identity_name_match_adopts_only_with_published_metadata(self):
        config = settings()
        published = _named("Important", "https://old.test/dead", "Important.us")
        namesake = _named("Important", "https://other.test/live", "ImportantTV.us")
        results = {namesake.probe_key: OK}
        repaired, report = apply_repairs(
            ["id:important.us"], [published], [namesake], results, config
        )
        self.assertEqual(len(repaired), 1)
        self.assertEqual(repaired[0].identity, "id:important.us")
        self.assertEqual(repaired[0].url, namesake.url)
        # Without published metadata a cross-identity namesake is never adopted.
        repaired_none, report_none = apply_repairs(
            ["id:important.us"], [], [namesake], results, config
        )
        self.assertEqual(repaired_none, [])
        self.assertEqual(report_none["still_missing_count"], 1)

    def test_one_url_is_never_adopted_for_two_targets(self):
        config = settings()
        first = _named("Important", "https://old.test/dead", "Important.us")
        second = _named("Important", "https://old2.test/dead", "ImportantTV.us")
        shared = _named("Important", "https://fresh.test/live", "Shared.us")
        results = {shared.probe_key: OK}
        repaired, report = apply_repairs(
            ["id:important.us", "id:importanttv.us"],
            [first, second],
            [shared],
            results,
            config,
        )
        self.assertEqual(len(repaired), 1)
        self.assertEqual(report["repaired_count"], 1)
        self.assertEqual(report["still_missing_count"], 1)


class RepairBuildTests(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.root = Path(self.directory.name)
        self.source = Source("https://source.test/playlist", country="us")
        self.alt_source = Source("https://alt.test/all", allow_unknown_country=True)
        self.config = settings(
            extra_sources=(self.source,),
            alternative_sources=(self.alt_source,),
            check_links=True,
        )

    def _run(self, main_channels, alt_channels, health_by_url, important=None):
        sources = [SourceResult(self.source, render_m3u(main_channels), "fresh")]
        alt_results = [SourceResult(self.alt_source, render_m3u(alt_channels), "fresh")]

        def fake_check(candidates, settings_arg, previous=None, priority_ids=None):
            return {
                item.probe_key: health_by_url.get(item.url, BAD) for item in candidates
            }

        if important is not None:
            (self.root / "important_channels.json").write_text(
                json.dumps({"channels": important}), encoding="utf-8"
            )
        with (
            patch("iptv_builder.builder.fetch_sources", return_value=sources),
            patch("iptv_builder.builder.fetch_alternative_sources", return_value=alt_results),
            patch("iptv_builder.builder.check_candidates", side_effect=fake_check),
            redirect_stdout(io.StringIO()),
        ):
            return run_build(self.config, self.root)

    def test_watched_channel_is_repaired_from_alternative_feed(self):
        normal = _named("Normal", "https://s.test/normal", "Normal.us")
        old_important = _named("Important", "https://s.test/old-dead", "Important.us")
        atomic_write(self.root / "playlist.m3u", render_m3u([old_important, normal]))
        fresh_important = _named("Important", "https://fresh.test/live", "Important.us")
        health = {
            normal.url: OK,
            old_important.url: BAD,
            fresh_important.url: OK,
        }

        report = self._run(
            [normal, old_important],
            [fresh_important],
            health,
            important=["Important.us"],
        )

        self.assertEqual(report["status"], "published")
        repaired = report["watched_repair"]
        self.assertEqual(repaired["repaired_count"], 1)
        self.assertEqual(repaired["still_missing_count"], 0)
        self.assertEqual(repaired["repaired"][0]["identity"], "id:important.us")
        published = parse((self.root / "playlist.m3u").read_text(encoding="utf-8"))
        by_id = {item.channel_id: item for item in published}
        self.assertIn("Important.us", by_id)
        self.assertEqual(by_id["Important.us"].url, fresh_important.url)
        self.assertEqual(by_id["Important.us"].name, "Important")
        stored = read_json(self.root / "build_report.json")
        self.assertEqual(stored["watched_repair"]["repaired_count"], 1)

    def test_repair_can_be_disabled_and_reports_still_missing(self):
        self.config = settings(
            extra_sources=(self.source,),
            alternative_sources=(self.alt_source,),
            check_links=True,
            repair_watched=False,
        )
        normal = _named("Normal", "https://s.test/normal", "Normal.us")
        fresh_important = _named("Important", "https://fresh.test/live", "Important.us")
        health = {normal.url: OK, fresh_important.url: OK}

        report = self._run([normal], [fresh_important], health, important=["Important.us"])

        self.assertFalse(report["watched_repair"]["enabled"])
        published = parse((self.root / "playlist.m3u").read_text(encoding="utf-8"))
        self.assertEqual([item.channel_id for item in published], ["Normal.us"])

    def test_healthy_watched_channel_reports_no_targets(self):
        normal = _named("Normal", "https://s.test/normal", "Normal.us")
        important_ok = _named("Important", "https://s.test/ok", "Important.us")
        health = {normal.url: OK, important_ok.url: OK}

        report = self._run([normal, important_ok], [], health, important=["Important.us"])

        repaired = report["watched_repair"]
        self.assertTrue(repaired["enabled"])
        self.assertEqual(repaired["targets"], 0)
