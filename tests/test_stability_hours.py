"""Per-channel stability page: uptime% + best-hour data + hour-aware mirror choice."""

import unittest
from datetime import datetime, timedelta, timezone

from iptv_builder.reliability import (
    best_hours,
    hourly_observation,
    hourly_rank,
    hourly_sort_key,
)

NOW = datetime(2026, 12, 24, 14, 0, tzinfo=timezone.utc)


def iso(dt):
    return dt.isoformat()


class HourlyObservationTests(unittest.TestCase):
    def test_counts_observations_per_utc_hour(self):
        old = {}
        for offset, healthy in ((0, True), (0, True), (0, False)):
            old = dict(old, **{
                "checked_at": iso(NOW - timedelta(hours=1)) if old else "",
                "hourly": hourly_observation(old, iso(NOW), healthy)[0],
                "hourly_at": hourly_observation(old, iso(NOW), healthy)[1],
            })
        buckets, stamp = hourly_observation(old, iso(NOW), True)
        self.assertEqual(buckets, {"14": [3, 1]})
        self.assertEqual(stamp, "2026-12-24")

    def test_replay_does_not_add_or_refresh(self):
        old = {
            "checked_at": iso(NOW),
            "hourly": {"14": [1, 0]},
            "hourly_at": "2026-12-24",
        }
        buckets, stamp = hourly_observation(old, iso(NOW), True)  # same timestamp = replay
        self.assertEqual(buckets, {"14": [1, 0]})
        self.assertEqual(stamp, "2026-12-24")

    def test_stale_buckets_are_dropped_after_window(self):
        old = {
            "checked_at": iso(NOW - timedelta(days=40)),
            "hourly": {"9": [5, 0]},
            "hourly_at": (NOW - timedelta(days=40)).date().isoformat(),
        }
        buckets, stamp = hourly_observation(old, iso(NOW), True)
        self.assertEqual(buckets, {"14": [1, 0]})  # old data gone, fresh start
        self.assertEqual(stamp, "2026-12-24")

    def test_invalid_buckets_are_ignored(self):
        old = {"checked_at": "", "hourly": {"99": [1, 1], "x": [1, 1], "5": ["a", "b"]}, "hourly_at": "2026-12-23"}
        buckets, _stamp = hourly_observation(old, iso(NOW), True)
        self.assertEqual(buckets, {"14": [1, 0]})


class BestHoursTests(unittest.TestCase):
    def test_best_and_worst_hours_need_two_observations(self):
        record = {"hourly": {"14": [3, 0], "3": [0, 2], "9": [1, 0]}}
        result = best_hours(record)
        self.assertEqual(result["best"], {"hour": 14, "percent": 100, "observations": 3})
        self.assertEqual(result["worst"], {"hour": 3, "percent": 0, "observations": 2})

    def test_empty_or_missing_record_yields_none(self):
        self.assertEqual(best_hours({}), {"best": None, "worst": None})
        self.assertEqual(best_hours({"hourly": {}}), {"best": None, "worst": None})


class HourlyRankTests(unittest.TestCase):
    def test_rank_requires_two_observations(self):
        record = {"hourly": {"14": [1, 0]}}
        self.assertIsNone(hourly_rank(record, 14))
        record = {"hourly": {"14": [3, 1]}}
        self.assertEqual(hourly_rank(record, 14), 75)
        self.assertIsNone(hourly_rank(record, 5))

    def test_sort_key_prefers_proven_hour_and_unknown_last(self):
        proven = {"hourly": {"14": [9, 1]}}
        bad = {"hourly": {"14": [1, 9]}}
        unknown = {}
        rows = sorted(
            [(hourly_sort_key(r, 14), name) for name, r in (("u", unknown), ("b", bad), ("p", proven))],
            key=lambda item: item[0],
        )
        self.assertEqual([name for _, name in rows], ["p", "b", "u"])


class CatalogAndSelectionTests(unittest.TestCase):
    def test_catalog_row_carries_best_hours_and_uptime(self):
        from iptv_builder.health import ProbeResult
        from iptv_builder.m3u import Channel
        from iptv_builder.reporting import _catalog
        ch = Channel(('#EXTINF:-1 tvg-id="x.ir",X',), "https://s.test/x.m3u8")
        history = {
            ch.probe_key: {
                "status": "healthy",
                "checked_at": iso(NOW),
                "daily": [{"date": NOW.date().isoformat(), "ok": 2, "failed": 0}],
                "hourly": {"14": [3, 0]},
                "hourly_at": NOW.date().isoformat(),
            }
        }
        rows = _catalog([ch], {ch.probe_key: ProbeResult("healthy", "ok")}, {}, iso(NOW), history)
        self.assertEqual(rows[0]["best_hours"]["best"]["hour"], 14)
        self.assertEqual(rows[0]["uptime"]["percent"], 100)

    def test_mirror_proven_healthy_at_this_hour_wins_selection(self):
        from iptv_builder.health import ProbeResult
        from iptv_builder.selection import select_channels
        from tests.helpers import channel
        from tests.helpers import settings as base_settings
        now = datetime(2026, 12, 24, 14, 0, tzinfo=timezone.utc)
        good_now = channel(name="Ch (1080p)", tvg_id="ch.ir", url="https://good.test/a.m3u8")
        bad_now = channel(name="Ch (1080p)", tvg_id="ch.ir", url="https://bad.test/b.m3u8")
        results = {
            good_now.probe_key: ProbeResult("healthy", "ok"),
            bad_now.probe_key: ProbeResult("healthy", "ok"),
        }
        day = now.date().isoformat()
        history = {
            # same stability on both; only the CURRENT hour differs
            good_now.probe_key: {"status": "healthy", "checked_at": iso(now),
                                 "daily": [{"date": day, "ok": 3, "failed": 0}],
                                 "hourly": {"14": [9, 1]}, "hourly_at": day},
            bad_now.probe_key: {"status": "healthy", "checked_at": iso(now),
                                "daily": [{"date": day, "ok": 3, "failed": 0}],
                                "hourly": {"14": [1, 9]}, "hourly_at": day},
        }
        selected = select_channels([bad_now, good_now], results, history, [], base_settings(), now_hour=14)
        # the primary (first selected) is the mirror proven healthy at 14:00 UTC
        self.assertEqual(selected.channels[0].url, "https://good.test/a.m3u8")

    def test_dashboard_shows_uptime_and_best_hour_in_details(self):
        from iptv_builder.dashboard import render_dashboard
        html = render_dashboard(
            {
                "channels": 1,
                "channel_catalog": [
                    {
                        "identity": "x",
                        "name": "X",
                        "status": "healthy",
                        "reliability": {"score": 90, "observed_days": 10, "window_days": 30},
                        "uptime": {"percent": 93, "observed_days": 10, "observations": 12, "window_days": 30},
                        "best_hours": {"best": {"hour": 14, "percent": 100, "observations": 4}, "worst": None},
                    }
                ],
            }
        )
        self.assertIn("آپ‌تایم", html)
        self.assertIn("بهترین ساعت پخش", html)
        self.assertIn("هنوز دادهٔ ساعتی کافی نیست", html)  # fallback string present


if __name__ == "__main__":
    unittest.main()
