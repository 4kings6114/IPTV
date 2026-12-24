"""Offline tests for the curated Persian EPG coverage additions (Roya TV).

Every mapping here is exact-id evidence, verified from GitHub Actions runners
on 2026-12-24 (probe runs 51563787285 / 51564753878 / 51565463531):

- ``https://iptv-epg.org/files/epg-ir.xml.gz`` exists and declares the exact
  playlist id ``RoyaTV.ir`` with fresh programmes;
- the Sepehr /channels/tv census lists uid ``rooyatv`` (id 194387, name رویا),
  the Persian feed of Roya TV that the playlists carry verbatim as RoyaTV.ir
  (iptv-org database: country IR, languages fas, Asia/Tehran).
"""

import gzip
import json
import tempfile
import unittest
import xml.etree.ElementTree as ET
from datetime import datetime, timedelta, timezone
from pathlib import Path
from unittest.mock import patch

from iptv_builder import sepehr_epg, telewebion_epg
from iptv_builder.config import EPGOptions
from iptv_builder.epg import validate_epg
from iptv_builder.project_epg import SOURCES
from tests.helpers import ROOT, Response, channel, settings

NOW = datetime(2026, 12, 24, 12, tzinfo=timezone.utc)
IR_GUIDE_URL = "https://iptv-epg.org/files/epg-ir.xml.gz"
ROYA_ID = "RoyaTV.ir"


def guide_xmltv(channel_id, now=NOW, display="Roya TV"):
    start, stop = now - timedelta(hours=1), now + timedelta(hours=3)
    return (
        f'<?xml version="1.0" encoding="UTF-8"?><tv>'
        f'<channel id="{channel_id}"><display-name>{display}</display-name></channel>'
        f'<programme channel="{channel_id}" '
        f'start="{start:%Y%m%d%H%M%S} +0000" stop="{stop:%Y%m%d%H%M%S} +0000">'
        f"<title>برنامهٔ رویا</title></programme></tv>"
    ).encode()


class ConfigContractTests(unittest.TestCase):
    def test_ir_guide_is_configured_in_both_guide_paths_exactly_once(self):
        cfg = json.loads((ROOT / "config.json").read_text(encoding="utf-8"))
        urls = cfg["epg_urls"]
        self.assertEqual(urls.count(IR_GUIDE_URL), 1)
        self.assertTrue(IR_GUIDE_URL.startswith("https://"))
        self.assertIn(IR_GUIDE_URL, SOURCES)
        self.assertEqual(SOURCES.count(IR_GUIDE_URL), 1)
        self.assertEqual(len(SOURCES), len(set(SOURCES)))
        self.assertTrue(cfg["epg"]["enabled"])


class TableContractTests(unittest.TestCase):
    def test_rooyatv_exact_entries_join_the_verified_census_and_playlist_id(self):
        self.assertEqual(telewebion_epg.TELEWEBION_IRIB_ALIASES.get("rooyatv"), ROYA_ID)
        self.assertEqual(sepehr_epg.SEPEHR_CHANNEL_IDS.get("rooyatv"), 194387)
        self.assertIsInstance(sepehr_epg.SEPEHR_CHANNEL_IDS["rooyatv"], int)
        # The canonical id the tables emit is the playlist's own exact id.
        self.assertTrue(ROYA_ID.endswith(".ir"))
        self.assertNotIn("@", ROYA_ID)


class LiveSourceEmitTests(unittest.TestCase):
    def test_sepehr_live_source_emits_roya_under_the_exact_playlist_id(self):
        calls = []

        def fake_api(channel_id, date_str):
            calls.append(channel_id)
            return [
                {
                    "title": "برنامهٔ رویا",
                    "start": int(NOW.timestamp() * 1000),
                    "duration": 60,
                }
            ]

        with patch.object(sepehr_epg, "_api_json", side_effect=fake_api):
            xml = sepehr_epg.xmltv({ROYA_ID}, NOW, telewebion_epg.TELEWEBION_IRIB_ALIASES)
        self.assertTrue(calls and all(cid == 194387 for cid in calls))
        root = ET.fromstring(xml)
        declared = [c.get("id") for c in root.findall("channel")]
        self.assertEqual(declared, [ROYA_ID])  # exact id, nothing invented
        programmes = root.findall("programme")
        self.assertTrue(programmes)
        self.assertTrue(all(p.get("channel") == ROYA_ID for p in programmes))

    def test_sepehr_live_source_stays_silent_when_roya_is_not_requested(self):
        with patch.object(sepehr_epg, "_api_json") as api:
            with self.assertRaises(ValueError):
                sepehr_epg.xmltv({"Other.tv"}, NOW, telewebion_epg.TELEWEBION_IRIB_ALIASES)
            api.assert_not_called()

    def test_telewebion_builder_accepts_roya_through_the_shared_table(self):
        def fake_api(slug, from_date, to_date):
            self.assertEqual(slug, "rooyatv")
            start = (NOW + timedelta(hours=1)).strftime("%Y-%m-%dT%H:%M:%S")
            stop = (NOW + timedelta(hours=2)).strftime("%Y-%m-%dT%H:%M:%S")
            return [{"started_at": start, "ended_at": stop, "title": "برنامهٔ رویا"}]

        with patch.object(telewebion_epg, "_api_json", side_effect=fake_api):
            xml = telewebion_epg.xmltv({ROYA_ID}, NOW, telewebion_epg.TELEWEBION_IRIB_ALIASES)
        root = ET.fromstring(xml)
        self.assertEqual([c.get("id") for c in root.findall("channel")], [ROYA_ID])
        self.assertTrue(root.findall("programme"))


class ValidateEpgIntegrationTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.config = settings(
            epg_urls=(IR_GUIDE_URL,),
            epg=EPGOptions(enabled=True),
            source_attempts=1,
        )
        self.roya = channel(
            name="Roya TV",
            tvg_id=ROYA_ID,
            group="فارسی - تلویزیون",
        )

    def test_exact_playlist_id_becomes_covered_and_keeps_its_id(self):
        with patch("iptv_builder.resources.urlopen") as opened:
            opened.return_value = Response(gzip.compress(guide_xmltv(ROYA_ID)))
            final, urls, report, coverage = validate_epg(
                self.config, [self.roya], self.root, self.root, NOW
            )
        self.assertEqual(report["covered"], 1)
        self.assertEqual(coverage[self.roya.identity], "covered")
        self.assertEqual(final[0].attrs["tvg-id"], ROYA_ID)  # no rewrite needed
        self.assertNotIn("x-original-tvg-id", final[0].attrs)
        self.assertEqual(urls, self.config.epg_urls)

    def test_same_channel_stays_honestly_missing_when_guide_lacks_the_id(self):
        with patch("iptv_builder.resources.urlopen") as opened:
            opened.return_value = Response(
                gzip.compress(guide_xmltv("Other.tv", display="Something Else"))
            )
            final, _, report, coverage = validate_epg(
                self.config, [self.roya], self.root, self.root, NOW
            )
        self.assertEqual(report["covered"], 0)
        self.assertEqual(coverage[self.roya.identity], "missing_id")
        self.assertEqual(final[0].attrs["tvg-id"], ROYA_ID)

    def test_stale_ir_guide_is_reported_as_stale_never_covered(self):
        stale = guide_xmltv(ROYA_ID, now=NOW - timedelta(days=3))
        with patch("iptv_builder.resources.urlopen") as opened:
            opened.return_value = Response(gzip.compress(stale))
            _, _, report, coverage = validate_epg(
                self.config, [self.roya], self.root, self.root, NOW
            )
        self.assertEqual(coverage[self.roya.identity], "stale")
        self.assertEqual(report["covered"], 0)


if __name__ == "__main__":
    unittest.main()
