"""Deletion of the Persian - TV and Other groups.

The user asked for every channel in ``فارسی - تلویزیون`` (Persian - TV) to
move to ``فارسی - فیلم و سریال`` (Persian - Movies & Series) and for both
the Persian - TV and ``سایر`` (Other) categories to be deleted. Persian - TV
channels therefore classify (and override) into Persian - Movies & Series;
the former Other fallback channels land in the catch-all
``سرگرمی انگلیسی و سایر`` (Entertainment - English & Other). Older manual
group-titles naming the deleted groups are remapped by ``normalize_group``
so no stray ``فارسی - تلویزیون``/``سایر`` group can reappear in the output.
"""

import unittest
from pathlib import Path

from iptv_builder import catalog as g
from iptv_builder.classification import classify, load_overrides, override_for
from iptv_builder.m3u import Channel

ROOT = Path(__file__).resolve().parent.parent

# (published/internal tvg-id, expected successor group) for a sample of the
# channels that sat in the deleted groups in the last build before deletion.
FORMER_FA_TV = ("فارسی - فیلم و سریال",)
FORMER_OTHER = ("سرگرمی انگلیسی و سایر",)


def channel(tvg_id: str, name: str) -> Channel:
    return Channel(
        (f'#EXTINF:-1 tvg-id="{tvg_id}",{name}',),
        f"http://example.invalid/{tvg_id}",
    )


class GroupDeletionTests(unittest.TestCase):
    def test_deleted_groups_absent_from_catalog(self):
        self.assertNotIn(g.FA_TV, g.ORDER)
        self.assertNotIn(g.OTHER, g.ORDER)
        self.assertNotIn(g.FA_TV, g.SPLIT["persian.m3u"])
        self.assertNotIn(g.FA_TV, g.ENGLISH_GROUPS)
        self.assertNotIn(g.OTHER, g.ENGLISH_GROUPS)

    def test_legacy_labels_normalize_to_successor_groups(self):
        self.assertEqual(g.normalize_group(g.FA_TV), g.FA_MOV)
        self.assertEqual(g.normalize_group("Persian - TV"), g.FA_MOV)
        self.assertEqual(g.normalize_group(g.OTHER), g.ENT_EN)
        self.assertEqual(g.normalize_group("Other"), g.ENT_EN)

    def test_persian_default_now_classifies_to_movies(self):
        self.assertEqual(classify("Nasim", "ir", "fa"), g.FA_MOV)
        self.assertEqual(classify("Sample Dari TV", "", "prd"), g.FA_MOV)

    def test_former_other_fallbacks_now_land_in_entertainment(self):
        self.assertEqual(classify("Zumurrud Movie", "", "xyz", "Movies"), g.ENT_EN)
        self.assertEqual(classify("Some Kids Show", "", "xyz", "Kids"), g.ENT_EN)
        self.assertEqual(classify("Unspecified Channel", "ir"), g.ENT_EN)

    def test_former_group_channels_carry_successor_overrides(self):
        overrides = load_overrides(ROOT / "overrides.json")
        cases = [
            ("4UTV.tr@SD", "4U TV (720p)", FORMER_FA_TV[0]),
            ("PersianaTurkiye.fr@SD", "Persiana Turkiye", FORMER_FA_TV[0]),
            ("turkey", "Persiana Turkiye", FORMER_FA_TV[0]),
            ("RoyaTV.ir", "Roya TV", FORMER_FA_TV[0]),
            ("ABHPTV.us@HD", "ABHP TV (480p)", FORMER_OTHER[0]),
            ("CartoonitoWesternEurope.uk@Norway", "Cartoonito Western Europe", FORMER_OTHER[0]),
            ("WCETVDigitalChannel318.us@SD", "WCETV Digital Channel 31.8", FORMER_OTHER[0]),
        ]
        for tvg_id, name, expected in cases:
            with self.subTest(tvg_id=tvg_id):
                override = override_for(channel(tvg_id, name), overrides)
                self.assertEqual(override.get("group"), expected)


if __name__ == "__main__":
    unittest.main()
