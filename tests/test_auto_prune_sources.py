"""Auto-prune of persistently weak sources: streak guard, caps, re-probe."""

import tempfile
import unittest
from datetime import date, timedelta
from pathlib import Path

from iptv_builder.builder import (
    apply_source_prune,
    load_source_prune_state,
    prune_skip_urls,
)
from iptv_builder.config import Settings

TODAY = date(2026, 12, 24)


def settings(**kw):
    base = dict(
        auto_prune_sources=True,
        source_prune_days=3,
        source_prune_max_per_run=2,
        source_reprobe_days=7,
    )
    base.update(kw)
    return Settings(**base)


def score_row(url, rec="prune-candidate", unique=0, label=None):
    return {
        "url": url,
        "label": label or url,
        "recommendation": rec,
        "unique_healthy": unique,
    }


class AutoPruneTests(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.cache = Path(self._tmp.name)

    def tearDown(self):
        self._tmp.cleanup()

    def test_weak_source_needs_consecutive_days_before_pruning(self):
        st = settings()
        state = load_source_prune_state(self.cache)
        row = score_row("https://weak.test/list.m3u8", label="weak")
        # day 1 and 2: candidate, not pruned
        for day in (0, 1):
            report = apply_source_prune(
                [row], state, st, frozenset(), [], TODAY + timedelta(days=day)
            )
            self.assertEqual(report["pruned"], [])
            self.assertEqual(report["candidates"][0]["days"], day + 1)
        # day 3: pruned
        report = apply_source_prune([row], state, st, frozenset(), [], TODAY + timedelta(days=2))
        self.assertEqual(len(report["pruned"]), 1)
        self.assertIn("https://weak.test/list.m3u8", state["pruned"])

    def test_gap_day_resets_the_streak(self):
        st = settings()
        state = load_source_prune_state(self.cache)
        weak = score_row("https://weak.test/a.m3u")
        keep = score_row("https://ok.test/a.m3u", rec="keep", unique=5)
        apply_source_prune([weak, keep], state, st, frozenset(), [], TODAY)
        apply_source_prune([weak, keep], state, st, frozenset(), [], TODAY + timedelta(days=1))
        # weak missing from scoring for a day (e.g. re-fetched fine) -> reset
        apply_source_prune([keep], state, st, frozenset(), [], TODAY + timedelta(days=2))
        self.assertNotIn("https://weak.test/a.m3u", state["streaks"])
        report = apply_source_prune(
            [weak, keep], state, st, frozenset(), [], TODAY + timedelta(days=3)
        )
        self.assertEqual(report["candidates"][0]["days"], 1)

    def test_unique_healthy_source_is_never_pruned(self):
        st = settings()
        state = load_source_prune_state(self.cache)
        sole = score_row("https://sole.test/a.m3u", rec="prune-candidate", unique=2)
        for day in range(5):
            report = apply_source_prune([sole], state, st, frozenset(), [], TODAY + timedelta(days=day))
        self.assertEqual(report["pruned"], [])
        self.assertNotIn("https://sole.test/a.m3u", state["pruned"])

    def test_prune_cap_per_run_and_reprobe_after_window(self):
        st = settings(source_prune_max_per_run=1)
        state = load_source_prune_state(self.cache)
        rows = [score_row(f"https://w{i}.test/a.m3u") for i in range(3)]
        for day in range(2):
            apply_source_prune(rows, state, st, frozenset(), [], TODAY + timedelta(days=day))
        report = apply_source_prune(rows, state, st, frozenset(), [], TODAY + timedelta(days=2))
        self.assertEqual(len(report["pruned"]), 1)  # cap = 1 this run
        self.assertEqual(len(report["candidates"]), 2)  # the rest stay candidates
        # skip logic: pruned URL is skipped until reprobe day
        skipped, restored = prune_skip_urls(state, st, TODAY + timedelta(days=3))
        self.assertEqual(len(skipped), 1)
        self.assertEqual(restored, [])
        # after reprobe window the source is restored for probing
        skipped, restored = prune_skip_urls(state, st, TODAY + timedelta(days=10))
        self.assertEqual(skipped, frozenset())
        self.assertEqual(len(restored), 1)

    def test_disabled_is_noop_and_state_stays_untouched(self):
        st = settings(auto_prune_sources=False)
        state = load_source_prune_state(self.cache)
        report = apply_source_prune([score_row("https://w.test/a.m3u")], state, st, frozenset(), [], TODAY)
        self.assertFalse(report["enabled"])
        self.assertEqual(state, {"streaks": {}, "pruned": {}})
        skipped, restored = prune_skip_urls(state, st, TODAY)
        self.assertEqual((skipped, restored), (frozenset(), []))

    def test_settings_validation(self):
        import json

        from iptv_builder.config import load_settings
        cfg = json.loads((Path(__file__).resolve().parents[1] / "config.json").read_text(encoding="utf-8"))
        cfg["source_prune_max_per_run"] = 99
        bad = self.cache / "bad.json"
        bad.write_text(json.dumps(cfg), encoding="utf-8")
        with self.assertRaises(ValueError):
            load_settings(bad)

    def test_telegram_and_dashboard_surfaces(self):
        from iptv_builder.dashboard import render_dashboard
        from iptv_builder.telegram import message_text
        report = {
            "channels": 10,
            "added": 0,
            "removed": 0,
            "source_prune": {
                "enabled": True,
                "pruned": [{"url": "u", "label": "weak.example", "days": 5}],
                "candidates": [],
                "skipped": [{"url": "u2", "label": "skipped.example"}],
                "restored": [],
            },
        }
        text = message_text(report, "o/r", "1", changed=True)
        self.assertIn("حذف خودکار منابع ضعیف: 1", text)
        html = render_dashboard(dict(report, channel_catalog=[]))
        self.assertIn("حذف خودکار منابع ضعیف", html)
        self.assertIn("منابع حذف‌شده تا بازآزمایی", html)


if __name__ == "__main__":
    unittest.main()
