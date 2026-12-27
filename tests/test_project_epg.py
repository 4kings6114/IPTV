"""Project guide: conservative ID matching, filtering, source failures and guards."""

import gzip
import hashlib
import tempfile
import unittest
import xml.etree.ElementTree as ET
from datetime import datetime, timezone
from pathlib import Path

from iptv_builder.m3u import canonical_xmltv_ids
from iptv_builder.project_epg import SOURCES, create, split_xmltv_by_day
from tools.compare_epg import compare

NOW = datetime(2026, 11, 29, 12, tzinfo=timezone.utc)


def guide(*ids):
    root = ET.Element("tv")
    for identifier in ids:
        ch = ET.SubElement(root, "channel", {"id": identifier})
        ET.SubElement(ch, "display-name").text = identifier
        p = ET.SubElement(
            root,
            "programme",
            {
                "channel": identifier,
                "start": "20261129110000 +0000",
                "stop": "20261129130000 +0000",
            },
        )
        ET.SubElement(p, "title").text = "Real schedule"
    # XMLTV normally declares all channels before programmes.
    root[:] = sorted(root, key=lambda item: item.tag != "channel")
    return ET.tostring(root, encoding="utf-8")


class ProjectEPGTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.p = Path(self.tmp.name)
        self.main = self.p / "main.m3u"
        self.indian = self.p / "in.m3u"
        self.main.write_text(
            '#EXTM3U\n#EXTINF:-1 tvg-id="A.us@HD",A\nhttps://a.test/x\n#EXTINF:-1 tvg-id="B.us@East",B\nhttps://b.test/x\n#EXTINF:-1 tvg-id="123" x-original-tvg-id="C.de@SD",C\nhttps://c.test/x\n'
        )
        self.indian.write_text('#EXTM3U\n#EXTINF:-1 tvg-id="Film.in",Film\nhttps://in.test/x\n')
        self.paths = {"main": self.main, "indian": self.indian}
        self.out = self.p / "output"

    def generate(self, inputs):
        def fetch(url, path):
            body = inputs[url]
            if isinstance(body, Exception):
                raise body
            path.write_bytes(body)

        return create(self.paths, self.out, inputs.keys(), NOW, fetch)

    def test_exact_quality_variants_alias_and_regional_safety(self):
        body = guide("A.us@SD", "B.us@West", "C.de", "Film.in@SD", "Other.in")
        report = self.generate({"one": gzip.compress(body)})
        self.assertEqual(report["covered"], 3)
        self.assertEqual(
            report["sha256"], hashlib.sha256((self.out / "guide.xml.gz").read_bytes()).hexdigest()
        )
        self.assertEqual(report["playlists"]["main"]["covered"], 2)
        self.assertEqual(report["playlists"]["indian"]["covered"], 1)
        root = ET.fromstring(gzip.decompress((self.out / "guide.xml.gz").read_bytes()))
        ids = {e.get("id") for e in root.findall("channel")}
        self.assertEqual(ids, {"A.us@HD", "123", "Film.in"})
        self.assertEqual({e.get("channel") for e in root.findall("programme")}, ids)

    def test_source_priority_and_resolution_duplicate_does_not_duplicate_programmes(self):
        report = self.generate(
            {"one": guide("A.us@SD", "A.us@HD"), "two": guide("A.us@HD", "Film.in")}
        )
        root = ET.fromstring(gzip.decompress((self.out / "guide.xml.gz").read_bytes()))
        self.assertEqual(
            len([x for x in root.findall("programme") if x.get("channel") == "A.us@HD"]), 1
        )
        self.assertEqual(report["covered"], 2)

    def test_failed_or_stale_source_and_mass_drop_preserve_previous_guide(self):
        self.generate({"ok": guide("A.us@HD", "C.de", "Film.in")})
        before = (self.out / "guide.xml.gz").read_bytes()
        for inputs in (
            {"invalid": b"<tv>broken"},
            {"failure": OSError()},
            {"small": guide("Film.in")},
        ):
            with self.assertRaises(ValueError):
                self.generate(inputs)
            self.assertEqual((self.out / "guide.xml.gz").read_bytes(), before)

    def test_dtd_and_external_entity_rejected(self):
        with self.assertRaises(ValueError):
            self.generate({"unsafe": b'<!DOCTYPE tv [<!ENTITY x "evil">]><tv></tv>'})
        self.assertFalse((self.out / "guide.xml.gz").exists())

    def test_orphan_and_stale_programmes_are_not_published(self):
        body = b'<tv><channel id="Film.in"/><programme channel="Film.in" start="202611270900 +0000" stop="202611271000 +0000"><title>old</title></programme><programme channel="A.us@HD" start="202611291100 +0000" stop="202611291300 +0000"><title>orphan</title></programme></tv>'
        with self.assertRaises(ValueError):
            self.generate({"stale": body})

    def test_comparison_reuses_identical_data_and_measures_added_coverage(self):
        bodies = {"base": guide("A.us@HD"), "extra": guide("C.de@SD", "Film.in")}
        calls = []

        def fetch(url, path):
            calls.append(url)
            path.write_bytes(bodies[url])

        result = compare(self.paths, self.out, ["base"], ["extra"], fetch=fetch, now=NOW)
        self.assertEqual(calls, ["base", "extra"])
        self.assertEqual(result["playlists"]["main"]["before"], 1)
        self.assertEqual(result["playlists"]["main"]["after"], 2)
        self.assertEqual(result["playlists"]["indian"]["added"], 1)
        self.assertEqual(result["candidates"][0]["channels"], 2)
        self.assertFalse((self.out / "guide.xml.gz").exists())

    def test_comparison_reuses_failed_source_outcome_for_fair_baseline(self):
        calls = []

        def fetch(url, path):
            calls.append(url)
            if url == "unavailable":
                raise OSError("temporary outage")
            path.write_bytes(guide("A.us@HD" if url == "base" else "Film.in"))

        result = compare(
            self.paths, self.out, ["unavailable", "base"], ["extra"], fetch=fetch, now=NOW
        )
        self.assertEqual(calls.count("unavailable"), 1)
        self.assertEqual(result["playlists"]["main"]["before"], 1)
        self.assertEqual(result["playlists"]["indian"]["added"], 1)

    def test_real_sample_can_be_processed_without_network(self):
        # gzip support and a source error can coexist without inventing data.
        report = self.generate({"bad": OSError(), "good": gzip.compress(guide("Film.in"))})
        self.assertEqual([x["status"] for x in report["sources"]], ["failed", "ok"])
        self.assertEqual(report["playlists"]["indian"]["covered"], 1)

    def test_split_xmltv_by_day_buckets_programmes_by_utc_start(self):
        text = (
            '<?xml version="1.0" encoding="UTF-8"?>\n'
            '<tv generator-info-name="IPTV Project EPG">\n'
            '<channel id="One"><display-name>One</display-name></channel>\n'
            '<programme start="20261226120000 +0000" channel="One"><title>Midday</title></programme>\n'
            '<programme start="20261226230000 -0500" channel="One"><title>LateShow</title></programme>\n'
            '<programme start="20261227010000 +0000" channel="One"><title>Night</title></programme>\n'
            '<programme channel="One"><title>Undated</title></programme>\n'
            "</tv>\n"
        )
        days = split_xmltv_by_day(text)
        self.assertEqual(sorted(days), ["2026-12-26", "2026-12-27"])
        for xml_text in days.values():
            document = ET.fromstring(xml_text)
            self.assertEqual([c.get("id") for c in document.findall("channel")], ["One"])

        # 23:00 at -0500 is 04:00 UTC on the next day; the undated programme
        # is kept in every day file so clients never lose it.
        titles26 = [p.findtext("title") for p in ET.fromstring(days["2026-12-26"]).findall("programme")]
        self.assertEqual(titles26, ["Midday", "Undated"])
        titles27 = [p.findtext("title") for p in ET.fromstring(days["2026-12-27"]).findall("programme")]
        self.assertEqual(titles27, ["LateShow", "Night", "Undated"])

    def test_split_xmltv_by_day_without_programmes_returns_empty(self):
        self.assertEqual(split_xmltv_by_day("<tv></tv>"), {})

    def test_sources_are_unique_https_urls(self):
        self.assertEqual(len(SOURCES), len(set(SOURCES)))
        self.assertTrue(all(url.startswith("https://") for url in SOURCES))
        self.assertGreaterEqual(len(SOURCES), 99)

    def test_canonical_xmltv_ids_punctuation_country_variants_and_us_affiliates(self):
        def keyset(identifier, *, source=False):
            return {k for k, _ in canonical_xmltv_ids(identifier, allow_source_suffix=source)}

        # Punctuation, diacritics, duplicated country code, and country alias folding.
        self.assertIn("discoverychannel.it", keyset("Discovery.Channel.it.it", source=True))
        self.assertIn("filmplus.hu", keyset("Film+.hu"))
        self.assertIn("bbcnews.uk", keyset("BBC.News.gb", source=True))
        self.assertIn("espn.us", keyset("ESPN.HD.us2", source=True))
        # Unseparated trailing quality only strips on sources with stem length >= 4.
        self.assertIn("globonews.br", keyset("GloboNewsHD.br", source=True))
        self.assertNotIn("globonews.br", keyset("GloboNewsHD.br", source=False))
        self.assertNotIn("tv.de", keyset("TVHD.de", source=True))
        # Explicit @Country[HD] cross-country feeds map to target country only.
        hu = keyset("Eurosport1.fr@Hungary")
        self.assertIn("eurosport1.hu", hu)
        self.assertNotIn("eurosport1.fr", hu)
        self.assertNotIn("eurosport1.ro", hu)
        self.assertIn("bbcnews.uk", keyset("BBCNews.uk@UKHD"))
        # Quality-suffixed regional feeds keep their region and never collapse to base.
        east_hd = keyset("Galavision.us@EastHD")
        self.assertIn("galavision@east.us", east_hd)
        self.assertNotIn("galavision.us", east_hd)
        self.assertNotIn("example.us", keyset("Example.us@East"))
        # US FCC affiliate matching requires network + primary callsign; rejects DT2+ and city names.
        self.assertTrue(keyset("ABC.us@KEROTV") & keyset("ABCKEROBakersfieldCA.us", source=True))
        self.assertTrue(keyset("ABC.us@WSBTV") & keyset("ABCWSBAtlantaGA.us", source=True))
        self.assertTrue(keyset("3TV.us@KTVK") & keyset("3TVKTVKPhoenixAZ.us", source=True))
        self.assertFalse(keyset("ABC.us@KECY") & keyset("ABCKECYDT2YumaAZ.us", source=True))
        self.assertFalse(keyset("Newsmax2.us@KPVMLD") & keyset("OANPlus.us@KPVMLD"))
        self.assertNotIn("abc@kan.us", keyset("ABCKansasCityMO.us", source=True))
        self.assertEqual(keyset("ABCWestCoastCA.us", source=True), {"abcwestcoastca.us"})

    def test_project_epg_canonical_matching_and_tier_priority(self):
        self.main.write_text(
            "#EXTM3U\n"
            '#EXTINF:-1 tvg-id="DiscoveryChannel.it",Discovery\nhttps://a.test/1\n'
            '#EXTINF:-1 tvg-id="Eurosport1.fr@Hungary",Eurosport HU\nhttps://a.test/2\n'
            '#EXTINF:-1 tvg-id="ABC.us@KGTV",ABC KGTV\nhttps://a.test/3\n'
            '#EXTINF:-1 tvg-id="GloboNews.br@SD",GloboNews\nhttps://a.test/4\n'
            '#EXTINF:-1 tvg-id="Galavision.us@EastHD",Galavision East\nhttps://a.test/5\n'
            '#EXTINF:-1 tvg-id="Eurosport1.fr@Romania",Eurosport RO\nhttps://a.test/6\n'
            '#EXTINF:-1 tvg-id="Example.us@West",Example West\nhttps://a.test/7\n'
        )

        root = ET.Element("tv")
        for cid, title in (
            ("Discovery.Channel.HD.it", "HD stripped tier"),
            ("Discovery.Channel.it", "Non-quality canonical tier"),
            ("Eurosport1.hu", "Hungary schedule"),
            ("Eurosport1.fr", "France schedule"),
            ("ABCKGTVSanDiegoCA.us", "San Diego ABC"),
            ("GloboNewsHD.br", "GloboNews live"),
            ("Galavision.us@East", "Galavision East live"),
            ("Example.us", "Base only"),
        ):
            ch = ET.SubElement(root, "channel", {"id": cid})
            ET.SubElement(ch, "display-name").text = cid
            p = ET.SubElement(
                root,
                "programme",
                {
                    "channel": cid,
                    "start": "20261129110000 +0000",
                    "stop": "20261129130000 +0000",
                },
            )
            ET.SubElement(p, "title").text = title
        root[:] = sorted(root, key=lambda item: item.tag != "channel")
        report = self.generate({"one": ET.tostring(root, encoding="utf-8")})
        self.assertEqual(report["playlists"]["main"]["covered"], 5)
        out = ET.fromstring(gzip.decompress((self.out / "guide.xml.gz").read_bytes()))
        titles = {p.get("channel"): p.findtext("title") for p in out.findall("programme")}
        self.assertEqual(titles["DiscoveryChannel.it"], "Non-quality canonical tier")
        self.assertEqual(titles["Eurosport1.fr@Hungary"], "Hungary schedule")
        self.assertEqual(titles["ABC.us@KGTV"], "San Diego ABC")
        self.assertEqual(titles["GloboNews.br@SD"], "GloboNews live")
        self.assertEqual(titles["Galavision.us@EastHD"], "Galavision East live")
        self.assertNotIn("Eurosport1.fr@Romania", titles)
        self.assertNotIn("Example.us@West", titles)

    def test_source_scoped_irib_aliases_only_apply_to_registered_source(self):
        self.main.write_text(
            "#EXTM3U\n"
            '#EXTINF:-1 tvg-id="IRIB1.ir",IRIB 1\nhttps://a.test/1\n'
            '#EXTINF:-1 tvg-id="VarzeshTV.ir",Varzesh\nhttps://a.test/2\n',
            encoding="utf-8",
        )
        root = ET.Element("tv")
        for cid, title in (("tv1", "Khabar 21"), ("varzesh", "Live Match")):
            ET.SubElement(root, "channel", {"id": cid})
            p = ET.SubElement(
                root,
                "programme",
                {"channel": cid, "start": "20261129110000 +0000", "stop": "20261129130000 +0000"},
            )
            ET.SubElement(p, "title").text = title
        root[:] = sorted(root, key=lambda item: item.tag != "channel")
        payload = ET.tostring(root, encoding="utf-8")

        irib_url = "https://raw.githubusercontent.com/kgkaku/IRIB-Live-Channels-Playlist/main/epg.xml"
        self.assertIn(irib_url, SOURCES)

        # Unrelated URL must NOT alias bare "tv1"
        with self.assertRaises(ValueError):
            self.generate({"https://other.test/epg.xml": payload})

        # Registered Telewebion/IRIB feed rewrites channel attr to exact target tvg-id
        report = self.generate({irib_url: payload})
        self.assertEqual(report["playlists"]["main"]["covered"], 2)
        out = ET.fromstring(gzip.decompress((self.out / "guide.xml.gz").read_bytes()))
        titles = {p.get("channel"): p.findtext("title") for p in out.findall("programme")}
        self.assertEqual(titles, {"IRIB1.ir": "Khabar 21", "VarzeshTV.ir": "Live Match"})


if __name__ == "__main__":
    unittest.main()
