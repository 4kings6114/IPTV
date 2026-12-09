"""Regional categories stay merged in future builds and existing exports."""
import re
import unittest
from pathlib import Path

from iptv_builder import catalog as g
from iptv_builder.classification import classify


class MergedCategoryTests(unittest.TestCase):
    def test_regions_share_one_group_per_topic(self):
        for topic, expected in [('kids', g.KIDS_EN), ('movies', g.MOV_EN),
                                ('music', g.MUS_EN), ('entertainment', g.ENT_EN), ('documentary', g.DOC)]:
            for country, language in [('us', 'en'), ('fr', 'fr'), ('br', 'pt'), ('tr', 'tr')]:
                with self.subTest(topic=topic, country=country):
                    self.assertEqual(classify('Example TV', country, language, topic), expected)

    def test_documentary_title_and_alias(self):
        self.assertEqual(g.DOC, "مستند وعلمی انگلیسی-سایر زبان ها")
        self.assertEqual(g.DOC_OTHER, g.DOC)
        self.assertEqual(g.ORDER.count(g.DOC), 1)
        for language in ['en', 'ar', 'fa', 'fr', 'ru']:
            self.assertEqual(classify('Example Science', '', language, 'documentary'), g.DOC)

    def test_news_merge_preserves_persian_news(self):
        self.assertEqual(g.EN_NEWS, "اخبار انگلیسی و سایر زبان‌ها")
        self.assertEqual(g.WORLD_NEWS, g.EN_NEWS)
        self.assertEqual(g.ORDER.count(g.EN_NEWS), 1)
        for code, language in [('us', 'en'), ('fr', 'fr'), ('tr', 'tr'), ('sa', 'ar')]:
            self.assertEqual(classify('Example News', code, language, 'news'), g.EN_NEWS)
        self.assertEqual(classify('Example News', 'ir', 'fa', 'news'), g.FA_NEWS)
        self.assertNotEqual(g.FA_NEWS, g.EN_NEWS)

    def test_music_merges_preserve_persian(self):
        self.assertEqual(g.MUS_OTHER, g.MUS_EN)
        self.assertEqual(g.MUS_ROCK, "موزیک راک و کلاسیک")
        for name in ['Metal Rocks', "Vevo '80s", 'Qello Concerts', 'MTV', 'Vevo Hip-Hop']:
            self.assertEqual(classify(name, 'us', 'en', 'music'), g.MUS_ROCK)
            self.assertEqual(classify(name, 'ir', 'fa', 'music'), g.FA_MUS)
        self.assertEqual(classify('Example TV', '', 'zh', 'music'), g.MUS_EN)
        self.assertEqual(g.ORDER.count(g.MUS_ROCK), 1)
        self.assertEqual(g.ORDER.count(g.MUS_EN), 1)
        self.assertEqual(g.SPLIT['music.m3u'], {g.FA_MUS, g.MUS_EN, g.MUS_ROCK})

    def test_legacy_names_and_order(self):
        self.assertEqual(len(g.ORDER), len(set(g.ORDER)))
        self.assertEqual(len(g.LEGACY_GROUPS), 26)
        for old, new in g.LEGACY_GROUPS.items():
            self.assertEqual(g.normalize_group(old), new)
            self.assertIn(new, g.ORDER)
            self.assertIn(new, g.ENGLISH_GROUPS)
        for untouched in [g.FA_MOV, g.FA_MUS, g.MOV_ACT, g.MOV_HOR, g.MUS_ROCK]:
            self.assertEqual(g.normalize_group(untouched), untouched)

    def test_published_playlists_have_no_legacy_group_titles(self):
        root = Path(__file__).resolve().parents[1]
        for path in root.glob('*.m3u'):
            groups = re.findall(r'group-title="([^"]*)"', path.read_text())
            self.assertFalse(set(groups) & g.LEGACY_GROUPS.keys(), path.name)
