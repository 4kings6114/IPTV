import json
import tempfile
import unittest
from pathlib import Path

from iptv_builder import catalog as g
from iptv_builder.classification import classify, load_excludes, load_overrides, prepare_channels
from iptv_builder.config import Source, load_settings
from iptv_builder.m3u import render_m3u
from tests.helpers import ROOT, channel, settings


class ConfigTests(unittest.TestCase):
    def load(self, value):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "config.json"
            path.write_text(json.dumps(value), encoding="utf-8")
            return load_settings(path)

    def test_repository_config_is_valid(self):
        config = load_settings(ROOT / "config.json")
        self.assertEqual(len(config.allowed_countries), 35)
        self.assertEqual(len(config.sources()), 44)
        urls = [source.url for source in config.sources()]
        self.assertEqual(len(urls), len(set(urls)))
        for expected in (
            "shayanline/iptv-iran/main/playlists/iran-all-streams.m3u",
            "L834-57/iptv-de/main/de-public.m3u",
            "L834-57/iptv-de/main/intl.m3u",
            "nexonic-technologies/nexonic-iptv/main/playlists/verified.m3u",
            "dearbulut.github.io/iptv/playlists/country/ir.m3u",
            "dearbulut.github.io/iptv/playlists/language/fas.m3u",
            "Momo1530/iptv-iran/main/playlists/momo-verified.m3u",
        ):
            self.assertEqual(sum(expected in url for url in urls), 1)
        self.assertEqual(config.failure_threshold, 2)
        self.assertEqual(config.max_drop_ratio, 0.3)
        self.assertEqual(config.manifest_bytes, 2097152)
        self.assertTrue(config.verify_selected_segments)
        self.assertEqual(config.segment_probe_bytes, 4096)
        self.assertEqual(
            config.epg.header_url,
            "https://4kings6114.github.io/IPTV/epg/guide.xml.gz",
        )
        for added_epg in (
            "https://epg.lat/files/ae.xml.gz",
            "https://epg.lat/files/tr.xml.gz",
            "https://epg.lat/files/ua.xml.gz",
            "https://epg.lat/files/au.xml.gz",
            "https://epg.lat/files/br.xml.gz",
            "https://epg.lat/files/pl.xml.gz",
            "https://raw.githubusercontent.com/Nimd809/Persiana_epg/main/epg.xml.gz",
        ):
            self.assertIn(added_epg, config.epg_urls)
        for removed_epg in (
            "https://epgshare01.online/epgshare01/epg_ripper_US_LOCALS1.xml.gz",
            "https://raw.githubusercontent.com/Samhouston010/sepehr-irib-epg/main/sepehr.xml.gz",
            "https://epg.pw/xmltv/epg_TR.xml",
            "https://epgshare01.online/epgshare01/epg_ripper_NL1.xml.gz",
            "https://epgshare01.online/epgshare01/epg_ripper_ES1.xml.gz",
        ):
            self.assertNotIn(removed_epg, config.epg_urls)
        indian_config = load_settings(ROOT / "indian/config.json")
        self.assertEqual(indian_config.manifest_bytes, 524288)
        self.assertTrue(indian_config.verify_selected_segments)
        self.assertEqual(indian_config.segment_probe_bytes, 4096)

    def test_country_alias_and_source_deduplication(self):
        config = self.load(
            {
                "allowed_countries": ["GB", "uk"],
                "extra_sources": [
                    {"url": "https://source.test/uk", "country": "gb"},
                    "https://source.test/uk",
                ],
            }
        )
        self.assertEqual(config.allowed_countries, ("uk",))
        self.assertEqual(sum(item.url == "https://source.test/uk" for item in config.sources()), 1)

    def test_alternative_sources_are_separate_from_canonical_sources(self):
        config = self.load(
            {
                "stream_template": "",
                "extra_sources": ["https://source.test/main"],
                "alternative_sources": [
                    {
                        "url": "https://source.test/large-list",
                        "country": "GB",
                        "allow_unknown_country": True,
                    }
                ],
            }
        )
        self.assertEqual([source.url for source in config.sources()], ["https://source.test/main"])
        self.assertEqual(len(config.alternative_sources), 1)
        self.assertEqual(config.alternative_sources[0].country, "uk")
        self.assertTrue(config.alternative_sources[0].allow_unknown_country)

    def test_invalid_config_values_fail_fast(self):
        cases = [
            {"unknown": 1},
            {"check_links": "false"},
            {"max_workers": True},
            {"timeout": -1},
            {"failure_threshold": 0},
            {"max_drop_ratio": 1.1},
            {"source_cache_max_age_hours": float("inf")},
            {"retry_delay": float("nan")},
            {"extra_sources": [{"url": "file:///tmp/source"}]},
            {"extra_sources": [{"url": "https://s.test/a", "typo": 1}]},
            {"extra_sources": [{"url": "https://s.test/a", "allow_unknown_country": 1}]},
            {"allowed_countries": ["USA"]},
            {"epg_urls": ["https://epg.test/a,b"]},
            {"stream_template": "https://s.test/no-placeholder"},
            {"cache_dir": ""},
            {"extra_sources": [{"url": "https://s.test:bad/a"}]},
            {"extra_sources": [{"url": "https://s.test/invalid path"}]},
            {"epg_urls": ["https://epg.test/invalid\tpath"]},
            {"epg": {"header_url": "https://epg.test/guide.xml?token=secret"}},
            {"_test_allow_private_network": True},
            {"stream_template": "https://s.test/{country}/{unknown}"},
            {"stream_template": "https://s.test/{country}/{country.missing}"},
            {"manifest_bytes": True},
            {"manifest_bytes": -1},
            {"probe_bytes": 4096, "manifest_bytes": 1024},
            {"manifest_bytes": 2097153},
            {"verify_selected_segments": "true"},
            {"verify_selected_segments": 1},
            {"segment_probe_bytes": True},
            {"segment_probe_bytes": 256},
            {"probe_bytes": 4096, "segment_probe_bytes": 8192},
            {"probe_user_agent": ""},
            {"probe_user_agent": "Agent\r\nX-Injected: 1"},
            {"probe_user_agent": 123},
            {"playback": {"quarantine_after": 0}},
            {"playback": {"quarantine_max": 0}},
        ]
        for value in cases:
            with self.subTest(value=value), self.assertRaises(ValueError):
                self.load(value)

    def test_playback_quarantine_is_configurable(self):
        settings = self.load({"playback": {"quarantine_after": 5, "quarantine_max": 100}})
        self.assertEqual(settings.playback.quarantine_after, 5)
        self.assertEqual(settings.playback.quarantine_max, 100)
        defaults = self.load({})
        self.assertEqual(defaults.playback.quarantine_after, 3)

    def test_probe_user_agent_is_configurable(self):
        settings = self.load({"probe_user_agent": "CustomAgent/2.0"})
        self.assertEqual(settings.probe_user_agent, "CustomAgent/2.0")
        defaults = self.load({})
        self.assertIn("playlist-bot", defaults.probe_user_agent)

    def test_manual_only_config(self):
        self.assertFalse(self.load({"stream_template": "", "extra_sources": []}).sources())


class ClassificationTests(unittest.TestCase):
    def setUp(self):
        self.overrides = load_overrides(ROOT / "overrides.json")
        self.source = Source("https://source.test/us", country="us")

    def prepare(self, item, source=None, manual=False, excludes=(set(), set())):
        return prepare_channels(
            render_m3u([item]), source or self.source, settings(), self.overrides, excludes, manual
        )

    def test_express_is_never_persian_press(self):
        self.assertNotEqual(classify("Super Express TV", "pl"), g.FA_NEWS)
        self.assertEqual(classify("Super Express TV", "pl", "pl", "News"), g.WORLD_NEWS)
        result = self.prepare(
            channel(name="Super Express TV", tvg_id="SuperExpressTV.pl@HD", group=g.FA_NEWS),
            manual=True,
        )
        self.assertEqual(result[0].group, g.WORLD_NEWS)

    def test_movie_name_precedes_generic_hits_keyword(self):
        self.assertEqual(classify("Cinemax Hits (1080p)", "us"), g.MOV_EN)
        self.assertEqual(classify("Example Hits", "us", category="Movies"), g.MOV_EN)
        self.assertEqual(classify("Classic Rock", "us"), g.MUS_ROCK)

    def test_language_is_not_inferred_from_iranian_country_alone(self):
        self.assertEqual(classify("Press TV", "ir"), g.EN_NEWS)
        self.assertNotEqual(classify("Unspecified Channel", "ir"), g.FA_TV)
        self.assertEqual(classify("Iran International", "uk"), g.FA_NEWS)
        self.assertEqual(classify("Example News", "us", "Spanish"), g.WORLD_NEWS)
        self.assertEqual(classify("IRIB 1", "ir", "English"), g.ENT_ME)

    def test_real_tvg_country_beats_allowed_source_country(self):
        self.assertFalse(self.prepare(channel(tvg_id="Example.in@HD")))
        result = self.prepare(channel(tvg_id="Example.gb@HD"))
        self.assertEqual(result[0].attrs["tvg-country"], "uk")

    def test_unknown_country_is_opt_in(self):
        item = channel(tvg_id="")
        self.assertFalse(self.prepare(item, Source("https://s.test/mixed")))
        self.assertEqual(
            len(self.prepare(item, Source("https://s.test/mixed", allow_unknown_country=True))), 1
        )

    def test_manual_groups_preserved_unless_overridden(self):
        item = channel(group="گروه دلخواه")
        self.assertEqual(self.prepare(item, manual=True)[0].group, "گروه دلخواه")
        item = channel(name="Wrong", tvg_id="CinemaxHits.us@East", group=g.MUS_EN)
        self.assertEqual(self.prepare(item, manual=True)[0].group, g.MOV_EN)

    def test_source_language_and_explicit_metadata(self):
        source = Source("https://s.test/farsi", language="fa", allow_unknown_country=True)
        self.assertEqual(
            self.prepare(channel(tvg_id="", name="Example News"), source)[0].group, g.FA_NEWS
        )
        english = channel(name="Example News").with_attribute("tvg-language", "English")
        self.assertEqual(self.prepare(english, source)[0].group, g.EN_NEWS)

    def test_excludes_match_partial_names_and_exact_urls(self):
        item = channel(name="My CHANNEL")
        self.assertFalse(self.prepare(item, excludes=({"channel"}, set())))
        self.assertFalse(self.prepare(item, excludes=(set(), {item.url})))
        self.assertFalse(self.prepare(channel(name="Bollywood TV")))

    def test_disabled_and_renamed_overrides(self):
        self.overrides["channels"]["example.us"] = {"disabled": True}
        self.assertFalse(self.prepare(channel()))
        self.overrides["channels"]["example.us"] = {
            "name": "New Name",
            "group": "Custom",
            "language": "en",
        }
        item = self.prepare(channel())[0]
        self.assertEqual((item.name, item.group), ("New Name", "Custom"))
        self.assertFalse(self.prepare(channel(), excludes=({"new name"}, set())))

    def test_specific_variant_override_beats_base_id_override(self):
        from iptv_builder.classification import override_for

        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "overrides.json"
            path.write_text(
                json.dumps(
                    {
                        "channels": {
                            "Example.gb": {"group": "Base"},
                            "Example.gb@HD": {"group": "HD only"},
                        }
                    }
                ),
                encoding="utf-8",
            )
            overrides = load_overrides(path)
            self.assertEqual(
                override_for(channel(tvg_id="Example.uk@HD"), overrides)["group"], "HD only"
            )
            self.assertEqual(
                override_for(channel(tvg_id="Example.uk@SD"), overrides)["group"], "Base"
            )

    def test_non_english_music_is_not_labeled_english_from_country(self):
        self.assertEqual(classify("Example Music", "us", "es"), g.MUS_OTHER)

    def test_override_validation_and_exclude_loading(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "override.json"
            for data in (
                {"bad": {}},
                {"channels": {"X": {"disabled": "yes"}}},
                {"channels": {"X": {"group": 'bad"group'}}},
                {"channels": []},
            ):
                path.write_text(json.dumps(data), encoding="utf-8")
                with self.assertRaises(ValueError):
                    load_overrides(path)
            path.write_text("# comment\nMy Channel\nhttps://s.test/live\n", encoding="utf-8")
            self.assertEqual(load_excludes(path), ({"my channel"}, {"https://s.test/live"}))
