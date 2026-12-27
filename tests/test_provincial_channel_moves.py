"""Group overrides moving 24 channels to Persian - Provincial & Local.

The user asked for Al Wilayah, Al-Mahdi TV, Asil TV, Energy [IR], Eslah TV,
IRIB 2, IRIB Amoozesh, IRIB Mostanad, IRIB Nasim, IRIB Ofogh, IRIB Omid,
IRIB Pooya & Nahal, IRIB Salamat, IRIB TV1, IRIB TV4, IRIB UHD-HDR,
LabbaykTV, Velayat TV Network, Velayat TV, Razavi TV, Quran TV, Ara TV,
IRINN 2 and IRNA TV to move into ``فارسی - استانی و محلی``
(Persian - Provincial & Local). Per-channel group overrides in
``overrides.json`` are the durable mechanism: they outrank the automatic
classification (and manual group-titles) on every build.

Keys use each channel's source/internal id (the ``x-original-tvg-id`` when
the published tvg-id was rewritten by EPG aliasing, e.g. Al-Mahdi TV or the
slug ids labbayk/razavi/quran, golkhane and tv1plus). Khorasan Razavi TV
is deliberately not listed and must stay untouched by these overrides.
"""

import unittest
from pathlib import Path

from iptv_builder import catalog as g
from iptv_builder.classification import load_overrides, override_for
from iptv_builder.m3u import Channel

ROOT = Path(__file__).resolve().parent.parent
OVERRIDES = ROOT / "overrides.json"
PROVINCIAL_GROUP = "فارسی - استانی و محلی"

# (tvg-id as carried by the source/internal entry, display name). Where the
# published output id differs after EPG alias rewriting, both ids are listed.
MOVED = (
    ("AlWilayah.ir@SD", "Al Wilayah (720p)"),
    ("AlMahdiTV.us@SD", "Al-Mahdi TV (1080p)"),
    ("Al.Mahdi.TV.ae", "Al-Mahdi TV (1080p)"),
    ("AsilTV.ir@SD", "Asil TV (576p)"),
    ("Energy.ir", "Energy [IR]"),
    ("EslahTV.af@SD", "Eslah TV (720p)"),
    ("IRIB2.ir@SD", "IRIB 2 (1082p)"),
    ("AmouzeshTV.ir", "IRIB Amoozesh"),
    ("IRIBMostanad.ir", "IRIB Mostanad"),
    ("Nasim.ir", "IRIB Nasim"),
    ("OfoghTV.ir", "IRIB Ofogh"),
    ("IRIBOmid.ir@SD", "IRIB Omid (1082p)"),
    ("PooyaTV.ir", "IRIB Pooya & Nahal"),
    ("SalamatTV.ir", "IRIB Salamat (576p)"),
    ("IRIB1.ir", "IRIB TV1"),
    ("IRIB4.ir", "IRIB TV4 (576p)"),
    ("IRIBUHD.ir", "IRIB UHD-HDR"),
    ("LabbaykTV.ir", "LabbaykTV"),
    ("labbayk", "LabbaykTV"),
    ("VelayatTVNetwork.us@SD", "Velayat TV Network (480p)"),
    ("VelayatTV.ir", "Velayat TV"),
    ("RazaviTV.ir", "Razavi TV"),
    ("razavi", "Razavi TV"),
    ("QuranTV.ir", "Quran TV"),
    ("quran", "Quran TV"),
    ("AraTV.ir", "Ara TV"),
    ("IRINN2.ir", "IRINN 2"),
    ("IRNATV.ir", "IRNA TV | ایرنا"),
    # Follow-up batch (user screenshots): Golkhane TV, IRIB TV3, IRIB TV1+.
    ("GolkhaneTv.ir", "Golkhane Tv"),
    ("golkhane", "Golkhane Tv"),
    ("IRIB3.ir", "IRIB TV3"),
    ("IRIB1Plus.ir", "IRIB TV1 + | شبکه یک پلاس"),
    ("tv1plus", "IRIB TV1 + | شبکه یک پلاس"),
    # Follow-up (user screenshot): IRINN from News - Persian to Provincial.
    ("IRINN.ir", "IRINN"),
)


def channel(tvg_id: str, name: str) -> Channel:
    return Channel(
        (f'#EXTINF:-1 tvg-id="{tvg_id}",{name}',),
        f"http://example.invalid/{tvg_id}",
    )


class ProvincialChannelMoveTests(unittest.TestCase):
    def setUp(self):
        self.overrides = load_overrides(OVERRIDES)

    def test_all_listed_channels_carry_the_provincial_group_override(self):
        for tvg_id, name in MOVED:
            with self.subTest(tvg_id=tvg_id):
                override = override_for(channel(tvg_id, name), self.overrides)
                self.assertEqual(override.get("group"), PROVINCIAL_GROUP)

    def test_destination_is_the_canonical_provincial_group(self):
        self.assertEqual(g.FA_PROV, PROVINCIAL_GROUP)
        self.assertEqual(g.normalize_group(PROVINCIAL_GROUP), g.FA_PROV)
        self.assertIn(g.FA_PROV, g.ORDER)
        self.assertIn(g.FA_PROV, g.SPLIT["persian.m3u"])

    def test_khorasan_razavi_is_not_swept_in_by_the_razavi_slug(self):
        # Khorasan Razavi TV is already provincial by classification; the
        # Razavi TV slug override must not become its override.
        override = override_for(
            channel("KhorasanRazaviTV.ir", "Khorasan Razavi TV"), self.overrides
        )
        self.assertIsNone(override.get("group"))


if __name__ == "__main__":
    unittest.main()
