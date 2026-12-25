"""Honest claimed-quality fixes from the real HLS manifest RESOLUTION."""

import unittest
from pathlib import Path

from iptv_builder.builder import fix_name_quality_claims
from iptv_builder.health import ProbeResult
from tests.helpers import channel


def healthy(resolution):
    return ProbeResult("healthy", "ok", resolution=resolution)


class ClaimedQualityTests(unittest.TestCase):
    def test_lying_1080p_claim_is_fixed_to_manifest_truth(self):
        ch = channel(name="News TV 1080p", tvg_id="news.ir")
        results = {ch.probe_key: healthy(720)}
        fixed, rows = fix_name_quality_claims([ch], results, enabled=True)
        self.assertEqual(fixed[0].name, "News TV 720p")
        self.assertEqual(len(rows), 1)
        self.assertEqual(rows[0]["before"], "1080p")
        self.assertEqual(rows[0]["after"], "720p")
        self.assertEqual(rows[0]["actual_height"], 720)

    def test_understated_claim_is_upgraded_too(self):
        ch = channel(name="Movie HD 480p", tvg_id="movie.ir")
        fixed, rows = fix_name_quality_claims([ch], {ch.probe_key: healthy(1080)}, enabled=True)
        self.assertEqual(fixed[0].name, "Movie HD 1080p")
        self.assertEqual(rows[0]["before"], "480p")

    def test_matching_band_is_untouched(self):
        ch = channel(name="News TV 1080p", tvg_id="news.ir")
        fixed, rows = fix_name_quality_claims([ch], {ch.probe_key: healthy(1080)}, enabled=True)
        self.assertEqual(fixed[0].name, "News TV 1080p")
        self.assertEqual(rows, [])

    def test_no_token_is_never_invented(self):
        ch = channel(name="Plain TV", tvg_id="plain.ir")
        fixed, rows = fix_name_quality_claims([ch], {ch.probe_key: healthy(720)}, enabled=True)
        self.assertEqual(fixed[0].name, "Plain TV")
        self.assertEqual(rows, [])

    def test_unhealthy_or_zero_resolution_is_never_trusted(self):
        ch = channel(name="News TV 1080p", tvg_id="news.ir")
        for result in (ProbeResult("network_error", "boom"), ProbeResult("healthy", "ok")):
            fixed, rows = fix_name_quality_claims([ch], {ch.probe_key: result}, enabled=True)
            self.assertEqual(fixed[0].name, "News TV 1080p")
            self.assertEqual(rows, [])

    def test_disabled_is_noop(self):
        ch = channel(name="News TV 1080p", tvg_id="news.ir")
        fixed, rows = fix_name_quality_claims([ch], {ch.probe_key: healthy(720)}, enabled=False)
        self.assertEqual(fixed[0].name, "News TV 1080p")
        self.assertEqual(rows, [])

    def test_identity_survives_the_rename(self):
        ch = channel(name="News TV 1080p", tvg_id="news.ir")
        fixed, _ = fix_name_quality_claims([ch], {ch.probe_key: healthy(720)}, enabled=True)
        self.assertEqual(fixed[0].identity, ch.identity)

    def test_dashboard_telegram_and_main_config(self):
        import json

        from iptv_builder.dashboard import render_dashboard
        from iptv_builder.telegram import message_text
        report = {
            "channels": 10,
            "added": 0,
            "removed": 0,
            "claimed_quality_fixed": 1,
            "claimed_quality_fixes": [
                {"identity": "id:x", "name": "News TV 1080p", "before": "1080p", "after": "720p", "actual_height": 720}
            ],
        }
        html = render_dashboard(dict(report, channel_catalog=[]))
        self.assertIn("اصلاح کیفیت ادعایی از روی manifest", html)
        text = message_text(report, "o/r", "1", changed=True)
        self.assertIn("اصلاح کیفیت ادعایی از روی manifest: 1 کانال", text)
        cfg = json.loads((Path(__file__).resolve().parents[1] / "config.json").read_text(encoding="utf-8"))
        self.assertTrue(cfg["fix_claimed_quality"])


if __name__ == "__main__":
    unittest.main()
