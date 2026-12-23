import gzip
import json
import tempfile
import unittest
from dataclasses import replace
from datetime import datetime, timedelta, timezone
from pathlib import Path
from unittest.mock import patch
from urllib.error import HTTPError, URLError

from iptv_builder import catalog as g
from iptv_builder.classification import prepare_channels
from iptv_builder.config import EPGOptions, MetadataOptions, Source
from iptv_builder.epg import (
    load_aliases,
    load_source_aliases,
    parse_xmltv,
    validate_epg,
    xmltv_time,
)
from iptv_builder.m3u import parse, render_m3u
from iptv_builder.metadata import ReferenceCatalog, load_metadata, parse_metadata
from iptv_builder.resources import Resource, fetch_resource, resource_path
from iptv_builder.storage import atomic_write, json_text
from tests.helpers import ROOT, Response, channel, settings

NOW = datetime(2026, 11, 10, 12, tzinfo=timezone.utc)


def xmltv(identifier="guide.one", start=NOW - timedelta(hours=1), stop=NOW + timedelta(hours=2)):
    return (
        f'<tv><channel id="{identifier}"><display-name>Example</display-name></channel>'
        f'<programme channel="{identifier}" start="{start:%Y%m%d%H%M%S %z}" stop="{stop:%Y%m%d%H%M%S %z}"><title>Show</title></programme></tv>'
    ).encode()


class ResourceTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.config = settings(source_attempts=2)
        self.url = "https://resource.test/catalog.json"

    def fetch(self, **options):
        return fetch_resource(
            self.url,
            "test",
            self.config,
            self.root,
            lambda body: {"schema_version": 1, "items": json.loads(body)},
            options.get("max_bytes", 512),
            options.get("cache_hours", 24),
            options.get("refresh_hours", 0),
        )

    @patch("iptv_builder.resources.urlopen")
    def test_gzip_expansion_and_valid_cache_fallback(self, opened):
        opened.return_value = Response(gzip.compress(b'["hello"]'))
        first = self.fetch()
        self.assertEqual(first.status, "fresh")
        self.assertEqual(first.value["items"], ["hello"])
        before = resource_path(self.root, "test", self.url).read_bytes()
        opened.side_effect = URLError("offline")
        second = self.fetch()
        self.assertEqual(second.status, "cached")
        self.assertTrue(second.error)
        self.assertEqual(resource_path(self.root, "test", self.url).read_bytes(), before)

    @patch("iptv_builder.resources.urlopen")
    def test_warm_cache_can_skip_network_but_expired_and_future_caches_cannot(self, opened):
        opened.return_value = Response(b"[]")
        self.fetch()
        opened.reset_mock()
        self.assertEqual(self.fetch(refresh_hours=12).status, "cached")
        opened.assert_not_called()
        path = resource_path(self.root, "test", self.url)
        for fetched in (NOW - timedelta(days=999), datetime.now(timezone.utc) + timedelta(days=1)):
            atomic_write(
                path,
                json_text(
                    {
                        "url": self.url,
                        "value": {"schema_version": 1},
                        "fetched_at": fetched.isoformat(),
                    }
                ),
            )
            opened.side_effect = URLError("offline")
            self.assertEqual(self.fetch().status, "failed")

    @patch("iptv_builder.resources.urlopen")
    def test_malformed_truncated_gzip_and_oversized_data_never_replace_cache(self, opened):
        for body in (b"not json", b"x" * 513, gzip.compress(b" " * 1024), b"\x1f\x8bbroken"):
            with self.subTest(body=body[:15]):
                opened.side_effect = None
                opened.return_value = Response(body)
                result = self.fetch()
                self.assertEqual(result.status, "failed")
                self.assertFalse(resource_path(self.root, "test", self.url).exists())

    @patch("iptv_builder.resources.urlopen")
    def test_non_http_resources_are_rejected_without_network(self, opened):
        result = fetch_resource(
            "file:///etc/passwd", "test", self.config, self.root, parse_xmltv, 512, 24
        )
        self.assertEqual(result.status, "failed")
        opened.assert_not_called()


class MetadataTests(unittest.TestCase):
    def catalog(self):
        catalog = ReferenceCatalog()
        for records in (
            [
                {
                    "id": "Example.us",
                    "name": "Canonical News",
                    "country": "US",
                    "categories": ["news"],
                }
            ],
            [{"channel": "Example.us", "id": "HD", "languages": ["eng"], "is_main": True}],
            [
                {
                    "channel": "Example.us",
                    "feed": None,
                    "in_use": True,
                    "url": "https://logos.test/example.png",
                }
            ],
        ):
            catalog.add(Resource("fixture", parse_metadata(json.dumps(records).encode()), "fresh"))
        return catalog

    def test_reference_enriches_name_logo_language_category_and_preserves_quality_identity(self):
        item = channel(name="Wrong Music (720p)")
        result = prepare_channels(
            render_m3u([item]),
            Source("source"),
            settings(),
            {"channels": {}, "names": {}},
            (set(), set()),
            reference=self.catalog(),
        )[0]
        self.assertEqual(result.identity, item.identity)
        self.assertEqual(result.name, "Canonical News (720p)")
        self.assertEqual(result.attrs["tvg-logo"], "https://logos.test/example.png")
        self.assertEqual(result.attrs["tvg-language"], "en")
        self.assertEqual(result.group, g.EN_NEWS)

    def test_manual_names_groups_and_explicit_corrections_win_over_reference(self):
        item = channel(name="My Name", group="My Group")
        result = prepare_channels(
            render_m3u([item]),
            Source("manual"),
            settings(),
            {"channels": {}, "names": {}},
            (set(), set()),
            manual=True,
            reference=self.catalog(),
        )[0]
        self.assertEqual((result.name, result.group), ("My Name", "My Group"))
        overrides = {
            "channels": {
                "example.us": {
                    "name": "Override",
                    "language": "fa",
                    "group": "Custom",
                    "logo": "https://mine.test/logo.png",
                }
            },
            "names": {},
        }
        result = prepare_channels(
            render_m3u([item]),
            Source("source"),
            settings(),
            overrides,
            (set(), set()),
            reference=self.catalog(),
        )[0]
        self.assertEqual(
            (result.name, result.group, result.attrs["tvg-language"]), ("Override", "Custom", "fa")
        )
        self.assertEqual(result.attrs["tvg-logo"], "https://mine.test/logo.png")

    def test_names_are_not_guessed_and_ambiguous_matches_are_reported(self):
        catalog = self.catalog()
        catalog.add(
            Resource(
                "fixture",
                parse_metadata(
                    json.dumps(
                        [{"id": "Other.us", "name": "Canonical News", "country": "US"}]
                    ).encode()
                ),
                "fresh",
            )
        )
        unknown = channel(name="Canonical News", tvg_id="").with_attribute("tvg-country", "us")
        self.assertEqual(catalog.lookup(unknown), {})
        self.assertEqual(catalog.summary([unknown])["ambiguous"], 1)
        self.assertEqual(catalog.summary([unknown])["without_id"], 1)

    def test_regional_feed_does_not_inherit_ambiguous_languages(self):
        catalog = self.catalog()
        catalog.add(
            Resource(
                "fixture",
                parse_metadata(
                    json.dumps(
                        [{"channel": "Example.us", "id": "West", "languages": ["spa"]}]
                    ).encode()
                ),
                "fresh",
            )
        )
        self.assertEqual(catalog.lookup(channel(tvg_id="Example.us@West"))["language"], "spa")
        self.assertEqual(catalog.lookup(channel(tvg_id="Example.us@Unknown"))["language"], "")

    def test_quality_alias_can_use_the_single_main_feed_logo_without_guessing_other_regions(self):
        catalog = self.catalog()
        catalog.feeds["example.us"] = [{"id": "Main", "languages": ["eng"], "is_main": True}]
        catalog.logos["example.us"] = [
            {"feed": "Main", "url": "https://logos.test/main.png", "in_use": True}
        ]
        self.assertEqual(catalog.lookup(channel())["logo"], "https://logos.test/main.png")
        self.assertEqual(catalog.lookup(channel(tvg_id="Example.us@East"))["logo"], "")

    def test_local_reference_validation_and_offline_metadata_configuration(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            config = settings(metadata=MetadataOptions(file="reference.json"))
            with self.assertRaises(ValueError):
                load_metadata(config, root, root)
            (root / "reference.json").write_text(
                '[{"id":"Example.us","name":"Example","country":"US"}]'
            )
            self.assertEqual(len(load_metadata(config, root, root).channels), 1)
        for body in (b"{}", b"[]", b"[{}]", b"not json"):
            with self.assertRaises(ValueError):
                parse_metadata(body)


class EPGTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.config = settings(
            epg_urls=("https://guide.test/tv.xml.gz",),
            epg=EPGOptions(enabled=True),
            source_attempts=1,
        )

    @patch("iptv_builder.resources.urlopen")
    def test_gzip_alias_rewrite_preserves_identity_over_round_trip_and_overrides(self, opened):
        opened.return_value = Response(gzip.compress(xmltv()))
        (self.root / "epg_aliases.json").write_text('{"channels":{"Example.us":"guide.one"}}')
        item = channel()
        final, urls, report, coverage = validate_epg(self.config, [item], self.root, self.root, NOW)
        self.assertEqual(final[0].attrs["tvg-id"], "guide.one")
        self.assertEqual(final[0].channel_id, item.channel_id)
        self.assertEqual(parse(render_m3u(final))[0].identity, item.identity)
        self.assertEqual(urls, self.config.epg_urls)
        self.assertEqual(report["covered"], 1)
        self.assertEqual(coverage[item.identity], "covered")
        overrides = {"channels": {"example.us": {"group": "Override"}}, "names": {}}
        reparsed = prepare_channels(
            render_m3u(final), Source("previous"), self.config, overrides, (set(), set())
        )
        self.assertEqual(reparsed[0].group, "Override")
        # Neither the numeric guide ID nor the missing country suffix loses country policy.
        self.assertEqual(reparsed[0].attrs["tvg-country"], "us")

    @patch("iptv_builder.resources.urlopen")
    def test_stale_guide_is_reported_and_verified_only_headers_exclude_it(self, opened):
        opened.return_value = Response(
            xmltv(stop=NOW - timedelta(days=1), start=NOW - timedelta(days=2))
        )
        config = replace(self.config, epg=replace(self.config.epg, keep_unverified=False))
        item = channel(tvg_id="guide.one")
        final, urls, report, coverage = validate_epg(config, [item], self.root, self.root, NOW)
        self.assertFalse(urls)
        self.assertEqual(report["missing"], 1)
        self.assertEqual(coverage[item.identity], "stale")
        self.assertEqual(final[0].url, item.url)

    @patch("iptv_builder.resources.urlopen")
    def test_unavailable_guide_and_bad_alias_never_guess_by_name_or_break_streams(self, opened):
        opened.side_effect = URLError("offline")
        item = channel()
        final, urls, report, _ = validate_epg(self.config, [item], self.root, self.root, NOW)
        self.assertEqual(final, [item])
        self.assertEqual(urls, self.config.epg_urls)
        self.assertEqual(report["guides"][0]["status"], "failed")
        self.assertEqual(report["missing_channels"][0]["status"], "missing_id")

    @patch("iptv_builder.resources.urlopen")
    def test_regional_feed_never_silently_uses_base_channel_guide(self, opened):
        opened.return_value = Response(xmltv(identifier="Example.us"))
        item = channel(tvg_id="Example.us@East")
        final, _, report, _ = validate_epg(self.config, [item], self.root, self.root, NOW)
        self.assertEqual(final[0].attrs["tvg-id"], "Example.us@East")
        self.assertEqual(report["missing"], 1)

    @patch("iptv_builder.resources.urlopen")
    def test_canonical_fallback_matches_covered_id_over_empty_exact_declaration(self, opened):
        body = (
            b'<tv><channel id="DiscoveryChannel.it"/><channel id="Discovery.Channel.it"/>'
            b'<programme channel="Discovery.Channel.it" '
            b'start="20261110110000 +0000" stop="20261110130000 +0000"><title>Live</title></programme>'
            b"</tv>"
        )
        opened.return_value = Response(body)
        item = channel(tvg_id="DiscoveryChannel.it")
        final, _, report, coverage = validate_epg(self.config, [item], self.root, self.root, NOW)
        self.assertEqual(report["covered"], 1)
        self.assertEqual(coverage[item.identity], "covered")
        self.assertEqual(final[0].attrs["tvg-id"], "Discovery.Channel.it")
        self.assertEqual(final[0].attrs["x-original-tvg-id"], "DiscoveryChannel.it")

    @patch("iptv_builder.resources.urlopen")
    def test_quality_specific_alias_normalizes_gb_uk_without_merging_regional_ids(self, opened):
        opened.return_value = Response(xmltv())
        (self.root / "epg_aliases.json").write_text('{"channels":{"Example.gb@HD":"guide.one"}}')
        item = channel(tvg_id="Example.uk@HD")
        final, _, report, _ = validate_epg(self.config, [item], self.root, self.root, NOW)
        self.assertEqual(final[0].attrs["tvg-id"], "guide.one")
        self.assertEqual(report["covered"], 1)
        self.assertEqual(final[0].identity, item.identity)

    @patch("iptv_builder.resources.urlopen")
    def test_source_scoped_telewebion_aliases_cover_important_persian_channels(self, opened):
        source_url = (
            "https://raw.githubusercontent.com/kgkaku/IRIB-Live-Channels-Playlist/main/epg.xml"
        )
        source_aliases = load_source_aliases(ROOT / "epg_aliases.json")[source_url]
        canonical_ids = (
            "IRIB1.ir",
            "IRIB2.ir",
            "IRIB3.ir",
            "IRIB4.ir",
            "IRIBMostanad.ir",
            "IRIBUHD.ir",
            "IRINN.ir",
            "NamayeshTV.ir",
            "Nasim.ir",
            "OfoghTV.ir",
            "PooyaTV.ir",
            "SalamatTV.ir",
            "VarzeshTV.ir",
            "iFilmPersian.ir",
        )
        source_ids = {
            next(
                source_id for source_id, channel_id in source_aliases.items() if channel_id == item
            ): item
            for item in canonical_ids
        }
        body = ["<tv>"]
        for source_id in source_ids:
            body.append(
                f'<channel id="{source_id}"><display-name>{source_id}</display-name></channel>'
            )
            body.append(
                f'<programme channel="{source_id}" start="20261110110000 +0000" '
                'stop="20261110140000 +0000"><title>News</title></programme>'
            )
        body.append("</tv>")
        alias_path = self.root / "epg_aliases.json"
        alias_path.write_text((ROOT / "epg_aliases.json").read_text(encoding="utf-8"))
        config = replace(self.config, epg_urls=(source_url,))
        items = [channel(tvg_id=item) for item in canonical_ids]
        opened.return_value = Response("".join(body).encode(), url=source_url)
        final, _, report, coverage = validate_epg(config, items, self.root, self.root, NOW)
        self.assertEqual(report["covered"], len(canonical_ids))
        self.assertTrue(all(coverage[item.identity] == "covered" for item in items))
        self.assertTrue(
            all(row.identity == original.identity for row, original in zip(final, items))
        )

    @patch("iptv_builder.resources.urlopen")
    def test_source_scoped_alias_does_not_cross_match_an_unrelated_guide(self, opened):
        source_url = (
            "https://raw.githubusercontent.com/kgkaku/IRIB-Live-Channels-Playlist/main/epg.xml"
        )
        other_url = "https://other.example/guide.xml"
        alias_path = self.root / "epg_aliases.json"
        alias_path.write_text((ROOT / "epg_aliases.json").read_text(encoding="utf-8"))
        config = replace(self.config, epg_urls=(source_url, other_url))

        def guide_response(request, timeout):
            if request.full_url == source_url:
                return Response(xmltv(identifier="other"), url=source_url)
            if request.full_url == other_url:
                return Response(xmltv(identifier="tv1"), url=other_url)
            raise AssertionError("unexpected guide request")

        opened.side_effect = guide_response
        item = channel(tvg_id="IRIB1.ir")
        _, _, report, coverage = validate_epg(config, [item], self.root, self.root, NOW)
        self.assertEqual(report["covered"], 0)
        self.assertNotEqual(coverage[item.identity], "covered")

    @patch("iptv_builder.resources.urlopen")
    def test_past_and_far_future_programmes_do_not_fake_current_guide_coverage(self, opened):
        past = xmltv(start=NOW - timedelta(days=10), stop=NOW - timedelta(days=9))
        future = xmltv(start=NOW + timedelta(days=10), stop=NOW + timedelta(days=11))
        body = past.replace(b"</tv>", future.split(b"<programme", 1)[1].join([b"<programme", b""]))
        opened.return_value = Response(body)
        _, _, report, coverage = validate_epg(
            self.config, [channel(tvg_id="guide.one")], self.root, self.root, NOW
        )
        self.assertEqual(report["covered"], 0)
        self.assertEqual(coverage[channel(tvg_id="guide.one").identity], "future")

    def test_adjacent_programme_windows_are_compacted_but_gaps_are_preserved(self):
        from iptv_builder.epg import _coverage

        summary = parse_xmltv(
            b'<tv><channel id="one"/><programme channel="one" start="20261110110000 +0000" stop="20261110120000 +0000"/><programme channel="one" start="20261110120000 +0000" stop="20261110130000 +0000"/></tv>'
        )
        item = summary["channels"]["one"]
        self.assertEqual(len(item["windows"]), 1)
        self.assertEqual(item["count"], 2)
        self.assertEqual(_coverage(item, NOW, 24), "covered")

    def test_structural_validation_rejects_dtd_entity_and_non_xmltv(self):
        for body in (
            b"<html/>",
            b"<tv/>",
            b"<tv>",
            b'<!DOCTYPE tv [<!ENTITY x "xx">]><tv><channel id="x"/></tv>',
            "<!DOCTYPE tv><tv/>".encode("utf-16"),
        ):
            with self.subTest(body=body[:20]), self.assertRaises(ValueError):
                parse_xmltv(body)
        summary = parse_xmltv(
            b'<tv><channel id="one"/><programme channel="two" start="20261110120000 +0000" stop="20261110130000 +0000"/><programme channel="one" start="bad" stop="bad"/></tv>'
        )
        self.assertEqual(summary["orphan_programmes"], 1)
        self.assertEqual(summary["invalid_programmes"], 1)

    def test_timestamp_timezone_and_alias_validation(self):
        self.assertEqual(xmltv_time("20261110130000 +0100"), NOW)
        self.assertEqual(xmltv_time("202611101200Z"), NOW)
        for value in ("bad", "20261310120000 +0000", "20261110120000 +9900"):
            self.assertIsNone(xmltv_time(value))
        path = self.root / "aliases.json"
        self.assertEqual(load_aliases(path), {})
        for data in (
            [],
            {"channels": []},
            {"unknown": {}},
            {"channels": {"x": 'bad"id'}},
            {"channels": {"X": "one", "x": "two"}},
        ):
            path.write_text(json.dumps(data))
            with self.assertRaises(ValueError):
                load_aliases(path)

    @patch("iptv_builder.resources.urlopen")
    def test_disabled_epg_makes_no_network_requests(self, opened):
        result = validate_epg(settings(), [channel()], self.root, self.root)
        self.assertFalse(result[2]["enabled"])
        opened.assert_not_called()

    # Evidence-based display-name binding: covered guide names only, never
    # guesses, never regional feeds (covered by the @-guard test above).

    @staticmethod
    def _guide_body(*pairs):
        rows = ["<tv>"]
        for channel_id, display in pairs:
            rows.append(
                f'<channel id="{channel_id}"><display-name>{display}</display-name></channel>'
            )
            rows.append(
                f'<programme channel="{channel_id}" start="20261110110000 +0000" '
                'stop="20261110140000 +0000"><title>News</title></programme>'
            )
        rows.append("</tv>")
        return "".join(rows).encode()

    @patch("iptv_builder.resources.urlopen")
    def test_unique_display_name_binds_unknown_id_to_covered_guide(self, opened):
        opened.return_value = Response(self._guide_body(("guide.one", "Cool Channel HD")))
        item = channel(name="Cool Channel (720p)", tvg_id="cool.channel.us")
        config = replace(self.config, epg_urls=("https://fake.test/guide",))
        final, _, report, coverage = validate_epg(config, [item], self.root, self.root, NOW)
        self.assertEqual(coverage[item.identity], "covered")
        self.assertEqual(final[0].attrs["tvg-id"], "guide.one")
        self.assertEqual(final[0].attrs["x-original-tvg-id"], "cool.channel.us")
        self.assertEqual(report["name_matched"], 1)
        self.assertEqual(report["name_suggestions"], [])

    @patch("iptv_builder.resources.urlopen")
    def test_display_name_binding_refuses_country_mismatch(self, opened):
        opened.return_value = Response(self._guide_body(("guide.de", "Cool Channel")))
        item = channel(name="Cool Channel", tvg_id="cool.us").with_attribute("tvg-country", "us")
        config = replace(self.config, epg_urls=("https://fake.test/guide",))
        final, _, report, coverage = validate_epg(config, [item], self.root, self.root, NOW)
        self.assertNotEqual(coverage[item.identity], "covered")
        self.assertEqual(report["name_matched"], 0)
        self.assertEqual(final[0].attrs["tvg-id"], "cool.us")
        self.assertEqual(len(report["name_suggestions"]), 1)
        self.assertEqual(report["name_suggestions"][0]["candidates"], ["guide.de"])

    @patch("iptv_builder.resources.urlopen")
    def test_display_name_binding_country_narrows_ambiguous_names(self, opened):
        opened.return_value = Response(
            self._guide_body(("guide.us", "Twin Service"), ("guide.uk", "Twin Service"))
        )
        uk = channel(name="Twin Service", tvg_id="twin.a").with_attribute("tvg-country", "uk")
        bare = channel(name="Twin Service", tvg_id="twin.b")
        config = replace(self.config, epg_urls=("https://fake.test/guide",))
        final, _, report, coverage = validate_epg(config, [uk, bare], self.root, self.root, NOW)
        self.assertEqual(coverage[uk.identity], "covered")
        self.assertEqual(final[0].attrs["tvg-id"], "guide.uk")
        self.assertNotEqual(coverage[bare.identity], "covered")
        self.assertEqual(final[1].attrs["tvg-id"], "twin.b")
        self.assertEqual(report["name_matched"], 1)
        self.assertEqual(len(report["name_suggestions"]), 1)

    @patch("iptv_builder.resources.urlopen")
    def test_no_id_channel_gains_guide_id_from_unique_name(self, opened):
        opened.return_value = Response(self._guide_body(("guide.one", "Example")))
        item = channel(tvg_id="")
        config = replace(self.config, epg_urls=("https://fake.test/guide",))
        final, _, report, coverage = validate_epg(config, [item], self.root, self.root, NOW)
        self.assertEqual(coverage[item.identity], "covered")
        self.assertEqual(final[0].attrs["tvg-id"], "guide.one")
        self.assertNotIn("x-original-tvg-id", final[0].attrs)
        self.assertEqual(report["name_matched"], 1)

    @patch("iptv_builder.resources.urlopen")
    def test_source_suffix_playlist_ids_match_guides_in_id_space(self, opened):
        opened.return_value = Response(self._guide_body(("pbs.us", "PBS America")))
        item = channel(name="Totally Different", tvg_id="pbs.us.us")
        config = replace(self.config, epg_urls=("https://fake.test/guide",))
        final, _, report, coverage = validate_epg(config, [item], self.root, self.root, NOW)
        self.assertEqual(coverage[item.identity], "covered")
        self.assertEqual(final[0].attrs["tvg-id"], "pbs.us")
        self.assertEqual(final[0].attrs["x-original-tvg-id"], "pbs.us.us")
        self.assertEqual(report["name_matched"], 0)

    def test_summary_report_surfaces_name_binding_stats(self):
        from iptv_builder.builder import summary_report

        summary = summary_report(
            {
                "epg": {
                    "enabled": True,
                    "covered": 3,
                    "missing": 1,
                    "missing_channels": [],
                    "name_matched": 2,
                    "name_suggestions": [{}, {}],
                    "guides": [],
                },
                "channel_catalog": [],
                "personalization": {},
                "changes": {},
            }
        )
        self.assertEqual(summary["epg"]["name_matched"], 2)
        self.assertEqual(summary["epg"]["name_suggestions"], 2)


class StreamingXMLTVTests(unittest.TestCase):
    def test_streamed_gzip_can_exceed_old_expansion_limit_but_not_new_expanded_cap(self):
        import io

        from iptv_builder.epg import parse_xmltv_stream

        raw = xmltv().replace(b"</tv>", b"<!--" + b"padding " * 10000 + b"--></tv>")
        with (
            tempfile.TemporaryDirectory() as tmp,
            patch("iptv_builder.resources.urlopen") as opened,
        ):
            opened.return_value = Response(gzip.compress(raw))
            result = fetch_resource(
                "https://guide.test/big.gz",
                "stream",
                settings(source_attempts=1),
                Path(tmp),
                parse_xmltv,
                4096,
                24,
                stream_parser=lambda stream: parse_xmltv_stream(stream, 100000),
            )
            self.assertEqual(result.status, "fresh")
            self.assertEqual(result.value["channels"]["guide.one"]["count"], 1)
            self.assertEqual(result.value["channels"]["guide.one"]["names"], ["Example"])
            with self.assertRaisesRegex(ValueError, "Expanded"):
                parse_xmltv_stream(io.BytesIO(raw), 500)

    def test_split_declaration_and_invalid_utf8_are_rejected_before_parsing(self):
        import io

        from iptv_builder.epg import parse_xmltv_stream

        class Chunks(io.BytesIO):
            def read(self, size=-1):
                return super().read(min(3, size))

        for body in (
            b'<!DOCTYPE tv [<!ENTITY x "x">]><tv><channel id="x"/></tv>',
            b'<tv><channel id="x"/>\xff</tv>',
        ):
            with self.assertRaises(ValueError):
                parse_xmltv_stream(Chunks(body), 2048)


class ConditionalRequestTests(unittest.TestCase):
    """ETag/If-Modified-Since revalidation for cached optional resources."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.config = settings(source_attempts=1)
        self.url = "https://resource.test/guide.xml"

    def fetch(self):
        return fetch_resource(
            self.url,
            "test",
            self.config,
            self.root,
            lambda body: {"schema_version": 1, "items": json.loads(body)},
            4096,
            24,
            0,
        )

    def cache_file(self):
        return resource_path(self.root, "test", self.url)

    @patch("iptv_builder.resources.urlopen")
    def test_fresh_fetch_stores_validators_and_next_refresh_sends_them(self, opened):
        opened.return_value = Response(
            b'["v1"]',
            headers={"ETag": '"abc123"', "Last-Modified": "Wed, 21 Oct 2026 07:28:00 GMT"},
        )
        first = self.fetch()
        self.assertEqual(first.status, "fresh")
        stored = json.loads(self.cache_file().read_text(encoding="utf-8"))
        self.assertEqual(stored["etag"], '"abc123"')
        self.assertEqual(stored["last_modified"], "Wed, 21 Oct 2026 07:28:00 GMT")
        opened.reset_mock()
        opened.return_value = Response(b'["v1"]', headers={"ETag": '"abc123"'})
        second = self.fetch()  # refresh_hours=0 -> conditional revalidation
        self.assertEqual(second.status, "fresh")
        request = opened.call_args.args[0]
        self.assertEqual(request.get_header("If-none-match"), '"abc123"')
        self.assertEqual(request.get_header("If-modified-since"), "Wed, 21 Oct 2026 07:28:00 GMT")

    @patch("iptv_builder.resources.urlopen")
    def test_not_modified_renews_cache_without_reparsing(self, opened):
        opened.return_value = Response(b'["v1"]', headers={"ETag": '"abc123"'})
        self.fetch()
        before = json.loads(self.cache_file().read_text(encoding="utf-8"))
        opened.reset_mock()
        opened.side_effect = HTTPError(self.url, 304, "Not Modified", {}, None)
        second = self.fetch()
        self.assertEqual(second.status, "cached")
        self.assertEqual(second.value, {"schema_version": 1, "items": ["v1"]})
        after = json.loads(self.cache_file().read_text(encoding="utf-8"))
        self.assertEqual(after["value"], before["value"])
        self.assertEqual(after["etag"], '"abc123"')
        self.assertGreaterEqual(after["fetched_at"], before["fetched_at"])
        self.assertEqual(opened.call_count, 1)

    @patch("iptv_builder.resources.urlopen")
    def test_not_modified_without_a_cache_entry_fails_instead_of_inventing_data(self, opened):
        opened.side_effect = HTTPError(self.url, 304, "Not Modified", {}, None)
        result = self.fetch()
        self.assertEqual(result.status, "failed")
        self.assertEqual(result.error, "HTTP 304")

    @patch("iptv_builder.resources.urlopen")
    def test_changed_content_replaces_stored_validators(self, opened):
        opened.return_value = Response(b'["v1"]', headers={"ETag": '"v1"'})
        self.fetch()
        opened.reset_mock()
        opened.return_value = Response(b'["v2"]', headers={"ETag": '"v2"'})
        second = self.fetch()
        self.assertEqual(second.status, "fresh")
        stored = json.loads(self.cache_file().read_text(encoding="utf-8"))
        self.assertEqual(stored["etag"], '"v2"')
        self.assertEqual(second.value, {"schema_version": 1, "items": ["v2"]})
