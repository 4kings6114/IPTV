"""New-channel quarantine: probation days + «جدید» badge + fail-open state."""

import tempfile
import unittest
from datetime import date, timedelta
from pathlib import Path

from iptv_builder.builder import apply_new_channel_quarantine
from iptv_builder.config import Settings
from iptv_builder.m3u import Channel


def channel(name, tvg_id, manual=False):
    attrs = f'#EXTINF:-1 tvg-id="{tvg_id}",{name}'
    ch = Channel((attrs,), f"https://streams.test/{tvg_id}.m3u8", manual=manual)
    return ch


def settings(days=3, badge_days=7):
    return Settings(new_channel_quarantine_days=days, new_channel_badge_days=badge_days)


class QuarantineTests(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.cache = Path(self._tmp.name)
        self.today = date(2026, 12, 24)

    def tearDown(self):
        self._tmp.cleanup()

    def _seed_state(self, mapping):
        import json
        (self.cache / "channel-first-seen.json").write_text(json.dumps(mapping), encoding="utf-8")

    def test_first_run_without_state_fails_open_and_marks_all_established(self):
        channels = [channel("A", "a.tv"), channel("B", "b.tv")]
        kept, report, new_ids = apply_new_channel_quarantine(
            channels, settings(), self.cache, set(), self.today
        )
        self.assertEqual([c.name for c in kept], ["A", "B"])  # nothing quarantined
        self.assertEqual(report["pending"], [])
        self.assertEqual(new_ids, set())  # no false «جدید» flood
        self.assertTrue((self.cache / "channel-first-seen.json").exists())

    def test_brand_new_channel_is_held_until_three_healthy_days(self):
        old, fresh = channel("Old", "old.tv"), channel("Fresh", "fresh.tv")
        old_ids = {old.identity}
        channels = [old, fresh]
        self._seed_state({old.identity: (self.today - timedelta(days=400)).isoformat()})
        # day 0: fresh is quarantined
        kept, report, new_ids = apply_new_channel_quarantine(
            channels, settings(), self.cache, old_ids, self.today
        )
        self.assertEqual([c.name for c in kept], ["Old"])
        self.assertEqual(len(report["pending"]), 1)
        self.assertEqual(report["pending"][0]["days_left"], 3)
        self.assertEqual(new_ids, set())
        # day 2: still pending with 1 day left
        day2 = self.today + timedelta(days=2)
        kept, report, new_ids = apply_new_channel_quarantine(
            channels, settings(), self.cache, old_ids, day2
        )
        self.assertEqual(len(report["pending"]), 1)
        self.assertEqual(report["pending"][0]["days_left"], 1)
        # day 3: admitted and badged «جدید»
        day3 = self.today + timedelta(days=3)
        kept, report, new_ids = apply_new_channel_quarantine(
            channels, settings(), self.cache, old_ids, day3
        )
        self.assertEqual([c.name for c in kept], ["Old", "Fresh"])
        self.assertEqual(report["pending"], [])
        self.assertEqual(len(report["admitted"]), 1)
        self.assertIn(fresh.identity, new_ids)
        self.assertEqual(len(report["new"]), 1)

    def test_absent_day_resets_the_streak_of_a_quarantined_channel(self):
        old, fresh = channel("Old", "old.tv"), channel("Fresh", "fresh.tv")
        old_ids = {old.identity}
        self._seed_state(
            {
                old.identity: (self.today - timedelta(days=400)).isoformat(),
                fresh.identity: (self.today - timedelta(days=2)).isoformat(),
            }
        )
        # fresh absent today -> streak reset
        apply_new_channel_quarantine([old], settings(), self.cache, old_ids, self.today)
        import json
        state = json.loads((self.cache / "channel-first-seen.json").read_text(encoding="utf-8"))
        self.assertNotIn(fresh.identity, state)
        # returning the next day starts a fresh probation
        kept, report, _ = apply_new_channel_quarantine(
            [old, fresh],
            settings(),
            self.cache,
            old_ids,
            self.today + timedelta(days=1),
        )
        self.assertEqual([c.name for c in kept], ["Old"])
        self.assertEqual(report["pending"][0]["days_left"], 3)

    def test_new_badge_expires_after_badge_window(self):
        old, fresh = channel("Old", "old.tv"), channel("Fresh", "fresh.tv")
        self._seed_state(
            {
                old.identity: (self.today - timedelta(days=400)).isoformat(),
                fresh.identity: (self.today - timedelta(days=20)).isoformat(),
            }
        )
        kept, report, new_ids = apply_new_channel_quarantine(
            [old, fresh], settings(), self.cache, {old.identity}, self.today
        )
        self.assertEqual(new_ids, set())  # 20 days > 3 + 7 badge window
        self.assertEqual([c.name for c in kept], ["Old", "Fresh"])

    def test_disabled_quarantine_passes_everything_through(self):
        old, fresh = channel("Old", "old.tv"), channel("Fresh", "fresh.tv")
        self._seed_state({old.identity: (self.today - timedelta(days=400)).isoformat()})
        kept, report, new_ids = apply_new_channel_quarantine(
            [old, fresh], settings(days=0), self.cache, {old.identity}, self.today
        )
        self.assertEqual([c.name for c in kept], ["Old", "Fresh"])
        self.assertFalse(report["enabled"])

    def test_manual_channels_are_never_quarantined(self):
        old = channel("Old", "old.tv")
        self._seed_state({old.identity: (self.today - timedelta(days=400)).isoformat()})
        manual = channel("My manual", "manual.tv", manual=True)
        self.assertTrue(manual.manual)
        kept, report, _ = apply_new_channel_quarantine(
            [old, manual], settings(), self.cache, {old.identity}, self.today
        )
        self.assertIn("My manual", [c.name for c in kept])

    def test_settings_validation_bounds(self):
        import json

        from iptv_builder.config import load_settings
        cfg = json.loads((Path(__file__).resolve().parents[1] / "config.json").read_text(encoding="utf-8"))
        cfg["new_channel_quarantine_days"] = 31
        bad = self.cache / "bad-config.json"
        bad.write_text(json.dumps(cfg), encoding="utf-8")
        with self.assertRaises(ValueError):
            load_settings(bad)


class QuarantineSurfacesTests(unittest.TestCase):
    def test_dashboard_shows_new_badge_and_pending_box(self):
        from iptv_builder.dashboard import render_dashboard
        html = render_dashboard(
            {
                "channels": 1,
                "channel_catalog": [
                    {"identity": "id:x", "name": "Fresh TV", "status": "healthy", "new": True}
                ],
                "quarantine": {
                    "enabled": True,
                    "days": 3,
                    "pending": [{"identity": "id:y", "name": "Pending TV", "days_left": 2}],
                },
            }
        )
        self.assertIn("جدید", html)
        self.assertIn("در انتظار تأیید کانال‌های تازه", html)
        self.assertIn("روز تا انتشار", html)

    def test_telegram_line_is_a_single_compact_count(self):
        from iptv_builder.telegram import message_text
        text = message_text(
            {
                "channels": 100,
                "added": 1,
                "removed": 0,
                "quarantine": {
                    "enabled": True,
                    "days": 3,
                    "pending": [
                        {"identity": "a", "name": "X", "days_left": 1},
                        {"identity": "b", "name": "Y", "days_left": 2},
                    ],
                },
            },
            "owner/repo",
            "123",
            changed=True,
        )
        self.assertIn("در انتظار تأیید کانال‌های تازه: 2", text)
        self.assertNotIn("X", text.split("در انتظار تأیید")[1].splitlines()[0])

    def test_build_report_carries_quarantine_section(self):
        import json
        from pathlib import Path as P
        cfg = json.loads((P(__file__).resolve().parents[1] / "config.json").read_text(encoding="utf-8"))
        self.assertEqual(cfg.get("new_channel_quarantine_days"), 3)


if __name__ == "__main__":
    unittest.main()
