import io
import json
import tempfile
import unittest
from contextlib import redirect_stdout
from dataclasses import replace
from pathlib import Path
from unittest.mock import patch

from iptv_builder.builder import (
    BuildError,
    _apply_playback_policy,
    _at_risk_rows,
    _attach_probe_referers,
    _quality_band,
    guard_output,
    run_build,
    select_channels,
    update_history,
)
from iptv_builder.config import PlaybackOptions, Source
from iptv_builder.health import ProbeResult
from iptv_builder.m3u import parse, render_m3u
from iptv_builder.publication import verify_files
from iptv_builder.sources import SourceResult
from iptv_builder.storage import atomic_write, read_json
from tests.helpers import channel, settings

OK = ProbeResult("healthy", "valid HLS")
BAD = ProbeResult("http_error", "HTTP 404")


class SelectionTests(unittest.TestCase):
    def test_broken_high_quality_falls_back_to_healthy_low_quality(self):
        high = channel(name="Example (1080p)", url="https://s.test/high", tvg_id="Example.us@HD")
        low = channel(
            name="Different Display Name (480p)", url="https://s.test/low", tvg_id="Example.us@SD"
        )
        result = select_channels(
            [high, low], {high.probe_key: BAD, low.probe_key: OK}, {}, [], settings()
        )
        self.assertEqual([item.url for item in result.channels], [low.url])

    def test_manifest_resolution_beats_unreliable_name_resolution(self):
        high_name = channel(name="Example (1080p)", url="https://s.test/a")
        master = channel(name="Example", url="https://s.test/b")
        results = {
            high_name.probe_key: OK,
            master.probe_key: ProbeResult("healthy", "master", 2160),
        }
        chosen = select_channels([high_name, master], results, {}, [], settings()).channels
        self.assertEqual(chosen[0].url, master.url)

    def test_one_failed_build_has_grace_but_two_do_not(self):
        item = channel()
        results = {item.probe_key: BAD}
        first_history = update_history(results, {}, "2026-01-01T00:00:00+00:00")
        first = select_channels([item], results, first_history, [item], settings())
        self.assertEqual(first.retained_unverified, 1)
        self.assertEqual(len(first.channels), 1)
        second_history = update_history(results, first_history, "2026-01-02T00:00:00+00:00")
        second = select_channels([item], results, second_history, [item], settings())
        self.assertFalse(second.channels)
        # Failed new links never enter the playlist under the grace policy.
        self.assertFalse(select_channels([item], results, first_history, [], settings()).channels)

    def test_healthy_low_quality_beats_unverified_old_high_quality(self):
        high = channel(name="Example (1080p)", url="https://s.test/high")
        low = channel(name="Example (480p)", url="https://s.test/low")
        results = {high.probe_key: BAD, low.probe_key: OK}
        history = update_history(results, {}, "now")
        self.assertEqual(
            select_channels([high, low], results, history, [high], settings()).channels[0].url,
            low.url,
        )

    def test_manual_group_wins_while_healthy_quality_is_still_selected(self):
        automatic = channel(name="Example (1080p)", url="https://s.test/high", group="auto")
        manual = channel(
            name="Example (480p)", url="https://s.test/low", group="custom", manual=True
        )
        results = {automatic.probe_key: OK, manual.probe_key: OK}
        final = select_channels([automatic, manual], results, {}, [], settings()).channels
        self.assertEqual((final[0].url, final[0].group), (automatic.url, "custom"))

    def test_drop_dead_false_is_explicit_unverified_opt_out(self):
        item = channel()
        result = select_channels([item], {item.probe_key: BAD}, {}, [], settings(drop_dead=False))
        self.assertEqual(len(result.channels), 1)
        self.assertEqual(result.retained_unverified, 1)

    def test_regional_feeds_are_not_merged_and_url_collisions_are_deduplicated(self):
        east = channel(tvg_id="Example.us@East", url="https://s.test/east")
        west = channel(tvg_id="Example.us@West", url="https://s.test/west")
        duplicate = channel(tvg_id="Another.us", url=east.url)
        results = {east.probe_key: OK, west.probe_key: OK}
        final = select_channels([east, west, duplicate], results, {}, [], settings()).channels
        self.assertEqual(len(final), 2)
        self.assertEqual(len({item.url for item in final}), 2)

    def test_explicit_language_metadata_wins_over_country_or_source_hints(self):
        from iptv_builder import catalog as g
        from iptv_builder.classification import prepare_channels

        config = settings()
        overrides = {"channels": {}, "names": {}}
        item = channel(name="Example TV", tvg_id="ExampleTV.ir@SD")
        country = prepare_channels(
            render_m3u([item]), Source("country", country="ir"), config, overrides, (set(), set())
        )
        persian = prepare_channels(
            render_m3u([item]),
            Source("persian", country="ir", language="fa"),
            config,
            overrides,
            (set(), set()),
        )
        selected = select_channels(
            country + persian, {item.probe_key: OK}, {}, [], config
        ).channels[0]
        self.assertEqual((selected.group, selected.attrs["tvg-language"]), (g.FA_MOV, "fa"))
        item = channel(name="Example News", tvg_id="Example.ir@SD")
        english = prepare_channels(
            render_m3u([item.with_attribute("tvg-language", "en")]),
            Source("country", country="ir"),
            config,
            overrides,
            (set(), set()),
        )
        hint = prepare_channels(
            render_m3u([item]),
            Source("persian", country="ir", language="fa"),
            config,
            overrides,
            (set(), set()),
        )
        selected = select_channels(hint + english, {item.probe_key: OK}, {}, [], config).channels[0]
        self.assertEqual((selected.group, selected.attrs["tvg-language"]), (g.EN_NEWS, "en"))

    def test_history_preserves_last_success_and_skipped_checks_do_not_advance_failures(self):
        item = channel()
        healthy = update_history({item.probe_key: OK}, {}, "first")
        failed = update_history({item.probe_key: BAD}, healthy, "second")
        self.assertEqual(failed[item.probe_key]["last_success"], "first")
        self.assertEqual(failed[item.probe_key]["consecutive_failures"], 1)
        unchecked = update_history(
            {item.probe_key: ProbeResult("unchecked", "disabled")}, failed, "third"
        )
        self.assertEqual(unchecked, failed)

    def test_guards_never_allow_empty_and_percentage_limit_is_configurable(self):
        with self.assertRaises(BuildError):
            guard_output(settings(max_drop_ratio=1), 100, 0)
        with self.assertRaises(BuildError):
            guard_output(settings(), 100, 69)
        guard_output(settings(), 100, 70)
        guard_output(settings(max_drop_ratio=1), 100, 1)

    def test_probe_referer_fallback_is_attached_with_result_alias(self):
        item = channel(url="https://s.test/live.m3u8")
        result = ProbeResult("healthy", "recovered via Referer", referer="https://s.test/")
        results = {item.probe_key: result}
        attached = _attach_probe_referers([item], results)
        self.assertEqual(attached[0].headers.get("referer"), "https://s.test/")
        self.assertIn("#EXTVLCOPT:http-referrer=https://s.test/", attached[0].ext)
        self.assertNotEqual(attached[0].probe_key, item.probe_key)
        self.assertIs(results[attached[0].probe_key], result)
        # Attaching twice must not duplicate the directive.
        self.assertEqual(_attach_probe_referers(attached, results), attached)
        # Channels without a required Referer are untouched.
        plain = channel(url="https://s.test/other.m3u8")
        self.assertEqual(
            _attach_probe_referers([plain], {plain.probe_key: OK}), [plain]
        )

    def test_selection_prefers_non_drm_live_and_https_tiebreak(self):
        drm = channel(name="Example (1080p)", url="https://a.test/drm")
        vod = channel(name="Example (1080p)", url="https://b.test/vod")
        plain_http = channel(name="Example (720p)", url="http://a.test/live")
        plain_https = channel(name="Example (720p)", url="https://z.test/live")
        results = {
            drm.probe_key: ProbeResult("healthy", "hls", 1080, protocol="hls", drm=True),
            vod.probe_key: ProbeResult("healthy", "hls", 1080, protocol="hls", vod=True),
            plain_http.probe_key: ProbeResult("healthy", "hls", 720, protocol="hls"),
            plain_https.probe_key: ProbeResult("healthy", "hls", 720, protocol="hls"),
        }
        chosen = select_channels(
            [drm, vod, plain_http, plain_https], results, {}, [], settings()
        ).channels[0]
        self.assertEqual(chosen.url, plain_https.url)
        # Higher live non-DRM resolution still beats HTTPS tie-breaker.
        hd_http = channel(name="Example (1080p)", url="http://a.test/hd")
        results[hd_http.probe_key] = ProbeResult("healthy", "hls", 1080, protocol="hls")
        chosen = select_channels([plain_https, hd_http], results, {}, [], settings()).channels[0]
        self.assertEqual(chosen.url, hd_http.url)


class BuildTests(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.root = Path(self.directory.name)
        self.source = Source("https://source.test/playlist", country="us")
        self.config = settings(extra_sources=(self.source,), check_links=False)
        self.item = channel(group="ignored")

    def build(self, channels=None, config=None, dry_run=False, sources=None):
        if sources is None:
            sources = [SourceResult(self.source, render_m3u(channels or [self.item]), "fresh")]
        with (
            patch("iptv_builder.builder.fetch_sources", return_value=sources),
            redirect_stdout(io.StringIO()),
        ):
            return run_build(config or self.config, self.root, dry_run=dry_run)

    def test_first_build_and_unchanged_second_build(self):
        self.assertEqual(self.build()["status"], "published")
        files = {path.name: path.read_bytes() for path in self.root.iterdir() if path.is_file()}
        mtimes = {
            path.name: path.stat().st_mtime_ns for path in self.root.iterdir() if path.is_file()
        }
        self.assertEqual(self.build()["status"], "unchanged")
        self.assertEqual(
            files, {path.name: path.read_bytes() for path in self.root.iterdir() if path.is_file()}
        )
        self.assertEqual(
            mtimes,
            {path.name: path.stat().st_mtime_ns for path in self.root.iterdir() if path.is_file()},
        )

    def test_public_outputs_drop_sensitive_streams_and_signed_metadata(self):
        safe = channel(name="Safe", tvg_id="Safe.us", url="https://streams.test/safe.m3u8")
        private_stream = channel(
            name="Private", tvg_id="Private.us", url="https://streams.test/live?token=private-value"
        )
        signed_logo = channel(
            name="Logo", tvg_id="Logo.us", url="https://streams.test/logo.m3u8"
        ).with_attribute("tvg-logo", "https://icons.test/logo.png?token=private-value")
        self.build(channels=[safe, private_stream, signed_logo])
        for filename in ("playlist.m3u", "playlist-alternatives.m3u", "kids.m3u"):
            text = (self.root / filename).read_text(encoding="utf-8")
            channels = parse(text)
            ids = {item.channel_id for item in channels}
            self.assertNotIn("Private.us", ids)
            self.assertNotIn("private-value", text)
            if filename != "kids.m3u":
                self.assertEqual(ids, {"Safe.us", "Logo.us"})
                logo = next(item for item in channels if item.channel_id == "Logo.us")
                self.assertNotIn("token", logo.attrs.get("tvg-logo", ""))

    def test_build_profile_sanitizes_signed_logo_from_candidate_pool(self):
        candidate = channel(
            name="Fixture (1080p)",
            tvg_id="Fixture.us",
            url="https://streams.test/fixture.m3u8",
        ).with_attribute("tvg-logo", "https://icons.test/logo.png?token=private-value")
        (self.root / "profiles.json").write_text(
            json.dumps(
                {
                    "profiles": {
                        "4k-fhd": {
                            "min_resolution": 1080,
                            "https_only": True,
                            "exclude_drm": True,
                            "live_only": True,
                        }
                    }
                }
            ),
            encoding="utf-8",
        )

        self.build(channels=[candidate])

        text = (self.root / "profile-4k-fhd.m3u").read_text(encoding="utf-8")
        exported = parse(text)
        self.assertEqual([item.channel_id for item in exported], ["Fixture.us"])
        self.assertNotIn("tvg-logo", exported[0].attrs)
        self.assertNotIn("private-value", text)
        verify_files({"profile-4k-fhd.m3u": text})

    def test_large_drop_does_not_touch_playlist_backup_or_health_history(self):
        old = [
            channel(
                name=f"Channel {index}", tvg_id=f"Channel{index}.us", url=f"https://s.test/{index}"
            )
            for index in range(10)
        ]
        atomic_write(self.root / "playlist.m3u", render_m3u(old))
        atomic_write(self.root / "playlist-backup.m3u", "existing backup")
        atomic_write(self.root / ".cache/iptv/link-health.json", '{"links": {}}\n')
        before = {
            path: path.read_bytes()
            for path in [
                self.root / "playlist.m3u",
                self.root / "playlist-backup.m3u",
                self.root / ".cache/iptv/link-health.json",
            ]
        }
        with self.assertRaises(BuildError):
            self.build(channels=[old[0]])
        self.assertTrue(all(path.read_bytes() == data for path, data in before.items()))
        self.assertEqual(read_json(self.root / ".cache/iptv/last_run.json")["status"], "blocked")
        self.assertFalse((self.root / ".cache/iptv/backups").exists())

    def test_unavailable_source_guard_runs_before_link_checks(self):
        failure = SourceResult(self.source, "", "failed", "HTTP 503")
        with patch("iptv_builder.builder.check_candidates") as checked:
            with self.assertRaises(BuildError):
                self.build(sources=[failure])
            checked.assert_not_called()
        self.assertFalse((self.root / "playlist.m3u").exists())

    def test_dry_run_never_changes_published_files_history_or_backups(self):
        self.build()
        before = {
            path: path.read_bytes()
            for path in self.root.rglob("*")
            if path.is_file() and path.name != "last_run.json"
        }
        new = channel(name="New Channel", tvg_id="New.us", url="https://s.test/new")
        result = self.build(channels=[self.item, new], dry_run=True)
        self.assertEqual(result["status"], "dry_run")
        self.assertTrue(all(path.read_bytes() == data for path, data in before.items()))
        self.assertFalse((self.root / "playlist-backup.m3u").exists())
        self.assertFalse((self.root / ".cache/iptv/backups").exists())

    def test_backup_is_previous_valid_playlist_and_not_rotated_for_report_only_changes(self):
        self.build()
        old = (self.root / "playlist.m3u").read_bytes()
        new = channel(name="New Channel", tvg_id="New.us", url="https://s.test/new")
        self.build(channels=[self.item, new])
        backup = self.root / "playlist-backup.m3u"
        self.assertEqual(backup.read_bytes(), old)
        mtime = backup.stat().st_mtime_ns
        cached = SourceResult(self.source, render_m3u([self.item, new]), "cached", "HTTP 503")
        self.build(sources=[cached])
        self.assertEqual(backup.stat().st_mtime_ns, mtime)
        self.assertEqual(len(list((self.root / ".cache/iptv/backups").glob("*.m3u"))), 1)

    def test_empty_splits_are_cleared_instead_of_left_stale(self):
        atomic_write(self.root / "kids.m3u", render_m3u([self.item]))
        self.build()
        self.assertFalse(parse((self.root / "kids.m3u").read_text()))

    def test_new_invalid_link_is_not_published(self):
        with patch(
            "iptv_builder.builder.check_candidates", return_value={self.item.probe_key: BAD}
        ):
            with self.assertRaises(BuildError):
                self.build(config=replace(self.config, check_links=True))
        self.assertFalse((self.root / "playlist.m3u").exists())

    def test_removed_and_excluded_channel_is_not_resurrected_from_previous_output(self):
        self.build()
        (self.root / "exclude.txt").write_text("Example\n", encoding="utf-8")
        new = channel(name="New Channel", tvg_id="New.us", url="https://s.test/new")
        self.build(channels=[self.item, new])
        final = parse((self.root / "playlist.m3u").read_text())
        self.assertEqual([item.name for item in final], ["New Channel"])

    def test_verify_selected_segments_promotes_backup_and_hides_segment_urls(self):
        from iptv_builder.builder import _stable_report

        primary = channel(
            name="Example (1080p)", tvg_id="Example.us", url="https://a.test/live.m3u8"
        )
        backup = channel(
            name="Example (720p)", tvg_id="Example.us", url="https://b.test/live.m3u8"
        )
        alt_bad = channel(
            name="Example (480p)", tvg_id="Example.us", url="https://c.test/live.m3u8"
        )
        alt_good = channel(
            name="Example (360p)", tvg_id="Example.us", url="https://d.test/live.m3u8"
        )
        initial = {
            primary.probe_key: ProbeResult(
                "healthy",
                "ok",
                1080,
                protocol="hls",
                segment_url="https://a.test/secret-seg.ts",
                segment_origin="https://a.test/live.m3u8",
            ),
            backup.probe_key: ProbeResult(
                "healthy",
                "ok",
                720,
                protocol="hls",
                segment_url="https://b.test/good-seg.ts",
                segment_origin="https://b.test/live.m3u8",
            ),
            alt_bad.probe_key: ProbeResult(
                "healthy",
                "ok",
                480,
                protocol="hls",
                segment_url="https://c.test/bad-seg.ts",
                segment_origin="https://c.test/live.m3u8",
            ),
            alt_good.probe_key: ProbeResult(
                "healthy",
                "ok",
                360,
                protocol="hls",
                segment_url="https://d.test/good-seg.ts",
                segment_origin="https://d.test/live.m3u8",
            ),
        }

        def fake_verify(selected, results, cfg, verified_keys=None):
            already = verified_keys or set()
            out = {}
            for item in selected:
                key = item.probe_key
                if key in already or key in out:
                    continue
                if key in {primary.probe_key, alt_bad.probe_key}:
                    out[key] = ProbeResult("http_error", "Segment check failed: HTTP 403")
                else:
                    out[key] = replace(
                        results[key],
                        reason="Valid HLS playlist and verified selected segment",
                        segment_url="",
                        segment_origin="",
                    )
            return out

        cfg = replace(self.config, check_links=True, verify_selected_segments=True)
        with (
            patch("iptv_builder.builder.check_candidates", return_value=dict(initial)),
            patch("iptv_builder.builder.verify_segments", side_effect=fake_verify),
        ):
            report = self.build(channels=[primary, backup, alt_bad, alt_good], config=cfg)

        final = parse((self.root / "playlist.m3u").read_text(encoding="utf-8"))
        self.assertEqual([item.request_url for item in final], ["https://b.test/live.m3u8"])
        alts = parse((self.root / "playlist-alternatives.m3u").read_text(encoding="utf-8"))
        self.assertEqual(
            [item.request_url for item in alts],
            ["https://b.test/live.m3u8", "https://d.test/live.m3u8"],
        )
        self.assertEqual(
            report["segment_verification"],
            {
                "enabled": True,
                "segment_probe_bytes": 4096,
                "checked": 4,
                "healthy": 2,
                "failed": 2,
                "replaced": 1,
            },
        )
        # In-memory segment URLs must never leak into persisted history or reports
        report_text = (self.root / "build_report.json").read_text(encoding="utf-8")
        history_text = (self.root / ".cache/iptv/link-health.json").read_text(encoding="utf-8")
        self.assertNotIn("secret-seg.ts", report_text)
        self.assertNotIn("secret-seg.ts", history_text)
        self.assertNotIn("segment_url", history_text)
        self.assertEqual(
            _stable_report({**report, "segment_verification": {"enabled": True, "checked": 1}}),
            _stable_report({**report, "segment_verification": {"enabled": True, "checked": 99}}),
        )

    def test_fresh_checkout_without_heavy_report_files_does_not_churn_summary(self):
        from local_bot.iptv_bot.views import compact_report

        first = self.build()
        self.assertEqual(first["status"], "published")
        summary_path = self.root / "build_summary.json"
        stats_path = self.root / "build_stats.txt"
        report_path = self.root / "build_report.json"
        html_path = self.root / "index.html"
        self.assertTrue(summary_path.is_file())
        # Compact JSON has no pretty-print indentation whitespace across lines.
        self.assertEqual(len(report_path.read_text(encoding="utf-8").splitlines()), 1)
        self.assertEqual(len(summary_path.read_text(encoding="utf-8").splitlines()), 1)
        summary_data = read_json(summary_path)
        compacted = compact_report(summary_data)
        self.assertEqual(compacted["channels"], 1)
        self.assertNotIn("editor", summary_data)

        summary_before = summary_path.read_bytes()
        stats_before = stats_path.read_bytes()
        first_stamp = summary_data["generated_at"]

        # Simulate a fresh CI checkout where heavy report/index files are not in Git,
        # while .cache/iptv/ (containing report-state.json) is restored from cache.
        report_path.unlink()
        html_path.unlink()
        second = self.build()
        self.assertEqual(second["status"], "unchanged")
        self.assertEqual(summary_path.read_bytes(), summary_before)
        self.assertEqual(stats_path.read_bytes(), stats_before)
        self.assertTrue(report_path.is_file())
        self.assertTrue(html_path.is_file())
        self.assertEqual(read_json(report_path)["generated_at"], first_stamp)


class PlaybackPolicyTests(unittest.TestCase):
    def test_quality_band_mapping(self):
        self.assertEqual(_quality_band(2160), "4K")
        self.assertEqual(_quality_band(1080), "FHD")
        self.assertEqual(_quality_band(720), "HD")
        self.assertEqual(_quality_band(576), "SD")

    def test_decoded_sample_corrects_claimed_quality_and_fills_missing(self):
        item = channel().with_attribute("tvg-quality", "FHD")
        plain = channel(url="https://s.test/other.m3u8")
        state = {
            item.probe_key: {"status": "decoded", "resolution": 576},
            plain.probe_key: {"status": "decoded", "resolution": 1080},
        }
        kept, fixes, quarantined = _apply_playback_policy(
            [item, plain], state, settings()
        )
        self.assertEqual(kept[0].attrs["tvg-quality"], "SD")
        self.assertEqual(kept[1].attrs["tvg-quality"], "FHD")
        self.assertEqual(len(fixes), 1)
        self.assertEqual(fixes[0]["before"], "FHD")
        self.assertEqual(fixes[0]["after"], "SD")
        self.assertEqual(quarantined, [])

    def test_quarantine_needs_consecutive_failures_and_respects_cap(self):
        config = settings(
            playback=PlaybackOptions(quarantine_after=3, quarantine_max=1)
        )
        first = channel()
        second = channel(url="https://s.test/second.m3u8")
        fresh = {"status": "decoded", "resolution": 720}
        strikes = {"status": "failed", "reason": "black", "fail_streak": 3}
        kept, _, _ = _apply_playback_policy(
            [first, second], {first.probe_key: fresh, second.probe_key: strikes}, config
        )
        self.assertEqual([c.url for c in kept], [first.url])
        # A streak below the threshold never quarantines.
        kept, _, _ = _apply_playback_policy(
            [first],
            {first.probe_key: {"status": "failed", "fail_streak": 2}},
            config,
        )
        self.assertEqual(len(kept), 1)
        # Cap of 1 keeps the second strike even though both qualify.
        both = {
            first.probe_key: {"status": "failed", "fail_streak": 4},
            second.probe_key: {"status": "failed", "fail_streak": 3},
        }
        kept, _, quarantined = _apply_playback_policy([first, second], both, config)
        self.assertEqual(len(kept), 1)
        self.assertEqual(len(quarantined), 1)
        self.assertEqual(quarantined[0]["identity"], first.identity)

    def test_empty_state_is_a_passthrough(self):
        items = [channel()]
        kept, fixes, quarantined = _apply_playback_policy(items, {}, settings())
        self.assertIs(kept, items)
        self.assertEqual(fixes, [])
        self.assertEqual(quarantined, [])

    def test_at_risk_lists_only_failing_published_links(self):
        healthy = channel()
        failing = channel(url="https://s.test/fail.m3u8")
        results = {
            healthy.probe_key: OK,
            failing.probe_key: ProbeResult("restricted", "HTTP 403"),
        }
        risk = _at_risk_rows([healthy, failing], results, {})
        self.assertEqual(risk["count"], 1)
        self.assertEqual(risk["channels"][0]["name"], failing.name)
        self.assertEqual(risk["channels"][0]["status"], "restricted")
        self.assertEqual(_at_risk_rows([healthy], results, {}), {})
