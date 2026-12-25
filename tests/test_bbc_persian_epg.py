"""Offline tests for the BBC Persian TV live schedule source (wspartners GraphQL)."""

import json
import unittest
import xml.etree.ElementTree as ET
from datetime import datetime, timezone
from unittest.mock import patch

from iptv_builder import bbc_persian_epg
from iptv_builder.config import EPGOptions
from iptv_builder.epg import _live_guide_resources
from iptv_builder.m3u import Channel

NOW = datetime(2026, 12, 25, 12, 0, tzinfo=timezone.utc)

# Real GraphQL payload captured from wspartners.bbc.com/graphql for
# bbc_persian_tv on 2026-12-25 (trimmed): UTC windows, Persian brands/text and
# an off-air block that must not become a programme.
DAY_25 = {
    "data": {
        "dayBroadcasts": {
            "lastModified": "2026-12-23T10:02:44Z",
            "broadcasts": [
                {
                    "brand": "MusiColour",
                    "start": "2026-12-25T00:00:00Z",
                    "end": "2026-12-25T00:30:00Z",
                    "title": "24/12/2026 16:00 GMT",
                    "text": "Programming from the Persian Service",
                    "offAir": None,
                },
                {
                    "brand": "صفحه ۲ آخر هفته",
                    "start": "2026-12-25T02:30:00Z",
                    "end": "2026-12-25T03:30:00Z",
                    "title": "24/12/2026 17:00 GMT",
                    "text": "تحلیل مهمترین رویدادهای سیاسی هفته",
                    "offAir": None,
                },
                {
                    "brand": "The channel is off-air at this time",
                    "start": "2026-12-25T04:00:00Z",
                    "end": "2026-12-25T16:30:00Z",
                    "title": None,
                    "text": None,
                    "offAir": True,
                },
            ],
        }
    }
}
DAY_26 = {
    "data": {
        "dayBroadcasts": {
            "lastModified": "2026-12-24T00:02:52Z",
            "broadcasts": [
                {
                    "brand": "Yalda",
                    "start": "2026-12-26T01:00:00Z",
                    "end": "2026-12-26T02:00:00Z",
                    "title": None,
                    "text": "برنامه ویژه شب یلدا",
                    "offAir": None,
                }
            ],
        }
    }
}


class FakeResponse:
    def __init__(self, body: bytes):
        self._body = body
        self.headers = {}

    def read(self, size=-1):
        return self._body

    def __enter__(self):
        return self

    def __exit__(self, *args):
        return False


def fake_gql(days):
    """Return a _urlopen fake serving dayBroadcasts for each requested date."""

    def opener(request, timeout):
        payload = json.loads(request.data.decode("utf-8"))
        date = payload["variables"]["date"]
        return FakeResponse(json.dumps(days[date]).encode("utf-8"))

    return opener


class BbcPersianParsingTests(unittest.TestCase):
    def test_parse_rows_keeps_on_air_windows_and_drops_off_air(self):
        rows = bbc_persian_epg._parse_rows(DAY_25["data"]["dayBroadcasts"]["broadcasts"])
        self.assertEqual(len(rows), 2)
        self.assertEqual(rows[0][0], "MusiColour")  # brand; GMT stamp not appended
        self.assertEqual(rows[0][1], "Programming from the Persian Service")
        self.assertEqual(rows[0][2], datetime(2026, 12, 25, 0, 0, tzinfo=timezone.utc))
        self.assertEqual(rows[0][3], datetime(2026, 12, 25, 0, 30, tzinfo=timezone.utc))
        self.assertEqual(rows[1][0], "صفحه ۲ آخر هفته")
        self.assertIn("سیاسی", rows[1][1])

    def test_parse_rows_appends_meaningful_episode_title(self):
        rows = bbc_persian_epg._parse_rows(
            [
                {
                    "brand": "Programming from the Persian Service",
                    "start": "2026-12-26T00:30:00Z",
                    "end": "2026-12-26T01:00:00Z",
                    "title": "Episode 4",
                    "text": "",
                    "offAir": None,
                }
            ]
        )
        self.assertEqual(rows[0][0], "Programming from the Persian Service - Episode 4")

    def test_parse_rows_skips_junk(self):
        rows = bbc_persian_epg._parse_rows(
            [
                {"brand": "", "start": "2026-12-25T00:00:00Z", "end": "2026-12-25T01:00:00Z"},
                {"brand": "X", "start": "not-a-date", "end": "also-bad"},
                {"brand": "X", "start": "2026-12-25T02:00:00Z", "end": "2026-12-25T01:00:00Z"},
            ]
        )
        self.assertEqual(rows, [])


class BbcPersianXmltvTests(unittest.TestCase):
    def test_xmltv_emits_requested_ids_channel_first_with_persian_titles(self):
        with patch.object(
            bbc_persian_epg, "_urlopen", fake_gql({"2026-12-25": DAY_25, "2026-12-26": DAY_26})
        ):
            data = bbc_persian_epg.xmltv({"BBCPersian.uk@SD"}, NOW, {})
        root = ET.fromstring(data)
        children = list(root)
        self.assertEqual(children[0].tag, "channel")
        self.assertEqual(children[0].get("id"), "BBCPersian.uk@SD")
        self.assertEqual(children[0].find("display-name").text, "BBC Persian")
        programmes = [el for el in children if el.tag == "programme"]
        # 2 from day 25 + 1 from day 26 (off-air dropped)
        self.assertEqual(len(programmes), 3)
        titles = [p.find("title").text for p in programmes]
        self.assertIn("صفحه ۲ آخر هفته", titles)
        for p in programmes:
            self.assertEqual(p.get("channel"), "BBCPersian.uk@SD")
            self.assertIn("lang", p.find("title").attrib)

    def test_xmltv_rejects_when_nothing_requested(self):
        with self.assertRaises(ValueError):
            bbc_persian_epg.xmltv({"Other.ir"}, NOW, {})

    def test_xmltv_rejects_when_no_programmes(self):
        empty = {"data": {"dayBroadcasts": {"lastModified": "", "broadcasts": []}}}
        with patch.object(
            bbc_persian_epg, "_urlopen", fake_gql({"2026-12-25": empty, "2026-12-26": empty})
        ):
            with self.assertRaises(ValueError):
                bbc_persian_epg.xmltv({"BBCPersian.uk@SD"}, NOW, {})

    def test_source_ids_gate(self):
        self.assertEqual(
            set(bbc_persian_epg.source_ids(bbc_persian_epg.SOURCE_LABEL)),
            {"BBCPersian.uk", "BBCPersian.uk@SD"},
        )
        self.assertEqual(bbc_persian_epg.source_ids("voa://live/other"), ())


class BbcPersianLiveWiringTests(unittest.TestCase):
    def _channel(self, channel_id):
        return Channel(
            (f'#EXTINF:-1 tvg-id="{channel_id}" group-title="فارسی - تلویزیون",BBC Persian (720p)',),
            "https://example.invalid/bbc.m3u8",
        )

    def test_live_resources_include_bbc_persian_only_when_requested(self):
        options = EPGOptions(enabled=True, live_diaspora_epg=True, max_bytes=67108864)
        with patch.object(
            bbc_persian_epg, "_urlopen", fake_gql({"2026-12-25": DAY_25, "2026-12-26": DAY_26})
        ):
            resources = _live_guide_resources(options, [self._channel("BBCPersian.uk@SD")], NOW)
        labels = [r.url for r in resources]
        self.assertIn(bbc_persian_epg.SOURCE_LABEL, labels)
        entry = next(r for r in resources if r.url == bbc_persian_epg.SOURCE_LABEL)
        self.assertEqual(entry.status, "live")
        self.assertIn("BBCPersian.uk@SD", entry.value["channels"])

    def test_live_resources_skip_bbc_when_playlist_has_no_bbc_persian(self):
        options = EPGOptions(enabled=True, live_diaspora_epg=True, max_bytes=67108864)
        resources = _live_guide_resources(options, [self._channel("IRIB1.ir")], NOW)
        self.assertNotIn(bbc_persian_epg.SOURCE_LABEL, [r.url for r in resources])
