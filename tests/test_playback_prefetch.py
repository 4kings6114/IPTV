"""Offline tests for background playback prefetch overlapping the build."""

import json
import os
import tempfile
import unittest
from dataclasses import replace
from datetime import datetime, timedelta, timezone
from pathlib import Path
from unittest.mock import patch

from iptv_builder import playback as playback_module
from iptv_builder.builder import _playback_phase
from iptv_builder.m3u import render_m3u
from iptv_builder.playback import (
    PREFETCH_FILE,
    PREFETCH_RUNNING_FILE,
    consume_prefetch,
    prefetch_samples,
)
from tests.helpers import ROOT, channel, settings

DECODED = {"status": "decoded", "resolution": 720, "bitrate": 1500000}


def _fresh_stamp(offset_seconds: float = 0) -> str:
    return (datetime.now(timezone.utc) - timedelta(seconds=offset_seconds)).isoformat()


class PrefetchFixture(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.input_dir = self.root / "input"
        self.output_dir = self.root / "output"
        self.cache_dir = self.root / "cache"
        for path in (self.input_dir, self.output_dir, self.cache_dir):
            path.mkdir()
        self.settings = replace(settings(), playback=replace(settings().playback, enabled=True))
        self.channels = [
            channel(
                name=f"Channel {index}",
                url=f"https://streams.test/live{index}.m3u8",
                tvg_id=f"Ch{index}.us",
            )
            for index in range(3)
        ]
        self.write_playlist(self.channels)

    def write_playlist(self, channels):
        (self.output_dir / "playlist.m3u").write_text(render_m3u(channels, []), encoding="utf-8")

    def write_prefetch(self, payload):
        (self.cache_dir / PREFETCH_FILE).write_text(json.dumps(payload), encoding="utf-8")

    def read_prefetch(self):
        return json.loads((self.cache_dir / PREFETCH_FILE).read_text(encoding="utf-8"))

    def generated_result(self, records=(), state_updates=None, age=0.0):
        return {
            "schema": 1,
            "generated_at": _fresh_stamp(age),
            "candidates": len(records),
            "sampled": len(records),
            "records": list(records),
            "state_updates": state_updates or {},
        }


class PrefetchSamplesTests(PrefetchFixture):
    def test_prefetch_samples_writes_fresh_result_and_state_updates(self):
        with patch("iptv_builder.playback.sample", return_value=dict(DECODED)) as fake:
            result = prefetch_samples(
                self.settings, self.input_dir, self.output_dir, self.cache_dir
            )
        self.assertEqual(fake.call_count, len(self.channels))
        self.assertEqual(result["schema"], 1)
        self.assertEqual(result["sampled"], len(self.channels))
        stored = self.read_prefetch()
        self.assertEqual(stored["sampled"], len(self.channels))
        identities = {item["identity"] for item in stored["records"]}
        self.assertEqual(identities, {ch.identity for ch in self.channels})
        for item in stored["records"]:
            self.assertIn("checked_at", item)
        self.assertEqual(set(stored["state_updates"]), {ch.probe_key for ch in self.channels})
        age = (
            datetime.now(timezone.utc) - datetime.fromisoformat(stored["generated_at"])
        ).total_seconds()
        self.assertLess(age, 60)

    def test_only_changed_state_entries_are_recorded(self):
        stale_key = "0" * 40
        previous = {
            self.channels[0].probe_key: {
                "status": "timeout",
                "checked_at": "2020-01-01T00:00:00+00:00",
            },
            stale_key: {"status": "decoded"},
        }
        (self.cache_dir / "playback.json").write_text(json.dumps(previous), encoding="utf-8")
        with patch("iptv_builder.playback.sample", return_value=dict(DECODED)):
            result = prefetch_samples(
                self.settings, self.input_dir, self.output_dir, self.cache_dir
            )
        updates = result["state_updates"]
        self.assertIn(self.channels[0].probe_key, updates)
        self.assertEqual(updates[self.channels[0].probe_key]["status"], "decoded")
        self.assertNotIn(stale_key, updates)

    def test_alternatives_from_published_file_are_offered_as_backups(self):
        backup = channel(
            name="Channel 0 backup", url="https://backup.test/live0.m3u8", tvg_id="Ch0.us"
        )
        (self.output_dir / "playlist-alternatives.m3u").write_text(
            render_m3u([self.channels[0], backup], []), encoding="utf-8"
        )
        seen = {}

        def fake_sample(ch, _settings):
            seen[ch.request_url] = seen.get(ch.request_url, 0) + 1
            return dict(DECODED)

        with patch("iptv_builder.playback.sample", side_effect=fake_sample):
            prefetch_samples(self.settings, self.input_dir, self.output_dir, self.cache_dir)
        self.assertNotIn(backup.request_url, seen)  # backup only probed on issues


class ConsumePrefetchTests(PrefetchFixture):
    def test_consume_builds_report_and_prunes_to_current_channels(self):
        ch_a, ch_b, ch_c = self.channels
        record_a = {
            "identity": ch_a.identity,
            "name": ch_a.name,
            **DECODED,
            "checked_at": _fresh_stamp(),
        }
        record_b = {
            "identity": ch_b.identity,
            "name": ch_b.name,
            **DECODED,
            "checked_at": _fresh_stamp(),
        }
        self.write_prefetch(
            self.generated_result(
                records=[record_a, record_b],
                state_updates={
                    ch_a.probe_key: {**DECODED, "checked_at": _fresh_stamp()},
                    ch_b.probe_key: {**DECODED, "checked_at": _fresh_stamp()},
                    ch_c.probe_key: {**DECODED, "checked_at": _fresh_stamp()},
                },
            )
        )
        new_channel = channel(name="New today", url="https://new.test/x.m3u8", tvg_id="New.us")
        final = [ch_a, new_channel]
        previous = {ch_b.probe_key: {"status": "decoded"}}
        result = consume_prefetch(self.cache_dir, final, previous)
        self.assertIsNotNone(result)
        report, state = result
        self.assertTrue(report["prefetched"])
        self.assertEqual(report["sampled"], 1)  # only ch_a still exists
        self.assertEqual(report["total_channels"], 2)
        self.assertEqual([item["identity"] for item in report["samples"]], [ch_a.identity])
        self.assertEqual(set(state), {ch_a.probe_key})  # stale + foreign keys pruned
        self.assertEqual(report["summary"]["decoded"], 1)

    def test_stale_broken_or_missing_prefetch_returns_none(self):
        ch_a = self.channels[0]
        for payload in (
            self.generated_result(age=4 * 3600),
            {"schema": 99, "generated_at": _fresh_stamp(), "records": [], "state_updates": {}},
            {"schema": 1, "generated_at": "not-a-date", "records": [], "state_updates": {}},
        ):
            self.write_prefetch(payload)
            self.assertIsNone(consume_prefetch(self.cache_dir, [ch_a], {}))
        (self.cache_dir / PREFETCH_FILE).unlink()
        self.assertIsNone(consume_prefetch(self.cache_dir, [ch_a], {}))

    def test_waits_for_running_prefetch_then_consumes_it(self):
        ch_a = self.channels[0]
        (self.cache_dir / PREFETCH_RUNNING_FILE).write_text(
            json.dumps({"pid": os.getpid(), "started_at": _fresh_stamp()}), encoding="utf-8"
        )
        sleeps = []
        payload = self.generated_result(
            records=[
                {
                    "identity": ch_a.identity,
                    "name": ch_a.name,
                    **DECODED,
                    "checked_at": _fresh_stamp(),
                }
            ],
            state_updates={ch_a.probe_key: {**DECODED, "checked_at": _fresh_stamp()}},
        )

        def fake_sleep(seconds):
            sleeps.append(seconds)
            self.write_prefetch(payload)

        with patch.object(playback_module.time, "sleep", side_effect=fake_sleep):
            result = consume_prefetch(self.cache_dir, [ch_a], {})
        self.assertIsNotNone(result)
        self.assertEqual(len(sleeps), 1)
        self.assertTrue(result[0]["prefetched"])

    def test_dead_prefetch_marker_falls_back_immediately_without_waiting(self):
        (self.cache_dir / PREFETCH_RUNNING_FILE).write_text(
            json.dumps({"pid": 999999999, "started_at": _fresh_stamp()}), encoding="utf-8"
        )
        with patch.object(
            playback_module.time, "sleep", side_effect=AssertionError("must not sleep")
        ):
            self.assertIsNone(consume_prefetch(self.cache_dir, [self.channels[0]], {}))


class BuilderPlaybackPhaseTests(PrefetchFixture):
    def test_prefetch_wins_and_inline_sampling_is_never_called(self):
        ch_a = self.channels[0]
        self.write_prefetch(
            self.generated_result(
                records=[
                    {
                        "identity": ch_a.identity,
                        "name": ch_a.name,
                        **DECODED,
                        "checked_at": _fresh_stamp(),
                    }
                ],
                state_updates={ch_a.probe_key: {**DECODED, "checked_at": _fresh_stamp()}},
            )
        )
        with patch(
            "iptv_builder.builder.sample_channels",
            side_effect=AssertionError("must not sample inline"),
        ):
            report, state = _playback_phase([ch_a], self.settings, {}, set(), {}, self.cache_dir)
        self.assertTrue(report["prefetched"])
        self.assertIn(ch_a.probe_key, state)

    def test_inline_fallback_when_prefetch_missing_or_playback_disabled(self):
        sentinel = ({"enabled": True, "sampled": 0}, {})
        with patch("iptv_builder.builder.sample_channels", return_value=sentinel) as inline:
            result = _playback_phase(self.channels, self.settings, {}, set(), {}, self.cache_dir)
        self.assertIs(result, sentinel)
        self.assertEqual(inline.call_count, 1)
        disabled = replace(self.settings, playback=replace(self.settings.playback, enabled=False))
        with patch("iptv_builder.builder.sample_channels", return_value=sentinel) as inline:
            result = _playback_phase(self.channels, disabled, {}, set(), {}, self.cache_dir)
        self.assertIs(result, sentinel)
        self.assertEqual(inline.call_count, 1)


class PrefetchCliTests(PrefetchFixture):
    def test_cli_writes_result_and_removes_marker(self):
        from tools import playback_prefetch

        (self.output_dir / "playlist.m3u").write_text(
            render_m3u(self.channels, []), encoding="utf-8"
        )
        with patch("iptv_builder.playback.sample", return_value=dict(DECODED)):
            code = playback_prefetch.main(
                ["--config", str(ROOT / "config.json"), "--output-dir", str(self.output_dir)]
            )
        self.assertEqual(code, 0)
        cache = self.output_dir / ".cache" / "iptv"
        stored = json.loads((cache / PREFETCH_FILE).read_text(encoding="utf-8"))
        self.assertEqual(stored["schema"], 1)
        self.assertEqual(stored["sampled"], len(self.channels))
        self.assertFalse((cache / PREFETCH_RUNNING_FILE).exists())

    def test_cli_swallows_sampling_failures_and_clears_marker(self):
        from tools import playback_prefetch

        (self.output_dir / "playlist.m3u").write_text(
            render_m3u(self.channels, []), encoding="utf-8"
        )
        with patch.object(playback_prefetch, "prefetch_samples", side_effect=OSError("boom")):
            code = playback_prefetch.main(
                ["--config", str(ROOT / "config.json"), "--output-dir", str(self.output_dir)]
            )
        self.assertEqual(code, 0)  # diagnostic helper never fails the workflow
        cache = self.output_dir / ".cache" / "iptv"
        self.assertFalse((cache / PREFETCH_FILE).exists())
        self.assertFalse((cache / PREFETCH_RUNNING_FILE).exists())


if __name__ == "__main__":
    unittest.main()
