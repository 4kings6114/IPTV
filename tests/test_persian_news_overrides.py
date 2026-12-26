"""Group overrides moving twelve Persian channels to News - Persian.

The user asked for Zed TV, VOA Persian, Simaye Azadi, Setareh TV,
Payam-e-Afghan TV, Omid Javedan, Omid e Iran TV, Kalemeh TV, Iran National
Revolution TV, Ganj e Hozour TV, Dej TV and Novin TV to move from
``فارسی - تلویزیون`` (Persian - TV) to ``اخبار - فارسی`` (News - Persian).
Per-channel group overrides in ``overrides.json`` are the durable mechanism:
they outrank the automatic classification (and manual group-titles) on every
build, so the move survives the daily rebuilds.
"""

import unittest
from pathlib import Path

from iptv_builder import catalog as g
from iptv_builder.classification import load_overrides, override_for
from iptv_builder.m3u import Channel

ROOT = Path(__file__).resolve().parent.parent
OVERRIDES = ROOT / "overrides.json"
NEWS_GROUP = "اخبار - فارسی"

# (tvg-id as published in the playlists, base override key): the base key also
# covers any other quality variant of the same channel.
MOVED = (
    ("ZedTV.ir@SD", "Zed TV"),
    ("VoATVPersian.us@SD", "VOA Persian (1080p)"),
    ("SimayeAzadi.uk", "Simaye Azadi"),
    ("SetarehTV.uk@SD", "Setareh TV"),
    # The source/internal id; EPG aliasing rewrites the published tvg-id to
    # Payam.TV.ae (x-original-tvg-id keeps the source id), so both are listed.
    ("PayameAfghanTV.us@SD", "Payam-e-Afghan TV (1080p)"),
    ("Payam.TV.ae", "Payam-e-Afghan TV (1080p)"),
    ("OmidJavedan.us", "Omid Javedan"),
    ("OmideIranTV.us@SD", "Omid e Iran TV"),
    ("KalemehTV.uk", "Kalemeh TV"),
    ("IranNationalRevolutionTV.us@HD", "Iran National Revolution TV"),
    ("GanjeHozourTV.us@SD", "Ganj e Hozour TV (1080p)"),
    ("DejTV.ir@SD", "Dej TV"),
    ("NovinTV.ir", "Novin TV"),
)


def channel(tvg_id: str, name: str) -> Channel:
    return Channel(
        (f'#EXTINF:-1 tvg-id="{tvg_id}",{name}',),
        f"http://example.invalid/{tvg_id}",
    )


class PersianNewsOverrideTests(unittest.TestCase):
    def setUp(self):
        self.overrides = load_overrides(OVERRIDES)

    def test_all_twelve_channels_carry_the_news_group_override(self):
        for tvg_id, name in MOVED:
            with self.subTest(tvg_id=tvg_id):
                override = override_for(channel(tvg_id, name), self.overrides)
                self.assertEqual(override.get("group"), NEWS_GROUP)

    def test_destination_is_the_canonical_news_group(self):
        self.assertEqual(g.FA_NEWS, NEWS_GROUP)
        self.assertEqual(g.normalize_group(NEWS_GROUP), g.FA_NEWS)
        self.assertIn(g.FA_NEWS, g.ORDER)

    def test_base_id_override_covers_other_quality_variants(self):
        override = override_for(channel("ZedTV.ir@HD", "Zed TV"), self.overrides)
        self.assertEqual(override.get("group"), NEWS_GROUP)

    def test_english_voa_tv_is_not_swept_in(self):
        # VoATV.us@SD is the English-language VOA feed, a different channel
        # from VOA Persian; it must stay in the English news group.
        override = override_for(channel("VoATV.us@SD", "VoA TV"), self.overrides)
        self.assertNotEqual(override.get("group"), NEWS_GROUP)


if __name__ == "__main__":
    unittest.main()
