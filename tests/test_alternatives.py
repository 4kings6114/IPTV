"""Manual alternates must not change canonical identity/count/publication guards."""

import io
import tempfile
import unittest
from collections import Counter
from contextlib import redirect_stdout
from dataclasses import replace
from pathlib import Path
from unittest.mock import patch

from iptv_builder.alternatives import (
    ALTERNATIVES_FILE,
    manual_alternatives,
    suggest_alternatives,
)
from iptv_builder.builder import BuildError, run_build, select_channels
from iptv_builder.config import Source
from iptv_builder.health import ProbeResult
from iptv_builder.m3u import parse, render_m3u, validate_output
from iptv_builder.site import stage_site
from iptv_builder.sources import SourceResult
from tests.helpers import channel, settings

OK = ProbeResult("healthy", "fixture")
BAD = ProbeResult("http_error", "HTTP 404")


class ManualAlternativeTests(unittest.TestCase):
    def choose(self, items, results=None, config=None, primary=None):
        config = config or settings()
        if results is None:
            results = {item.probe_key: OK for item in items}
        if primary is None:
            primary = select_channels(items, results, {}, [], config).channels
        return manual_alternatives(items, primary, results, {}, config, select_channels)

    def test_two_best_distinct_urls_are_adjacent_and_third_is_omitted(self):
        high = channel(name="Example (1080p)", url="https://a.test/high")
        low = channel(name="Example (720p)", url="https://b.test/low")
        third = channel(name="Example (480p)", url="https://c.test/third")
        single = channel(name="Single", tvg_id="Single.us", url="https://s.test/only")
        items, report = self.choose([third, low, single, high, low])
        self.assertEqual([item.url for item in items], [high.url, low.url, single.url])
        self.assertEqual(items[0], high)
        self.assertEqual(items[1].name, "Example (720p) [جایگزین]")
        self.assertEqual(items[1].attrs["tvg-name"], items[1].name)
        self.assertEqual(items[0].identity, items[1].identity)
        self.assertEqual(report["channels_with_alternative"], 1)
        self.assertEqual(report["entries"], 3)
        validate_output(render_m3u(items), 3)

    def test_sensitive_candidate_urls_are_not_published_as_alternates(self):
        primary = channel(url="https://primary.test/live.m3u8")
        private = channel(url="https://private.test/live.m3u8?token=do-not-publish")
        entries, report = self.choose(
            [primary, private],
            {primary.probe_key: OK, private.probe_key: OK},
            primary=[primary],
        )
        self.assertEqual([item.url for item in entries], [primary.url])
        self.assertEqual(report["channels_with_alternative"], 0)

    def test_failed_unchecked_and_grace_links_never_become_alternates(self):
        first = channel(url="https://s.test/a")
        second = channel(url="https://s.test/b")
        for result in (BAD, ProbeResult("unchecked", "disabled"), ProbeResult("timeout", "late")):
            with self.subTest(status=result.status):
                entries, report = self.choose(
                    [first, second],
                    {first.probe_key: OK, second.probe_key: result},
                    config=settings(drop_dead=False),
                    primary=[first],
                )
                self.assertEqual(entries, [first])
                self.assertEqual(report["channels_with_alternative"], 0)
        entries, _ = self.choose(
            [first, second], {first.probe_key: BAD, second.probe_key: OK}, primary=[first]
        )
        self.assertEqual(entries, [first])

    def test_cache_healthy_is_eligible_but_not_a_fresh_playback_claim(self):
        first = channel(url="https://s.test/a")
        second = channel(url="https://s.test/b")
        entries, _ = self.choose(
            [first, second],
            {first.probe_key: OK, second.probe_key: replace(OK, cached=True)},
        )
        self.assertEqual(len(entries), 2)

    def test_headers_do_not_make_same_endpoint_a_second_link(self):
        first = channel(url="https://s.test/a|User-Agent=first")
        second = channel(url="https://s.test/a|User-Agent=second")
        entries, report = self.choose([first, second])
        self.assertEqual(len(entries), 1)
        self.assertEqual(report["channels_with_alternative"], 0)

    def test_primary_urls_are_reserved_and_other_alternative_is_tried(self):
        first = channel(tvg_id="A.us", url="https://s.test/a")
        second = channel(tvg_id="B.us", url="https://s.test/b")
        collision = channel(tvg_id="A.us", url=second.url + "|User-Agent=another")
        fallback = channel(tvg_id="A.us", url="https://s.test/c")
        entries, _ = self.choose([first, second, collision, fallback], primary=[first, second])
        self.assertEqual(
            [item.request_url for item in entries], [first.url, fallback.url, second.url]
        )

    def test_alternate_collisions_try_another_endpoint(self):
        first = channel(tvg_id="A.us", url="https://s.test/a")
        second = channel(tvg_id="B.us", url="https://s.test/b")
        a = channel(tvg_id="A.us", url="https://s.test/c")
        b = channel(tvg_id="B.us", url=a.url + "|User-Agent=another")
        spare = channel(tvg_id="B.us", url="https://s.test/d")
        entries, report = self.choose([first, second, a, b, spare], primary=[first, second])
        self.assertEqual(report["channels_with_alternative"], 2)
        self.assertEqual(len({item.request_url for item in entries}), 4)

    def test_group_epg_and_alternate_specific_playback_directives_survive(self):
        first = channel(url="https://s.test/a", group="curated").with_attribute(
            "tvg-id", "guide.one"
        )
        first = first.with_attribute("x-original-tvg-id", "Example.us")
        second = (
            channel(
                name="Example (480p)",
                url="https://s.test/b",
                group="other",
                directives=("#EXTVLCOPT:http-referrer=https://player.test/",),
            )
            .with_attribute("tvg-id", "guide.one")
            .with_attribute("x-original-tvg-id", "Example.us")
        )
        entries, _ = self.choose([first, second], primary=[first])
        self.assertEqual(entries[1].group, "curated")
        self.assertEqual(entries[1].attrs["tvg-id"], "guide.one")
        self.assertEqual(entries[1].identity, first.identity)
        self.assertEqual(entries[1].headers, second.headers)
        self.assertEqual(parse(render_m3u(entries))[1].ext, entries[1].ext)

    def test_regional_and_name_only_identities_stay_separate(self):
        items = [
            channel(tvg_id="Local.us@East", url="https://s.test/east"),
            channel(tvg_id="Local.us@West", url="https://s.test/west"),
            channel(name="Local (720p)", tvg_id="", url="https://s.test/one"),
            channel(name="Local (480p)", tvg_id="", url="https://s.test/two"),
        ]
        entries, report = self.choose(items)
        self.assertEqual(report["channels_with_alternative"], 1)
        self.assertEqual(sorted(Counter(item.identity for item in entries).values()), [1, 1, 2])

    def test_source_preference_is_reused_for_second_choice(self):
        items = [channel(url=f"https://{host}.test/live") for host in ("a", "b", "c")]
        entries, _ = self.choose(items, config=settings(preferred_sources=("c.test", "b.test")))
        self.assertEqual([item.url for item in entries], [items[2].url, items[1].url])

    def test_alternate_prefers_distinct_host_at_equal_source_and_drm_live_tier(self):
        primary = channel(name="Example (1080p)", url="https://cdn1.test/1080")
        same_host = channel(name="Example (720p)", url="https://cdn1.test/720")
        other_host = channel(name="Example (480p)", url="https://cdn2.test/480")
        entries, report = self.choose([primary, same_host, other_host])
        self.assertEqual([item.url for item in entries], [primary.url, other_host.url])
        self.assertEqual(report["channels_with_distinct_host_alternative"], 1)

        # Explicit source preference still overrides host diversity.
        entries, report = self.choose(
            [primary, same_host, other_host], config=settings(preferred_sources=("cdn1.test",))
        )
        self.assertEqual([item.url for item in entries], [primary.url, same_host.url])
        self.assertEqual(report["channels_with_distinct_host_alternative"], 0)

        # Clean live stream on same host still beats DRM stream on another host.
        results = {
            primary.probe_key: OK,
            same_host.probe_key: OK,
            other_host.probe_key: ProbeResult("healthy", "drm", drm=True),
        }
        entries, _ = self.choose([primary, same_host, other_host], results=results)
        self.assertEqual([item.url for item in entries], [primary.url, same_host.url])

    def test_missing_alternative_reasons_are_attributed_in_report(self):
        with_alt = channel(tvg_id="WithAlt.us", url="https://s.test/with-alt")
        with_alt_second = channel(tvg_id="WithAlt.us", url="https://b.test/with-alt")
        lonely = channel(tvg_id="Lonely.us", url="https://s.test/lonely")
        sick = channel(tvg_id="Sick.us", url="https://s.test/sick")
        sick_second = channel(tvg_id="Sick.us", url="https://b.test/sick")
        doomed = channel(tvg_id="Doomed.us", url="https://s.test/doomed")
        first = channel(tvg_id="First.us", url="https://s.test/first")
        first_second = channel(tvg_id="First.us", url="https://c.test/first")
        second = channel(tvg_id="Second.us", url="https://s.test/second")
        # One endpoint shared by two identities: the first primary's alternate
        # reserves it, so the second primary has a healthy candidate that is
        # no longer selectable.
        shared_second = channel(tvg_id="Second.us", url="https://c.test/first")
        results = {
            with_alt.probe_key: OK,
            with_alt_second.probe_key: OK,
            lonely.probe_key: OK,
            sick.probe_key: OK,
            sick_second.probe_key: BAD,
            doomed.probe_key: BAD,
            first.probe_key: OK,
            first_second.probe_key: OK,
            second.probe_key: OK,
            shared_second.probe_key: OK,
        }
        entries, report = self.choose(
            [
                with_alt, with_alt_second, lonely, sick, sick_second, doomed,
                first, first_second, second, shared_second,
            ],
            results=results,
            primary=[with_alt, lonely, sick, doomed, first, second],
        )
        self.assertEqual(report["channels_with_alternative"], 2)
        self.assertEqual(report["channels_without_alternative"], 4)
        self.assertEqual(report["missing_primary_unhealthy"], 1)
        self.assertEqual(report["missing_no_candidate"], 1)
        self.assertEqual(report["missing_no_healthy_candidate"], 1)
        self.assertEqual(report["missing_no_selectable_candidate"], 1)
        self.assertEqual(
            report["channels_without_alternative"],
            sum(
                report[key]
                for key in (
                    "missing_primary_unhealthy",
                    "missing_no_candidate",
                    "missing_no_healthy_candidate",
                    "missing_no_selectable_candidate",
                )
            ),
        )
        self.assertEqual(len(entries), 8)
        self.assertEqual(
            [item.identity for item in entries].count(with_alt.identity), 2
        )


class AlternativeBuildTests(unittest.TestCase):
    def test_candidate_only_source_supplies_only_healthy_alternates_for_selected_channels(self):
        primary = channel(
            name="Example (720p)",
            tvg_id="Example.us",
            url="https://primary.test/live.m3u8",
        )
        alternate = channel(
            name="Example (1080p)",
            tvg_id="Example.us",
            url="https://backup.test/live.m3u8",
        )
        unrelated = channel(
            name="Unrelated",
            tvg_id="Unrelated.us",
            url="https://unrelated.test/live.m3u8",
        )
        source = Source("https://source.test/main", country="us")
        candidate_source = Source(
            "https://candidate.test/large-list", allow_unknown_country=True
        )
        config = settings(
            extra_sources=(source,),
            alternative_sources=(candidate_source,),
        )
        batches = []

        def check(items, *_):
            items = list(items)
            batches.append(items)
            return {
                item.probe_key: ProbeResult(
                    "healthy",
                    "fixture",
                    1080 if "1080p" in item.name else 720,
                )
                for item in items
            }

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            with (
                patch(
                    "iptv_builder.builder.fetch_sources",
                    return_value=[SourceResult(source, render_m3u([primary]), "fresh")],
                ),
                patch(
                    "iptv_builder.builder.fetch_alternative_sources",
                    return_value=[
                        SourceResult(
                            candidate_source,
                            render_m3u([alternate, unrelated]),
                            "fresh",
                        )
                    ],
                ),
                patch("iptv_builder.builder.check_candidates", side_effect=check),
                redirect_stdout(io.StringIO()),
            ):
                result = run_build(config, root)

            main_entries = parse((root / "playlist.m3u").read_text(encoding="utf-8"))
            alternative_entries = parse(
                (root / ALTERNATIVES_FILE).read_text(encoding="utf-8")
            )
            self.assertEqual(result["channels"], 1)
            self.assertEqual(result["checked_links"], 1)
            self.assertEqual([item.url for item in main_entries], [primary.url])
            self.assertEqual(
                [item.url for item in alternative_entries], [primary.url, alternate.url]
            )
            self.assertEqual(result["alternatives"]["candidate_sources_fetched"], 1)
            self.assertEqual(result["alternatives"]["candidate_channels"], 1)
            self.assertEqual(result["alternatives"]["candidate_links_checked"], 1)
            self.assertEqual(result["alternatives"]["candidate_links_healthy"], 1)
            self.assertEqual(result["alternatives"]["channels_with_alternative"], 1)
            self.assertEqual(result["alternatives"]["channels_without_alternative"], 0)
            self.assertEqual(len(batches), 2)
            checked = {item.probe_key for batch in batches for item in batch}
            self.assertIn(primary.probe_key, checked)
            self.assertIn(alternate.probe_key, checked)
            self.assertNotIn(unrelated.probe_key, checked)

    def test_unavailable_candidate_source_does_not_block_main_build(self):
        primary = channel(
            name="Example",
            tvg_id="Example.us",
            url="https://primary.test/live.m3u8",
        )
        source = Source("https://source.test/main", country="us")
        candidate_source = Source("https://candidate.test/large-list")
        config = settings(
            extra_sources=(source,),
            alternative_sources=(candidate_source,),
        )
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            with (
                patch(
                    "iptv_builder.builder.fetch_sources",
                    return_value=[SourceResult(source, render_m3u([primary]), "fresh")],
                ),
                patch(
                    "iptv_builder.builder.fetch_alternative_sources",
                    return_value=[SourceResult(candidate_source, "", "failed", "offline")],
                ),
                patch(
                    "iptv_builder.builder.check_candidates",
                    return_value={primary.probe_key: OK},
                ),
                redirect_stdout(io.StringIO()),
            ):
                result = run_build(config, root)

            self.assertEqual(result["channels"], 1)
            self.assertEqual(result["alternative_sources"][0]["status"], "failed")
            self.assertEqual(result["alternatives"]["candidate_channels"], 0)
            self.assertEqual(result["alternatives"]["channels_without_alternative"], 1)
            self.assertEqual(result["alternatives"]["missing_no_candidate"], 1)
            self.assertEqual(
                [item.url for item in parse((root / "playlist.m3u").read_text())],
                [primary.url],
            )

    def test_publish_pages_no_churn_dry_run_and_guard_with_real_build(self):
        first = channel(name="Example (1080p)", url="https://s.test/a")
        second = channel(name="Example (720p)", url="https://s.test/b")
        source = Source("https://source.test/list", allow_unknown_country=True)
        config = settings(extra_sources=(source,))
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            candidates = [first, second]

            def fetch(*args):
                return [SourceResult(source, render_m3u(candidates), "fresh")]

            def check(items, *args):
                return {item.probe_key: OK for item in items}

            with (
                patch("iptv_builder.builder.fetch_sources", side_effect=fetch),
                patch("iptv_builder.builder.check_candidates", side_effect=check),
                redirect_stdout(io.StringIO()),
            ):
                result = run_build(config, root)
                self.assertEqual(result["channels"], 1)
                self.assertEqual(result["alternatives"]["entries"], 2)
                self.assertEqual(len(parse((root / "playlist.m3u").read_text())), 1)
                self.assertEqual(len(parse((root / ALTERNATIVES_FILE).read_text())), 2)
                before = {p.name: p.read_bytes() for p in root.iterdir() if p.is_file()}
                result = run_build(config, root)
                self.assertEqual(result["status"], "unchanged")
                self.assertTrue(
                    all((root / name).read_bytes() == data for name, data in before.items())
                )
                stage_site(root, root / ".cache/iptv/last_run.json", root / "site")
                self.assertEqual(len(parse((root / "site" / ALTERNATIVES_FILE).read_text())), 2)
                self.assertIn(ALTERNATIVES_FILE, (root / "site/index.html").read_text())
                candidates.append(channel(url="https://s.test/0"))
                dry = run_build(config, root, dry_run=True)
                self.assertEqual(dry["status"], "dry_run")
                with self.assertRaises(BuildError):
                    # Two URLs for one network cannot satisfy a two-network minimum.
                    run_build(replace(config, min_channels=2), root)
                self.assertTrue(
                    all((root / name).read_bytes() == data for name, data in before.items())
                )


class SuggestAlternativeTests(unittest.TestCase):
    def suggest(self, primaries, pool, results, settings_=None):
        urls = {item.request_url for item in primaries}
        return suggest_alternatives(
            primaries, results, pool, urls, settings_ or settings()
        )

    def test_same_name_under_another_identity_is_suggested(self):
        primary = channel(name="Star Plus (1080p)", tvg_id="star.in", url="https://p.test/a")
        alt = channel(name="Star Plus (720p)", tvg_id="starplus.in", url="https://q.test/b")
        out = self.suggest([primary], [alt], {primary.probe_key: OK, alt.probe_key: OK})
        self.assertEqual(out["count"], 1)
        row = out["suggestions"][0]
        self.assertEqual(row["suggested_url"], alt.request_url)
        self.assertEqual(row["suggested_identity"], "id:starplus.in")
        self.assertTrue(row["suggested_healthy"])

    def test_country_conflict_and_same_identity_are_skipped(self):
        primary = channel(name="Star Plus (1080p)", tvg_id="star.in", url="https://p.test/a")
        foreign = channel(
            name="Star Plus (720p)", tvg_id="other.in", url="https://q.test/b"
        ).with_attribute("tvg-country", "us")
        sibling = channel(name="Star Plus (720p)", tvg_id="star.in", url="https://s.test/c")
        # A distinct same-identity URL means the identity is not a
        # no-candidate gap, so nothing is suggested.
        out = self.suggest(
            [primary], [foreign, sibling], {primary.probe_key: OK, foreign.probe_key: OK}
        )
        self.assertEqual(out["count"], 0)
        # A failing primary never earns a suggestion.
        failing = self.suggest(
            [primary], [foreign], {primary.probe_key: BAD, foreign.probe_key: OK}
        )
        self.assertEqual(failing["count"], 0)

    def test_country_conflict_blocks_but_unknown_country_allows(self):
        primary = channel(name="Star Plus (1080p)", tvg_id="star.in", url="https://p.test/a")
        foreign = channel(
            name="Star Plus (720p)", tvg_id="other.in", url="https://q.test/b"
        ).with_attribute("tvg-country", "us")
        # The primary has no declared country here, so the match is allowed;
        # with both countries declared and different it must be skipped.
        clash = self.suggest([primary], [foreign], {primary.probe_key: OK, foreign.probe_key: OK})
        self.assertEqual(clash["count"], 1)
        declared = channel(
            name="Star Plus (1080p)", tvg_id="star.in", url="https://p.test/a"
        ).with_attribute("tvg-country", "in")
        vetoed = self.suggest(
            [declared], [foreign], {declared.probe_key: OK, foreign.probe_key: OK}
        )
        self.assertEqual(vetoed["count"], 0)
        zee = channel(name="Zee Cinema (1080p)", tvg_id="zee.in", url="https://p.test/z")
        zee_alt = channel(name="Zee Cinema (576p)", tvg_id="zeecinema.in", url="https://q.test/z")
        out = self.suggest([zee], [zee_alt], {zee.probe_key: OK, zee_alt.probe_key: OK})
        self.assertEqual(out["count"], 1)
