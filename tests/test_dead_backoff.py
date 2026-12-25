"""Graduated dead-link backoff (weekly -> monthly by age) + smart priority queue."""

import unittest
from dataclasses import replace
from datetime import datetime, timedelta, timezone
from unittest.mock import patch

from iptv_builder.builder import dead_backoff_summary, update_history
from iptv_builder.health import _cached_dead_result, check_candidates
from tests.helpers import channel, settings

NOW = datetime(2026, 12, 24, 12, 0, tzinfo=timezone.utc)


def hc_settings(**kw):
    base = settings()
    hc = replace(
        base.health_cache,
        hours=6,
        dead_hours=72,
        dead_max_hours=168,
        dead_after_failures=5,
        restricted_hours=12,
        dead_weekly_days=7,
        dead_weekly_hours=168,
        dead_monthly_days=30,
        dead_monthly_hours=720,
    )
    hc = replace(hc, **kw) if kw else hc
    return replace(base, health_cache=hc)


def dead_entry(days_dead, failures=40):
    checked = (NOW - timedelta(hours=100)).isoformat()
    return {
        "status": "network_error",
        "reason": "HTTP 404",
        "checked_at": checked,
        "consecutive_failures": failures,
        "consecutive_successes": 0,
        "dead_since": (NOW - timedelta(days=days_dead)).isoformat(),
    }


class GraduatedBackoffTests(unittest.TestCase):
    def test_long_dead_link_backs_off_to_monthly(self):
        st = hc_settings()
        old = dead_entry(days_dead=45)  # dead 45 days, last checked 100h ago
        result = _cached_dead_result(old, st, NOW)
        # without the ladder the 168h cap would expire after 168h; the ladder
        # extends it to 720h, so 100h old is still cached
        self.assertIsNotNone(result)
        self.assertTrue(result.cached)
        # 400h (> weekly cap, < monthly cap) still cached for a 45-day-dead link
        old["checked_at"] = (NOW - timedelta(hours=400)).isoformat()
        self.assertIsNotNone(_cached_dead_result(old, st, NOW))
        # 800h (> 720h) finally re-probes
        old["checked_at"] = (NOW - timedelta(hours=800)).isoformat()
        self.assertIsNone(_cached_dead_result(old, st, NOW))

    def test_week_old_dead_link_gets_weekly_floor_not_monthly(self):
        st = hc_settings()
        old = dead_entry(days_dead=10)  # dead 10 days -> weekly floor (168h)
        old["checked_at"] = (NOW - timedelta(hours=100)).isoformat()
        self.assertIsNotNone(_cached_dead_result(old, st, NOW))
        old["checked_at"] = (NOW - timedelta(hours=200)).isoformat()
        self.assertIsNone(_cached_dead_result(old, st, NOW))  # > 168h -> probe

    def test_recently_dead_link_keeps_failure_backoff(self):
        st = hc_settings()
        old = dead_entry(days_dead=2, failures=5)  # 72h backoff, no ladder yet
        old["checked_at"] = (NOW - timedelta(hours=50)).isoformat()
        self.assertIsNotNone(_cached_dead_result(old, st, NOW))
        old["checked_at"] = (NOW - timedelta(hours=80)).isoformat()
        self.assertIsNone(_cached_dead_result(old, st, NOW))

    def test_missing_dead_since_falls_back_to_previous_behaviour(self):
        st = hc_settings()
        old = dead_entry(days_dead=45)
        del old["dead_since"]
        old["checked_at"] = (NOW - timedelta(hours=200)).isoformat()
        self.assertIsNone(_cached_dead_result(old, st, NOW))  # old 168h cap behaviour


class DeadSinceTrackingTests(unittest.TestCase):
    def test_dead_since_is_set_on_first_failure_and_kept_after(self):
        from iptv_builder.health import ProbeResult
        ch = channel(name="X", tvg_id="x.ir")
        key = ch.probe_key
        first = NOW.isoformat()
        history = update_history({key: ProbeResult("network_error", "boom")}, {}, first)
        self.assertEqual(history[key]["dead_since"], first)
        # second failure a day later keeps the original dead_since
        later = (NOW + timedelta(days=1)).isoformat()
        history2 = update_history({key: ProbeResult("network_error", "boom")}, history, later)
        self.assertEqual(history2[key]["dead_since"], first)
        # success clears it
        history3 = update_history({key: ProbeResult("healthy", "ok")}, history2, later)
        self.assertNotIn("dead_since", history3[key])

    def test_backoff_summary_counts_weekly_and_monthly(self):
        st = hc_settings()
        history = {
            "a": dead_entry(days_dead=45),
            "b": dead_entry(days_dead=10),
            "c": dead_entry(days_dead=2),
            "d": {"status": "healthy"},
            "e": {"status": "network_error", "reason": "x", "checked_at": NOW.isoformat()},
        }
        summary = dead_backoff_summary(history, st, NOW)
        self.assertEqual(summary, {"weekly": 1, "monthly": 1})


class SmartQueueTests(unittest.TestCase):
    def test_priority_channels_skip_dead_backoff_and_probe_first(self):
        st = hc_settings()
        fav = channel(name="Fav", tvg_id="fav.ir", url="https://fav.test/1.m3u8")
        other = channel(name="Other", tvg_id="other.ir", url="https://other.test/1.m3u8")
        previous = {
            fav.probe_key: dead_entry(days_dead=45),
            other.probe_key: dead_entry(days_dead=45),
        }
        probed = []

        def fake_probe(ch, _settings, _limiter):
            probed.append(ch.identity)
            from iptv_builder.health import ProbeResult
            return ProbeResult("network_error", "still dead")

        with patch("iptv_builder.health.probe", side_effect=fake_probe):
            results = check_candidates(
                [other, fav], st, previous, priority_ids={fav.identity}
            )
        # watched fav is re-probed despite the 45-day dead backoff...
        self.assertIn(fav.identity, probed)
        # ...and it is scheduled first in the queue
        self.assertEqual(probed[0], fav.identity)
        # the non-priority channel stayed in the monthly backoff (cached result)
        self.assertNotIn(other.identity, probed)
        self.assertTrue(results[other.probe_key].cached)

    def test_without_priority_behaviour_is_unchanged(self):
        st = hc_settings()
        other = channel(name="Other", tvg_id="other.ir", url="https://other.test/1.m3u8")
        previous = {other.probe_key: dead_entry(days_dead=45)}
        with patch("iptv_builder.health.probe") as fake:
            results = check_candidates([other], st, previous)
        fake.assert_not_called()
        self.assertTrue(results[other.probe_key].cached)

    def test_settings_validation_ladder_bounds(self):
        import json
        import tempfile
        from pathlib import Path

        from iptv_builder.config import load_settings
        cfg = json.loads((Path(__file__).resolve().parents[1] / "config.json").read_text(encoding="utf-8"))
        cfg["health_cache"]["dead_weekly_days"] = 40  # > monthly_days=30
        with tempfile.TemporaryDirectory() as tmp:
            bad = Path(tmp) / "bad.json"
            bad.write_text(json.dumps(cfg), encoding="utf-8")
            with self.assertRaises(ValueError):
                load_settings(bad)


if __name__ == "__main__":
    unittest.main()
