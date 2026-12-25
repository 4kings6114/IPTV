"""Honest structured flags: DRM / geo-blocked / not 24/7 across the pipeline."""

import unittest
from pathlib import Path

from iptv_builder.dashboard import render_dashboard
from iptv_builder.m3u import Channel, name_flags, parse, render_m3u
from iptv_builder.reporting import _catalog

ROOT = Path(__file__).resolve().parents[1]


_seq = [0]


def channel(name, tvg_id=""):
    _seq[0] += 1
    return Channel((f'#EXTINF:-1 tvg-id="{tvg_id}",{name}',), f"https://streams.test/{_seq[0]}.m3u8")


class NameFlagTests(unittest.TestCase):
    def test_geo_and_not24x7_markers_are_extracted_from_names(self):
        self.assertEqual(name_flags("Some TV [Geo-blocked]"), {"geo"})
        self.assertEqual(name_flags("Local TV [Not 24/7] (720p)"), {"not24x7"})
        self.assertEqual(name_flags("Both [geo-blocked] [not 24/7]"), {"geo", "not24x7"})
        self.assertEqual(name_flags("Normal TV (1080p)"), set())
        self.assertEqual(name_flags("Georgian TV"), set())

    def test_annotate_flags_publishes_structured_x_attributes(self):
        from iptv_builder.builder import annotate_flags
        from iptv_builder.health import ProbeResult

        drm_result = ProbeResult(status="healthy", reason="ok", drm=True, vod=True)
        plain_result = ProbeResult(status="healthy", reason="ok")
        geo = channel("Geo TV [Geo-blocked]")
        drm = channel("DRM TV")
        plain = channel("Plain TV")
        channels = [geo, drm, plain]
        results = {drm.probe_key: drm_result, plain.probe_key: plain_result}
        out = annotate_flags(channels, results)
        self.assertIn('x-geo="1"', out[0].ext[0])
        self.assertIn('x-drm="1"', out[1].ext[0])
        self.assertIn('x-vod="1"', out[1].ext[0])
        self.assertNotIn("x-", out[2].ext[0])
        # round-trips through the M3U parser
        parsed = parse(render_m3u(out))
        self.assertEqual(len(parsed), 3)
        self.assertIn("Geo TV", parsed[0].name)

    def test_catalog_rows_carry_geo_and_not24x7_flags(self):
        from iptv_builder.health import ProbeResult

        geo = channel("Geo TV [Geo-blocked]", tvg_id="geo.tv")
        night = channel("Night TV [Not 24/7]", tvg_id="night.tv")
        results = {
            geo.probe_key: ProbeResult(status="healthy", reason="ok"),
            night.probe_key: ProbeResult(status="healthy", reason="ok"),
        }
        rows = _catalog([geo, night], results, {}, "2026-12-24T00:00:00+00:00", {})
        self.assertTrue(rows[0]["geo_blocked"])
        self.assertFalse(rows[0]["not_24x7"])
        self.assertFalse(rows[1]["geo_blocked"])
        self.assertTrue(rows[1]["not_24x7"])

    def test_dashboard_shows_honest_badges_and_geo_filter(self):
        html = render_dashboard(
            {
                "channels": 1,
                "channel_catalog": [
                    {
                        "identity": "x",
                        "name": "Geo TV [Geo-blocked]",
                        "status": "healthy",
                        "geo_blocked": True,
                        "not_24x7": True,
                    }
                ],
            }
        )
        self.assertIn("محدودیت جغرافیایی", html)
        self.assertIn("۲۴ساعته نیست", html)
        self.assertIn('id="filter-no-geo"', html)
        self.assertIn("بدون محدودیت جغرافیایی", html)


if __name__ == "__main__":
    unittest.main()
