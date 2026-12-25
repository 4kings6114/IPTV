"""Watch guard: nightly decode budget for favourites + dead-streak warnings."""

import json
import tempfile
import unittest
from dataclasses import replace
from datetime import date, timedelta
from pathlib import Path

from iptv_builder.playback import (
    WATCH_GUARD_FILE,
    read_watch_guard_report,
    sample_channels,
    update_watch_guard,
)
from tests.helpers import channel, settings

TODAY = date(2026, 12, 24)


def _settings(**pb):
    base = replace(settings().playback, enabled=True)
    base = replace(base, **pb) if pb else base
    return replace(settings(), playback=base)


class WatchBudgetTests(unittest.TestCase):
    def test_watched_channels_get_a_dedicated_decode_budget(self):
        # 5 watched + 20 others; max_channels=4 but watch_max_channels=10:
        # every watched channel must be selected regardless of the small base budget.
        watched_channels = [
            channel(name=f"Fav {i}", tvg_id=f"fav{i}.ir", url=f"https://streams.test/fav{i}.m3u8")
            for i in range(5)
        ]
        other_channels = [
            channel(name=f"Other {i}", tvg_id=f"other{i}.ir", url=f"https://streams.test/other{i}.m3u8")
            for i in range(20)
        ]
        all_channels = other_channels + watched_channels
        watched_ids = {ch.identity for ch in watched_channels}
        # avoid real ffmpeg: patch sample
        from unittest.mock import patch
        st = _settings(max_channels=4, watch_max_channels=10)
        with patch("iptv_builder.playback.sample", return_value={"status": "decoded"}) as sampled:
            sample_channels(all_channels, st, {}, priority_ids=watched_ids)
        picked = {call.args[0].identity for call in sampled.call_args_list}
        self.assertEqual(watched_ids, picked & watched_ids)
        self.assertLessEqual(sampled.call_count, 10)


class WatchGuardStreakTests(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.cache = Path(self._tmp.name)

    def tearDown(self):
        self._tmp.cleanup()

    def _guard(self):
        return json.loads((self.cache / WATCH_GUARD_FILE).read_text(encoding="utf-8"))

    def test_three_dead_days_produce_a_warning_with_alternative_host(self):
        fav = channel(name="IRIB1", tvg_id="irib1.ir")
        backup = channel(name="IRIB1 alt", tvg_id="irib1.ir", url="https://mirror.example/irib1.m3u8")
        watched = {fav.identity}
        backup_by_id = {fav.identity: backup}
        channels = [fav]
        state = {}  # no decoded sample -> dead
        for day in range(3):
            result = update_watch_guard(
                watched, channels, state, backup_by_id, self.cache, TODAY + timedelta(days=day)
            )
        self.assertEqual(len(result["dead"]), 1)
        self.assertEqual(result["dead"][0]["days"], 3)
        self.assertEqual(result["dead"][0]["alternative_host"], "mirror.example")

    def test_decoded_sample_resets_the_streak(self):
        fav = channel(name="IRIB1", tvg_id="irib1.ir")
        watched = {fav.identity}
        for day in range(3):
            update_watch_guard(watched, [fav], {}, {}, self.cache, TODAY + timedelta(days=day))
        # healthy decode on day 4 -> row removed, warning clears
        state = {fav.probe_key: {"status": "decoded"}}
        result = update_watch_guard(watched, [fav], state, {}, self.cache, TODAY + timedelta(days=3))
        self.assertEqual(result["dead"], [])
        self.assertNotIn(fav.identity, self._guard()["channels"])

    def test_absent_from_playlist_counts_as_dead(self):
        gone = channel(name="Gone TV", tvg_id="gone.ir")
        watched = {gone.identity}
        # day 1: still published but never decodes; days 2-3: absent from playlist
        result = update_watch_guard(watched, [gone], {}, {}, self.cache, TODAY)
        self.assertEqual(result["dead"], [])  # only one dead day so far
        for day in (1, 2):
            result = update_watch_guard(watched, [], {}, {}, self.cache, TODAY + timedelta(days=day))
        self.assertEqual(len(result["dead"]), 1)
        self.assertEqual(result["dead"][0]["name"], "Gone TV")  # remembered from day 1
        self.assertEqual(result["dead"][0]["alternative_host"], "")

    def test_missing_days_reset_consecutiveness(self):
        fav = channel(name="IRIB1", tvg_id="irib1.ir")
        watched = {fav.identity}
        update_watch_guard(watched, [fav], {}, {}, self.cache, TODAY)
        update_watch_guard(watched, [fav], {}, {}, self.cache, TODAY + timedelta(days=1))
        # a 5-day gap breaks the streak counter
        result = update_watch_guard(watched, [fav], {}, {}, self.cache, TODAY + timedelta(days=7))
        self.assertEqual(result["dead"], [])
        self.assertEqual(self._guard()["channels"][fav.identity]["days"], 1)

    def test_read_report_is_fail_open(self):
        empty = Path(self._tmp.name) / "nowhere"
        self.assertEqual(read_watch_guard_report(empty), {"enabled": False, "dead": []})
        fav = channel(name="IRIB1", tvg_id="irib1.ir")
        for day in range(3):
            update_watch_guard({fav.identity}, [fav], {}, {}, self.cache, TODAY + timedelta(days=day))
        report = read_watch_guard_report(self.cache)
        self.assertTrue(report["enabled"])
        self.assertEqual(len(report["dead"]), 1)


class WatchGuardSurfaceTests(unittest.TestCase):
    def test_telegram_lines_are_compact_and_capped(self):
        from iptv_builder.telegram import message_text
        dead = [
            {"identity": f"id:{i}", "name": f"شبکه {i}", "days": 3 + i, "alternative_host": f"alt{i}.example"}
            for i in range(5)
        ]
        text = message_text(
            {"channels": 10, "added": 0, "removed": 0, "watch_guard": {"enabled": True, "dead": dead}},
            "o/r",
            "1",
            changed=True,
        )
        self.assertIn("شبکه 0 — 3 روز است قطع است؛ آینهٔ سالم: alt0.example", text)
        self.assertIn("شبکه 1 — 4 روز است قطع است؛ آینهٔ سالم: alt1.example", text)
        self.assertIn("و 2 محبوب دیگر", text)
        # only three per-channel lines, never a wall of names
        self.assertNotIn("شبکه 4", text)

    def test_dashboard_shows_watch_guard_section(self):
        from iptv_builder.dashboard import render_dashboard
        html = render_dashboard(
            {
                "channels": 1,
                "channel_catalog": [],
                "watch_guard": {
                    "enabled": True,
                    "dead": [{"identity": "x", "name": "IRIB1", "days": 4, "alternative_host": "alt.example"}],
                },
            }
        )
        self.assertIn("نگهبان محبوب‌ها", html)
        self.assertIn("آینهٔ سالم", html)

    def test_main_config_enables_nightly_decode_with_watch_budget(self):
        cfg = json.loads((Path(__file__).resolve().parents[1] / "config.json").read_text(encoding="utf-8"))
        self.assertTrue(cfg["playback"]["enabled"])
        self.assertEqual(cfg["playback"]["watch_max_channels"], 10)


if __name__ == "__main__":
    unittest.main()
