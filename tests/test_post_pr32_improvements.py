"""Unit tests for post-PR #32 improvements (language aliases, logos, aliases, EPG, bot commands)."""

import json
import unittest

from iptv_builder import catalog as g
from iptv_builder import project_epg
from iptv_builder.classification import classify, language_code, load_overrides, prepare_channels
from iptv_builder.config import Source, load_settings
from iptv_builder.metadata import ReferenceCatalog
from local_bot.iptv_bot.views import LINKS, compact_report, epg_view, health_view
from tests.helpers import ROOT, channel


class LanguageAliasAndLogoTests(unittest.TestCase):
    def test_full_language_names_and_iso3_codes_normalize(self):
        self.assertEqual(language_code("bengali"), "ben")
        self.assertEqual(language_code("Punjabi"), "pan")
        self.assertEqual(language_code("malayalam"), "mal")
        self.assertEqual(language_code("Urdu"), "urd")
        self.assertEqual(language_code("Tamil"), "tam")
        self.assertEqual(language_code("ron"), "ro")
        self.assertEqual(language_code("ces"), "cs")
        self.assertEqual(language_code("rus"), "ru")
        self.assertEqual(language_code("Vietnamese"), "vie")
        self.assertEqual(classify("Pro TV US", "us", "ron"), g.ENT_EU)
        self.assertEqual(classify("Czech US", "us", "ces"), g.ENT_EU)
        self.assertEqual(classify("Russian US", "us", "rus"), g.ENT_EU)
        # Blocked languages now catch full English names automatically.
        cfg = load_settings(ROOT / "config.json")
        src = Source("https://s.test/uk.m3u", country="uk")
        m3u = (
            '#EXTM3U\n#EXTINF:-1 tvg-id="ATNBangla.uk" tvg-language="bengali",ATN Bangla\n'
            "https://s.test/bn.m3u8\n"
        )
        overrides = load_overrides(ROOT / "nonexistent.json")
        self.assertEqual(prepare_channels(m3u, src, cfg, overrides, (set(), set())), [])
        self.assertEqual(
            len(prepare_channels(m3u, src, cfg, overrides, (set(), set()), manual=True)), 1
        )

    def test_metadata_prefers_https_logo_over_http(self):
        cat = ReferenceCatalog(
            channels={"demo.us": {"name": "Demo", "country": "us", "languages": ["en"]}},
            feeds={},
            logos={
                "demo.us": [
                    {"url": "http://example.test/a.png", "in_use": True, "feed": ""},
                    {"url": "https://example.test/z.png", "in_use": True, "feed": ""},
                ]
            },
        )
        self.assertEqual(
            cat.lookup(channel(name="Demo", tvg_id="Demo.us"))["logo"],
            "https://example.test/z.png",
        )

    def test_indian_config_enables_metadata_logos(self):
        indian = load_settings(ROOT / "indian/config.json")
        self.assertTrue(any("logos.json" in u for u in indian.metadata.urls))
        self.assertTrue(any("channels.json" in u for u in indian.metadata.urls))

    def test_persiana_aliases_and_project_epg_sources_registered(self):
        aliases = json.loads((ROOT / "epg_aliases.json").read_text(encoding="utf-8"))["channels"]
        for key, target in (
            ("PersianaFolk.fr", "folk"),
            ("PersianaIranian.fr", "iranian"),
            ("PersianaNostalgia.fr", "nostalgia"),
            ("PersianaRap.fr", "Rap"),
            ("PersianaSetMix.fr", "setmix"),
            ("PersianaTravel.fr", "travel"),
            ("QuranTV.ir", "quran"),
            ("KhozestanTV.ir", "khoozestan"),
            ("NoorTV.ir", "noor"),
            ("Tamasha.ir", "hdtest"),
            ("PressTV.ir", "presstv"),
            ("WestAzerbaijanTV.ir", "azarbayjangharbi"),
        ):
            self.assertEqual(aliases.get(key), target)
        # Ensure US regional variants are never cross-region aliased.
        for excluded in ("MBC1USA.us", "MBC3USA.us", "VelayatTVNetwork.us"):
            self.assertNotIn(excluded, aliases)
        for tag in ("RO1", "CL1", "BR1", "MX1", "CO1"):
            self.assertIn(
                f"https://epgshare01.online/epgshare01/epg_ripper_{tag}.xml.gz",
                project_epg.SOURCES,
            )


class LocalBotEpgAndHealthCommandsTests(unittest.TestCase):
    def test_epg_and_health_views_and_profile_links(self):
        raw = {
            "channels": 4965,
            "generated_at": "2026-12-05T20:30:00Z",
            "checked_links": 9195,
            "cached_links": 0,
            "cached_dead_links": 0,
            "unavailable_count": 3428,
            "sources": {"total": 43, "fresh": 43, "cached": 0, "failed": 0},
            "health": {
                "healthy": 5767,
                "restricted": 1173,
                "http_error": 996,
                "network_error": 495,
                "timeout": 636,
                "invalid": 128,
            },
            "segment_verification": {
                "enabled": True,
                "checked": 50,
                "healthy": 38,
                "failed": 12,
                "replaced": 4,
            },
            "epg": {
                "enabled": True,
                "covered": 1739,
                "missing": 3226,
                "no_id": 311,
                "missing_id": 2890,
                "rewritten_ids": 130,
                "persian_covered": 38,
                "persian_total": 165,
                "guides_total": 28,
                "guides_failed": 0,
                "missing_by_country": {"us": 580, "ru": 182},
            },
            "channel_catalog": [],
            "groups": {},
        }
        comp = compact_report(raw)
        epg_txt = epg_view(comp)
        self.assertIn("1739/4965 (35.0%)", epg_txt)
        self.assertIn("فارسی: 38/165 (23.0%)", epg_txt)
        self.assertIn("28/28", epg_txt)
        self.assertIn("us: 580", epg_txt)

        health_txt = health_view(comp)
        self.assertIn("5767", health_txt)
        self.assertIn("1173", health_txt)
        self.assertIn("تست سگمنت: بررسی 50", health_txt)

        files = {fn for _label, fn in LINKS}
        self.assertIn("profile-https-hls.m3u", files)
        self.assertIn("profile-persian-clean.m3u", files)

        self.assertIn("فعال یا ثبت نشده", epg_view({"channels": 10}))


if __name__ == "__main__":
    unittest.main()
