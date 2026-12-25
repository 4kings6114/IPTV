"""Offline tests for the Iran/Afghanistan International live schedule sources."""

import json
import unittest
import xml.etree.ElementTree as ET
from datetime import datetime, timezone
from unittest.mock import patch

from iptv_builder import intl_epg
from iptv_builder.config import EPGOptions
from iptv_builder.epg import _live_guide_resources
from iptv_builder.m3u import Channel

NOW = datetime(2026, 12, 25, 13, 48, tzinfo=timezone.utc)

# scheduleData shape captured from the live RSC payloads (2026-12-25): UTC
# broadcastTime, DD:HH:MM:SS duration, Persian title with English fallback.
DAYS = [
    {
        "date": "2026-12-25T00:00:00.000Z",
        "items": [
            {
                "broadcastTime": "2026-12-25T00:30:00Z",
                "duration": "00:45:00:00",
                "id": "btsschedule.iitv.402372",
                "programme": {
                    "englishTitle": "IITV News (42’)",
                    "id": "programme.iitv.2972",
                    "language": "farsi",
                    "slug": None,
                    "title": "خبر",
                    "type": "programme",
                },
            },
            {
                "broadcastTime": "2026-12-25T01:15:00Z",
                "duration": "00:15:00:00",
                "id": "btsschedule.iitv.403008",
                "programme": {
                    "englishTitle": "G4 News - IITV (2026)",
                    "id": "programme.iitv.2936",
                    "language": "farsi",
                    "slug": None,
                    "title": "پوشش ویژه خبری",
                    "type": "programme",
                },
            },
            {
                # Empty Persian title falls back to the English one.
                "broadcastTime": "2026-12-25T02:00:00Z",
                "duration": "00:30:00:00",
                "id": "btsschedule.iitv.9",
                "programme": {
                    "englishTitle": "Special Interview",
                    "id": "programme.iitv.9",
                    "language": "farsi",
                    "slug": "special-interview",
                    "title": "",
                    "type": "programme",
                },
            },
            {
                # Zero duration: skipped.
                "broadcastTime": "2026-12-25T02:30:00Z",
                "duration": "00:00:00:00",
                "id": "btsschedule.iitv.10",
                "programme": {
                    "englishTitle": "Broken",
                    "id": "programme.iitv.10",
                    "language": "farsi",
                    "slug": None,
                    "title": "خراب",
                    "type": "programme",
                },
            },
            {
                # Unparseable start time: skipped.
                "broadcastTime": "not-a-date",
                "duration": "00:15:00:00",
                "id": "btsschedule.iitv.11",
                "programme": {
                    "englishTitle": "Broken 2",
                    "id": "programme.iitv.11",
                    "language": "farsi",
                    "slug": None,
                    "title": "خراب۲",
                    "type": "programme",
                },
            },
        ],
    }
]


def rsc_page(days) -> str:
    """Wrap scheduleData the way the Next.js RSC stream does (escaped quotes)."""
    inner = json.dumps(days, ensure_ascii=False).replace('"', '\\"')
    return (
        '<html><head><title>جدول پخش</title></head><body>'
        '<script>self.__next_f.push([1,"21:\\"scheduleData\\":' + inner + '"])</script>'
        "</body></html>"
    )


def plain_page(days) -> str:
    """The same payload unescaped (a future server-rendered variant)."""
    return '<html><script>{"scheduleData":' + json.dumps(days, ensure_ascii=False) + "}</script></html>"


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


def fake_open(pages):
    """Return a _urlopen fake serving the given url->html mapping."""

    def opener(request, timeout):
        return FakeResponse(pages[request.full_url].encode("utf-8"))

    return opener


class IntlParsingTests(unittest.TestCase):
    def test_extracts_schedule_data_from_escaped_rsc_payload(self):
        days = intl_epg._extract_schedule_data(rsc_page(DAYS))
        self.assertEqual(len(days), 1)
        self.assertEqual(len(days[0]["items"]), 5)

    def test_extracts_schedule_data_from_plain_json_variant(self):
        days = intl_epg._extract_schedule_data(plain_page(DAYS))
        self.assertEqual(days[0]["items"][0]["programme"]["title"], "خبر")

    def test_missing_marker_yields_no_days(self):
        self.assertEqual(intl_epg._extract_schedule_data("<html>nothing</html>"), [])

    def test_parse_schedule_rows_in_utc_with_fallbacks(self):
        rows = intl_epg._parse_schedule(DAYS)
        self.assertEqual(
            rows,
            [
                (
                    "خبر",
                    datetime(2026, 12, 25, 0, 30, tzinfo=timezone.utc),
                    datetime(2026, 12, 25, 1, 15, tzinfo=timezone.utc),
                ),
                (
                    "پوشش ویژه خبری",
                    datetime(2026, 12, 25, 1, 15, tzinfo=timezone.utc),
                    datetime(2026, 12, 25, 1, 30, tzinfo=timezone.utc),
                ),
                (
                    "Special Interview",
                    datetime(2026, 12, 25, 2, 0, tzinfo=timezone.utc),
                    datetime(2026, 12, 25, 2, 30, tzinfo=timezone.utc),
                ),
            ],
        )

    def test_duration_seconds_formats(self):
        self.assertEqual(intl_epg._duration_seconds("00:45:00:00"), 2700)
        self.assertEqual(intl_epg._duration_seconds("01:00:00:00"), 3600)
        self.assertEqual(intl_epg._duration_seconds("00:45:00"), 2700)
        self.assertIsNone(intl_epg._duration_seconds("00:00:00:00"))
        self.assertIsNone(intl_epg._duration_seconds("junk"))
        self.assertIsNone(intl_epg._duration_seconds(None))


class IntlXmltvTests(unittest.TestCase):
    def test_iranintl_xmltv_emits_requested_id_with_channel_first(self):
        pages = {intl_epg.SOURCES[0].url: rsc_page(DAYS)}
        with patch.object(intl_epg, "_urlopen", fake_open(pages)):
            data = intl_epg.iranintl_xmltv({"IranInternational.uk@SD"}, NOW, {})
        root = ET.fromstring(data)
        self.assertEqual(root.tag, "tv")
        channel = root.find("channel")
        self.assertIsNotNone(channel)
        self.assertEqual(channel.get("id"), "IranInternational.uk@SD")
        programmes = root.findall("programme")
        self.assertEqual(len(programmes), 3)
        self.assertEqual(programmes[0].get("channel"), "IranInternational.uk@SD")
        self.assertEqual(programmes[0].get("start"), "20261225003000 +0000")
        self.assertEqual(programmes[0].find("title").text, "خبر")

    def test_afintl_xmltv_uses_its_own_site_and_id(self):
        pages = {intl_epg.SOURCES[1].url: rsc_page(DAYS)}
        with patch.object(intl_epg, "_urlopen", fake_open(pages)):
            data = intl_epg.afintl_xmltv({"AfghanistanInternational.uk@SD"}, NOW, {})
        root = ET.fromstring(data)
        self.assertEqual(root.find("channel").get("id"), "AfghanistanInternational.uk@SD")

    def test_unrequested_id_raises_value_error(self):
        with self.assertRaises(ValueError):
            intl_epg.iranintl_xmltv({"IRIB1.ir"}, NOW, {})
        with self.assertRaises(ValueError):
            intl_epg.afintl_xmltv({"IRIB1.ir"}, NOW, {})

    def test_dead_page_raises_value_error(self):
        with patch.object(intl_epg, "_urlopen", fake_open({})):
            with self.assertRaises(ValueError):
                intl_epg.afintl_xmltv({"AfghanistanInternational.uk@SD"}, NOW, {})


class IntlLiveGuideIntegrationTests(unittest.TestCase):
    def _channels(self, tvg_id):
        return [Channel((f'#EXTINF:-1 tvg-id="{tvg_id}",{tvg_id}',), "http://x/1")]

    def _options(self, **kw):
        base = dict(enabled=True, max_bytes=33554432, live_diaspora_epg=True)
        base.update(kw)
        return EPGOptions(**base)

    def test_live_guide_resources_include_both_intl_sources_when_requested(self):
        pages = {
            intl_epg.SOURCES[0].url: rsc_page(DAYS),
            intl_epg.SOURCES[1].url: rsc_page(DAYS),
        }
        options = self._options()
        channels = self._channels("IranInternational.uk@SD") + self._channels(
            "AfghanistanInternational.uk@SD"
        )
        with patch.object(intl_epg, "_urlopen", fake_open(pages)):
            resources = _live_guide_resources(options, channels, NOW)
        labels = [r.url for r in resources]
        self.assertIn(intl_epg.SOURCES[0].label, labels)
        self.assertIn(intl_epg.SOURCES[1].label, labels)
        for resource in resources:
            self.assertEqual(resource.status, "live")
            self.assertTrue(resource.value)

    def test_unrequested_source_is_skipped_without_a_failed_entry(self):
        options = self._options()
        channels = self._channels("IranInternational.uk@SD")  # no AfIntl id
        pages = {intl_epg.SOURCES[0].url: rsc_page(DAYS)}
        with patch.object(intl_epg, "_urlopen", fake_open(pages)):
            resources = _live_guide_resources(options, channels, NOW)
        labels = [r.url for r in resources]
        self.assertIn(intl_epg.SOURCES[0].label, labels)
        self.assertNotIn(intl_epg.SOURCES[1].label, labels)


if __name__ == "__main__":
    unittest.main()
