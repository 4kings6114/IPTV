"""Offline coverage for immediate watched-channel drop/repair alerts."""

import unittest

from iptv_builder.alerts import alert_plan
from local_bot.iptv_bot.views import alerts_view, compact_report
from tests.test_local_bot import published as published_report


class AlertPlanWatchedTests(unittest.TestCase):
    def test_watched_removed_alerts_immediately_without_threshold(self):
        report = {
            "channels": 100,
            "removed": 1,
            "watched_removed": [{"identity": "id:important.us", "name": "Important"}],
        }
        notify, state = alert_plan(report, {})
        kinds = [event["kind"] for event in notify]
        self.assertIn("watched_removed", kinds)
        titles = " ".join(event["title"] for event in notify)
        self.assertIn("Important", titles)

    def test_watched_removed_is_deduplicated_until_recovery(self):
        report = {
            "channels": 100,
            "removed": 1,
            "watched_removed": [{"identity": "id:important.us", "name": "Important"}],
            "fresh_healthy_watched": [],
        }
        first, state = alert_plan(report, {})
        self.assertEqual(len(first), 1)
        second, state2 = alert_plan(report, state)
        self.assertEqual(second, [])
        # The incident stays active across a failed build...
        failed_report = {"status": "blocked", "fresh_healthy_watched": []}
        _, state3 = alert_plan(failed_report, state2, failed=True)
        active_kinds = {item["kind"] for item in state3["active"].values()}
        self.assertIn("watched_removed", active_kinds)
        # ...and clears once the channel is healthy again.
        recovered = {
            "channels": 101,
            "fresh_healthy_watched": ["id:important.us"],
            "watched_removed": [],
        }
        _, state4 = alert_plan(recovered, state3)
        active_kinds = {item["kind"] for item in state4["active"].values()}
        self.assertNotIn("watched_removed", active_kinds)

    def test_watched_repair_failure_generates_incident(self):
        report = {
            "channels": 100,
            "watched_repair": {
                "enabled": True,
                "repaired_count": 0,
                "still_missing": [{"identity": "id:bbcpersian.uk", "name": "BBC Persian"}],
            },
            "fresh_healthy_watched": [],
        }
        notify, _ = alert_plan(report, {})
        kinds = [event["kind"] for event in notify]
        self.assertIn("watched_repair_failed", kinds)
        titles = " ".join(event["title"] for event in notify)
        self.assertIn("BBC Persian", titles)

    def test_healthy_report_creates_no_watched_incidents(self):
        report = {"channels": 100, "fresh_healthy_watched": ["id:important.us"]}
        notify, state = alert_plan(report, {})
        self.assertEqual(notify, [])
        self.assertEqual(state["active"], {})


class BotAlertsViewTests(unittest.TestCase):
    def test_compact_report_passes_watched_removed_and_repair(self):
        data = published_report()
        data["watched_removed"] = [{"identity": "id:important.us", "name": "Important"}]
        data["watched_repair"] = {
            "enabled": True,
            "repaired_count": 1,
            "still_missing": [{"identity": "id:gone.us", "name": "Gone"}],
        }
        compact = compact_report(data)
        self.assertEqual(compact["watched_removed"][0]["identity"], "id:important.us")
        self.assertEqual(compact["watched_repair"]["repaired_count"], 1)
        self.assertEqual(compact["watched_repair"]["still_missing"][0]["name"], "Gone")

    def test_alerts_view_shows_removed_and_repair_sections(self):
        report = {
            "watched_failures": [],
            "watched_removed": [{"identity": "id:important.us", "name": "Important"}],
            "watched_repair": {
                "enabled": True,
                "still_missing": [{"identity": "id:gone.us", "name": "Gone"}],
            },
        }
        text = alerts_view(report)
        self.assertIn("Important", text)
        self.assertIn("Gone", text)
        self.assertNotIn("سالم هستند", text)

    def test_alerts_view_all_clear_message_unchanged(self):
        text = alerts_view({"watched_failures": []})
        self.assertIn("سالم هستند", text)
