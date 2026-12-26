"""Regional categories stay merged in future builds and existing exports."""
import re
import unittest
from pathlib import Path

from iptv_builder import catalog as g
from iptv_builder.classification import classify
from iptv_builder.icons import ICON_BASE_URL, ensure_channel_logo, fallback_logo_url, icon_slug_for
from iptv_builder.m3u import Channel
from iptv_builder.selection import assign_channel_numbers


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

    def test_english_display_labels_normalize_to_canonical_keys(self):
        for group, english in g.ENGLISH_GROUPS.items():
            with self.subTest(group=group):
                self.assertEqual(g.normalize_group(english), group)
                self.assertEqual(g.normalize_group(f" {english.upper()} "), group)

    def test_movies_series_classics_merge_without_action_horror(self):
        self.assertEqual(g.MOV_EN, "فیلم وسریال انگلیسی-سایر")
        self.assertEqual(g.MOV_CLASS, g.MOV_EN)
        self.assertEqual(g.SERIES, g.MOV_EN)
        self.assertEqual(g.ORDER.count(g.MOV_EN), 1)
        self.assertEqual(g.ENGLISH_GROUPS[g.MOV_EN], "Movies & Series - English & Other")
        self.assertNotIn(g.MOV_ACT, {g.MOV_EN})
        self.assertNotIn(g.MOV_HOR, {g.MOV_EN})
        self.assertEqual(g.GAMING, "esport -poker")

    def test_merged_movie_series_numbers_and_fallback_icon_stay_stable(self):
        channels = [
            Channel(
                (f'#EXTINF:-1 tvg-id="Film{i}.us" group-title="{g.MOV_EN}",Film {i}',),
                f"https://cdn.test/{i}.m3u8",
            )
            for i in range(3)
        ]
        numbered = assign_channel_numbers(channels)
        self.assertEqual(
            [channel.attrs["tvg-chno"] for channel in numbered],
            ["1200", "1201", "1202"],
        )
        self.assertEqual(icon_slug_for(numbered[0]), "movies")

        stale = channels[0].with_attribute("tvg-logo", f"{ICON_BASE_URL}/classic.png")
        migrated = ensure_channel_logo(stale)
        self.assertEqual(migrated.attrs["tvg-logo"], fallback_logo_url(channels[0]))
        self.assertEqual(migrated.attrs["tvg-logo"], f"{ICON_BASE_URL}/movies.png")

    def test_legacy_names_and_order(self):
        self.assertEqual(len(g.ORDER), len(set(g.ORDER)))
        self.assertGreaterEqual(len(g.LEGACY_GROUPS), 26)
        for old, new in g.LEGACY_GROUPS.items():
            self.assertEqual(g.normalize_group(old), new)
            self.assertIn(new, g.ORDER)
            self.assertIn(new, g.ENGLISH_GROUPS)
        for untouched in [g.FA_MOV, g.FA_MUS, g.MOV_ACT, g.MOV_HOR, g.MUS_ROCK]:
            self.assertEqual(g.normalize_group(untouched), untouched)

    # The two newly deleted groups still appear in the currently published
    # files until the next build; tolerate them here and delete this
    # allowlist once that build has been published.
    PENDING_DELETED_GROUPS = {g.FA_TV, g.OTHER}

    def test_published_playlists_have_no_legacy_group_titles(self):
        root = Path(__file__).resolve().parents[1]
        allowed = g.LEGACY_GROUPS.keys() - self.PENDING_DELETED_GROUPS
        for path in root.glob('*.m3u'):
            groups = re.findall(r'group-title="([^"]*)"', path.read_text())
            self.assertFalse(set(groups) & allowed, path.name)
