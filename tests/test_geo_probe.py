"""Multi-runner geo probe: parse restricted entries and merge runner reports."""

import unittest

from iptv_builder.geo_probe import merge_results, parse_dead_links
from iptv_builder.reporting import _dead_text


class GeoProbeTests(unittest.TestCase):
    def test_parse_dead_links_keeps_restricted_entries_only(self):
        text = (
            "# Unavailable links (not necessarily dead)\n"
            "# count: 3\n"
            "\n"
            "Blocked Channel\n"
            "https://blocked.test/live.m3u8\n"
            "restricted: HTTP 403\n"
            "last_success: unknown\n"
            "\n"
            "Gone Channel\n"
            "https://gone.test/live.m3u8\n"
            "http_error: HTTP 404\n"
            "last_success: unknown\n"
            "\n"
            "Already Labeled\n"
            "https://labeled.test/live.m3u8\n"
            "geo_blocked: HTTP 403 (healthy from: macos-latest)\n"
            "last_success: unknown\n"
            "\n"
        )
        entries = parse_dead_links(text)
        self.assertEqual([entry["url"] for entry in entries], ["https://blocked.test/live.m3u8"])
        self.assertEqual(entries[0]["name"], "Blocked Channel")
        self.assertEqual(entries[0]["reason"], "HTTP 403")

    def test_merge_separates_geo_blocks_from_everywhere_blocks(self):
        ubuntu = {
            "runner": "ubuntu-latest",
            "results": {
                "https://a.test/x": {"status": "restricted", "reason": "HTTP 403"},
                "https://b.test/x": {"status": "restricted", "reason": "HTTP 403"},
            },
        }
        macos = {
            "runner": "macos-latest",
            "results": {
                "https://a.test/x": {"status": "healthy", "reason": "Valid HLS"},
                "https://b.test/x": {"status": "restricted", "reason": "HTTP 403"},
            },
        }
        report = merge_results([ubuntu, macos], generated_at="2026-12-21T00:00:00+00:00")
        self.assertEqual(report["summary"]["checked"], 2)
        self.assertEqual(report["summary"]["geo_blocked"], 1)
        self.assertEqual(report["summary"]["blocked_everywhere"], 1)
        entry = report["urls"]["https://a.test/x"]
        self.assertEqual(entry["healthy_from"], ["macos-latest"])
        self.assertEqual(entry["blocked_from"], ["ubuntu-latest"])
        self.assertNotIn("https://b.test/x", report["urls"])

    def test_dead_text_labels_only_urls_healthy_on_another_runner(self):
        failures = [
            {
                "name": "Geo",
                "url": "https://a.test/x",
                "status": "restricted",
                "reason": "HTTP 403",
                "last_success": None,
            },
            {
                "name": "Dead",
                "url": "https://b.test/x",
                "status": "restricted",
                "reason": "HTTP 403",
                "last_success": None,
            },
        ]
        geo = {"urls": {"https://a.test/x": {"healthy_from": ["macos-latest"]}}}
        text = _dead_text(failures, geo)
        self.assertIn("geo_blocked: HTTP 403 (healthy from: macos-latest)", text)
        self.assertIn("\nrestricted: HTTP 403\n", text)
        # Without a geo report the classic format is untouched.
        plain = _dead_text(failures)
        self.assertNotIn("geo_blocked", plain)
        self.assertIn("restricted: HTTP 403", plain)


if __name__ == "__main__":
    unittest.main()
