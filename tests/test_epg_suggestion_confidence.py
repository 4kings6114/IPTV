"""EPG suggestions: scored candidates + one-click confirm helpers in the dashboard."""

import unittest
from unittest.mock import patch

from iptv_builder.epg import _score_name_candidates


class ScoredCandidateTests(unittest.TestCase):
    def test_candidates_are_ranked_by_name_similarity_with_country_bonus(self):
        records = {
            "IRIB1.ir": {"names": ["IRIB TV1"]},
            "IRIB1.de": {"names": ["ARD"]},
            "ChannelX.uk": {"names": ["Channel X"]},
        }
        ids = set(records)
        scored = _score_name_candidates(ids, records, "IRIB TV1", "ir")
        self.assertLessEqual(len(scored), 5)
        self.assertEqual(scored[0]["id"], "IRIB1.ir")  # exact name + country bonus
        self.assertTrue(scored[0]["country_match"])
        self.assertEqual(scored[0]["name"], "IRIB TV1")
        self.assertGreater(scored[0]["score"], scored[-1]["score"])
        # every row carries the four fields
        for row in scored:
            self.assertEqual(set(row), {"id", "name", "score", "country_match"})

    def test_scores_are_capped_and_deterministic(self):
        records = {"a.ir": {"names": ["Same"]}, "b.ir": {"names": ["Same"]}}
        first = _score_name_candidates(set(records), records, "Same", "ir")
        second = _score_name_candidates(set(records), records, "Same", "ir")
        self.assertEqual(first, second)  # deterministic order via id tiebreak
        self.assertTrue(all(row["score"] <= 100 for row in first))

    def test_id_stem_similarity_when_display_names_missing(self):
        records = {"plus1.hr": {}}
        scored = _score_name_candidates(set(records), records, "Plus 1", "")
        self.assertEqual(scored[0]["id"], "plus1.hr")
        self.assertGreater(scored[0]["score"], 40)

    @patch("iptv_builder.resources.urlopen")
    def test_ambiguous_suggestion_now_carries_scored_field(self, opened):
        # End-to-end through the matcher: two covered guides share a display name.
        import tempfile
        from dataclasses import replace
        from datetime import datetime, timezone
        from pathlib import Path

        from iptv_builder.config import EPGOptions
        from iptv_builder.epg import validate_epg
        from tests.helpers import Response, channel
        from tests.helpers import settings as base_settings

        now = datetime(2026, 11, 10, 12, tzinfo=timezone.utc)
        start, stop = "20261110110000 +0000", "20261110140000 +0000"
        body = (
            "<tv>"
            '<channel id="one.de"><display-name>Shared Name</display-name></channel>'
            '<channel id="two.de"><display-name>Shared Name</display-name></channel>'
            f'<programme channel="one.de" start="{start}" stop="{stop}"><title>A</title></programme>'
            f'<programme channel="two.de" start="{start}" stop="{stop}"><title>B</title></programme>'
            "</tv>"
        ).encode()
        opened.return_value = Response(body)
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            item = channel(name="Shared Name", tvg_id="unknown.ir")
            config = replace(
                base_settings(),
                epg_urls=("https://fake.test/guide",),
                epg=EPGOptions(enabled=True),
                source_attempts=1,
            )
            _final, _urls, report, _coverage = validate_epg(config, [item], root, root, now)
        suggestions = report.get("name_suggestions", [])
        self.assertEqual(len(suggestions), 1)
        self.assertIn("scored", suggestions[0])
        self.assertEqual(
            {row["id"] for row in suggestions[0]["scored"]}, {"one.de", "two.de"}
        )
        for row in suggestions[0]["scored"]:
            self.assertEqual(row["name"], "Shared Name")
            self.assertGreater(row["score"], 50)
        # legacy field untouched
        self.assertEqual(sorted(suggestions[0]["candidates"]), ["one.de", "two.de"])


class DashboardOneClickTests(unittest.TestCase):
    def test_offers_auto_pick_copy_and_confidence_labels(self):
        from iptv_builder.dashboard import render_dashboard
        html = render_dashboard(
            {
                "channels": 1,
                "channel_catalog": [],
                "epg": {
                    "enabled": True,
                    "aliases": {"old.id": "x"},
                    "name_suggestions": [
                        {
                            "id": "unknown.ir",
                            "name": "Shared Name",
                            "country": "ir",
                            "candidates": ["one.de", "two.de"],
                            "scored": [
                                {"id": "one.de", "name": "Shared Name", "score": 88, "country_match": False},
                                {"id": "two.de", "name": "Shared Name", "score": 88, "country_match": False},
                            ],
                        }
                    ],
                },
            }
        )
        self.assertIn("انتخاب خودکار بهترین‌ها", html)
        self.assertIn("کپی epg_aliases.json", html)
        self.assertIn("اطمینان", html)
        self.assertIn("بهترین گزینهٔ هر کانال از قبل انتخاب شده", html)

    def test_legacy_reports_without_scored_still_render(self):
        from iptv_builder.dashboard import render_dashboard
        html = render_dashboard(
            {
                "channels": 1,
                "channel_catalog": [],
                "epg": {
                    "enabled": True,
                    "name_suggestions": [
                        {"id": "u.ir", "name": "U", "candidates": ["g.de"]}
                    ],
                },
            }
        )
        self.assertIn("پیشنهادهای EPG برای افزودن دستی", html)
        self.assertIn("g.de", html)


if __name__ == "__main__":
    unittest.main()
