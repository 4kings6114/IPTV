"""Iranian provincial/local IRIB networks live in their own Persian group."""

import unittest

from iptv_builder import catalog as g
from iptv_builder.classification import classify, is_provincial
from iptv_builder.icons import _GROUP_TO_SLUG, icon_slug_for
from iptv_builder.m3u import Channel


def _channel(name: str, tvg_id: str = "", group: str = g.FA_TV) -> Channel:
    attrs = {"tvg-id": tvg_id} if tvg_id else {}
    if group:
        attrs["group-title"] = group
    return Channel((f'#EXTINF:-1 group-title="{group}" tvg-id="{tvg_id}",{name}',), "https://a.test/1.m3u8")


class ProvincialGroupTests(unittest.TestCase):
    def test_catalog_declares_the_group_everywhere(self):
        self.assertEqual(g.FA_PROV, "فارسی - استانی و محلی")
        self.assertIn(g.FA_PROV, g.ORDER)
        self.assertEqual(g.ORDER[0], g.FA_PROV)
        self.assertIn(g.FA_PROV, g.SPLIT["persian.m3u"])
        self.assertEqual(g.ENGLISH_GROUPS[g.FA_PROV], "Persian - Provincial & Local")

    def test_every_persian_catalog_group_has_an_icon_slug(self):
        self.assertIn(g.FA_PROV, _GROUP_TO_SLUG)
        for group in (g.FA_PROV, g.FA_MOV, g.FA_MUS, g.FA_NEWS):
            with self.subTest(group=group):
                self.assertIn(group, _GROUP_TO_SLUG)
        self.assertEqual(icon_slug_for(_channel("Isfahan TV", "IsfahanTV.ir", g.FA_PROV)), "persian-tv")

    def test_provincial_networks_are_detected_by_name(self):
        for name in (
            "Isfahan TV",
            "Fars TV",
            "Zagros TV",
            "Sabalan TV",
            "Eshragh Network",
            "Yazd TV",
            "Abadan TV",
            "Kish TV",
            "Mahabad TV",
            "Karoon TV",
            "Makran | شبکه مکران",
            "IRIB TV5 (Tehran)",
        ):
            with self.subTest(name=name):
                self.assertTrue(is_provincial(name), name)
                self.assertEqual(classify(name, "ir", "fa", ""), g.FA_PROV)

    def test_provincial_networks_are_detected_by_tvg_id(self):
        for tvg_id in ("IsfahanTV.ir", "ZagrosTV.ir@SD", "YazdTV.ir", "AbadanTV.ir", "MakranTV.ir"):
            with self.subTest(tvg_id=tvg_id):
                self.assertTrue(is_provincial("Renamed Display Name", tvg_id), tvg_id)
                self.assertEqual(classify("Renamed Display Name", "ir", "fa", "", channel_id=tvg_id), g.FA_PROV)

    def test_non_provincial_persian_channels_keep_their_groups(self):
        cases = [
            ("IRIB TV1", "IRIB1.ir", g.FA_MOV),
            ("IRIB TV3", "IRIB3.ir", g.FA_MOV),
            ("Manoto", "Manoto.us", g.FA_MOV),
            ("Avang TV (1080p)", "AvangTV.us@SD", g.FA_MUS),
            ("Iran International (1080p)", "IranInternational.uk@SD", g.FA_NEWS),
            ("Persiana Cinema", "PersianaCinema.fr@SD", g.FA_MOV),
        ]
        for name, tvg_id, expected in cases:
            with self.subTest(name=name):
                self.assertFalse(is_provincial(name, tvg_id), name)
                self.assertEqual(classify(name, "ir", "fa", "", channel_id=tvg_id), expected)

    def test_other_languages_never_land_in_the_provincial_group(self):
        # The network is provincial by name/id, but the group only applies to
        # Persian-language channels; an Arabic feed of it stays out.
        self.assertTrue(is_provincial("Isfahan TV", "IsfahanTV.ir"))
        self.assertNotEqual(classify("Isfahan TV", "ir", "ar", "", channel_id="IsfahanTV.ir"), g.FA_PROV)
        self.assertNotEqual(classify("Isfahan TV", "ir", "en", "", channel_id="IsfahanTV.ir"), g.FA_PROV)

    def test_explicit_group_override_still_wins(self):
        from iptv_builder.classification import prepare_channels
        from iptv_builder.config import Source
        from tests.helpers import settings

        source = Source("https://fixtures.test/list", allow_unknown_country=True)
        text = '#EXTINF:-1 tvg-id="IsfahanTV.ir" tvg-country="ir" tvg-language="fa",Isfahan TV\nhttps://a.test/1.m3u8'
        base = settings()
        without_override = prepare_channels(text, source, base, {"channels": {}, "names": {}}, (set(), set()))
        self.assertEqual([c.group for c in without_override], [g.FA_PROV])

        overrides = {"channels": {"isfahantv.ir": {"group": "گروه دلخواه"}}, "names": {}}
        with_override = prepare_channels(text, source, base, overrides, (set(), set()))
        self.assertEqual([c.group for c in with_override], ["گروه دلخواه"])

    def test_manual_group_title_does_not_scatter_provincial_networks(self):
        from iptv_builder.classification import prepare_channels
        from iptv_builder.config import Source
        from tests.helpers import settings

        source = Source("https://fixtures.test/manual", allow_unknown_country=True)
        text = (
            '#EXTINF:-1 tvg-id="IRIB5.ir" tvg-country="IR" tvg-language="fa" '
            'group-title="فارسی - تلویزیون",IRIB TV5 (Tehran)\nhttps://a.test/1.m3u8'
        )
        prepared = prepare_channels(text, source, settings(), {"channels": {}, "names": {}}, (set(), set()), manual=True)
        self.assertEqual([c.group for c in prepared], [g.FA_PROV])

        # Same channel without any explicit language still resolves to Persian
        # from its name, so the manual group-title cannot scatter it either.
        text_no_lang = (
            '#EXTINF:-1 tvg-id="IRIB5.ir" tvg-country="IR" '
            'group-title="فارسی - تلویزیون",IRIB TV5 (Tehran)\nhttps://a.test/1.m3u8'
        )
        inferred = prepare_channels(text_no_lang, source, settings(), {"channels": {}, "names": {}}, (set(), set()), manual=True)
        self.assertEqual([c.group for c in inferred], [g.FA_PROV])

        # An explicit override still wins over the automatic provincial group.
        overrides = {"channels": {"irib5.ir": {"group": "فارسی - تلویزیون"}}, "names": {}}
        pinned = prepare_channels(text, source, settings(), overrides, (set(), set()), manual=True)
        # The deleted Persian - TV label normalizes to its successor group.
        self.assertEqual([c.group for c in pinned], [g.FA_MOV])


if __name__ == "__main__":
    unittest.main()
