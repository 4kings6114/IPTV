"""Offline tests for the VOA Persian / Radio Farda TV live schedule sources."""

import unittest
import xml.etree.ElementTree as ET
from datetime import datetime, timezone
from unittest.mock import patch

from iptv_builder import rferl_epg
from iptv_builder.config import EPGOptions
from iptv_builder.epg import _live_guide_resources
from iptv_builder.m3u import Channel

NOW = datetime(2026, 12, 23, 18, 0, tzinfo=timezone.utc)

# Real markup captured from the live pages (Pangea CMS, 2026-12-23): VOA nests
# the title in an anchor, Radio Farda writes plain text with a trailing entity.
VOA_PAGE = """<html><body>
<div class="schedule__item accordeon__item"><div class="schedule__item-inner pos-rel">
  <div class="schedule__item-time pos-rel"><span class="date schedule__time pos-rel" >۲۳:۰۰ - ۰۱:۰۰</span></div>
  <div class="schedule__item-pic"><a href="/a/8238969.html"><div class="img-wrap"></div></a></div>
  <div class="schedule__item-content"><h4 class="schedule__item-title">
    <a href="/a/8238969.html">اخبار ساعت ۲۳</a></h4>
  <p class="schedule__item-intro">برنامه‌ای دو ساعته ... به وقت ایران پخش می‌شود</p></div>
</div></div>
<div class="schedule__item"><div class="schedule__item-time pos-rel"><span class="date schedule__time pos-rel" >۱۵:۰۰ - ۱۶:۰۰</span></div>
  <div class="schedule__item-content"><h4 class="schedule__item-title">خبرهای امروز</h4></div>
</div>
</body></html>"""

FARDA_PAGE = """<html><body>
<div class="schedule__item"><div class="schedule__item-inner pos-rel">
  <div class="schedule__item-time pos-rel"><span class="date schedule__time pos-rel" >۰۰:۰۰ - ۰۰:۰۵</span></div>
  <div class="schedule__item-pic"></div>
  <div class="schedule__item-content"><h4 class="schedule__item-title">  سرخط خبرها&#xA;</h4>
  <p class="schedule__item-intro">.</p></div>
</div></div>
<div class="schedule__item"><div class="schedule__item-time pos-rel"><span class="date schedule__time pos-rel" >۲۳:۳۰ - ۰۰:۳۰</span></div>
  <div class="schedule__item-content"><h4 class="schedule__item-title">برنامه شبانگاهی</h4></div>
</div>
</body></html>"""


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


class RferlParsingTests(unittest.TestCase):
    def test_parse_day_handles_persian_digits_anchors_and_utc_conversion(self):
        rows = rferl_epg._parse_day(VOA_PAGE, datetime(2026, 12, 23).date())
        self.assertEqual(len(rows), 2)
        title, start, stop = rows[0]
        self.assertEqual(title, "اخبار ساعت ۲۳")
        # 23:00 Tehran on Dec 23 is 19:30 UTC; the 01:00 end crosses midnight.
        self.assertEqual(start, datetime(2026, 12, 23, 19, 30, tzinfo=timezone.utc))
        self.assertEqual(stop, datetime(2026, 12, 23, 21, 30, tzinfo=timezone.utc))
        title2, start2, stop2 = rows[1]
        self.assertEqual(title2, "خبرهای امروز")
        self.assertEqual(start2, datetime(2026, 12, 23, 11, 30, tzinfo=timezone.utc))
        self.assertEqual(stop2, datetime(2026, 12, 23, 12, 30, tzinfo=timezone.utc))

    def test_parse_day_strips_nested_title_markup_and_entities(self):
        rows = rferl_epg._parse_day(FARDA_PAGE, datetime(2026, 12, 23).date())
        self.assertEqual(rows[0][0], "سرخط خبرها")
        # 23:30-00:30 Tehran crosses midnight: stop lands on the next day.
        _, start, stop = rows[1]
        self.assertEqual(start, datetime(2026, 12, 23, 20, 0, tzinfo=timezone.utc))
        self.assertEqual(stop, datetime(2026, 12, 23, 21, 0, tzinfo=timezone.utc))

    def test_parse_day_skips_items_without_title_or_window(self):
        junk = (
            '<div class="date schedule__time pos-rel" >bad</div>'
            '<h4 class="schedule__item-title">بدون بازه</h4>'
            '<div class="date schedule__time pos-rel" >۱۰:۰۰ - ۱۱:۰۰</div>'  # no h4 follows
        )
        rows = rferl_epg._parse_day(junk, datetime(2026, 12, 23).date())
        self.assertEqual(rows, [])
        # و برعکس: بازهٔ معتبر با عنوان معتبر پارس می‌شود
        ok = (
            '<div class="date schedule__time pos-rel" >۱۰:۰۰ - ۱۱:۰۰</div>'
            '<h4 class="schedule__item-title">برنامه</h4>'
        )
        self.assertEqual(len(rferl_epg._parse_day(ok, datetime(2026, 12, 23).date())), 1)


class RferlXmltvTests(unittest.TestCase):
    def test_voa_xmltv_emits_requested_id_with_channel_first(self):
        pages = {
            f"{rferl_epg.SOURCES[0].base_url}/2026/12/23": VOA_PAGE,
            f"{rferl_epg.SOURCES[0].base_url}/2026/12/24": VOA_PAGE,
        }
        with patch.object(rferl_epg, "_urlopen", fake_open(pages)):
            data = rferl_epg.voa_xmltv({"VoATVPersian.us@SD"}, NOW, {})
        root = ET.fromstring(data)
        self.assertEqual(root.tag, "tv")
        channel = root.find("channel")
        self.assertIsNotNone(channel)
        self.assertEqual(channel.get("id"), "VoATVPersian.us@SD")
        programmes = root.findall("programme")
        self.assertEqual(len(programmes), 4)  # 2 items x today+tomorrow
        self.assertEqual(programmes[0].get("channel"), "VoATVPersian.us@SD")
        self.assertEqual(programmes[0].find("title").text, "اخبار ساعت ۲۳")

    def test_duplicate_programmes_across_day_pages_are_deduped_per_start(self):
        pages = {
            f"{rferl_epg.SOURCES[0].base_url}/2026/12/23": VOA_PAGE,
            f"{rferl_epg.SOURCES[0].base_url}/2026/12/24": VOA_PAGE,
        }
        with patch.object(rferl_epg, "_urlopen", fake_open(pages)):
            data = rferl_epg.voa_xmltv({"VoATVPersian.us"}, NOW, {})
        starts = [p.get("start") for p in ET.fromstring(data).findall("programme")]
        self.assertEqual(len(starts), len(set(starts)))

    def test_farda_xmltv_uses_its_own_site_and_id(self):
        pages = {
            f"{rferl_epg.SOURCES[1].base_url}/2026/12/23": FARDA_PAGE,
            f"{rferl_epg.SOURCES[1].base_url}/2026/12/24": FARDA_PAGE,
        }
        with patch.object(rferl_epg, "_urlopen", fake_open(pages)):
            data = rferl_epg.farda_xmltv({"RadioFardaTV.us"}, NOW, {})
        root = ET.fromstring(data)
        self.assertEqual(root.find("channel").get("id"), "RadioFardaTV.us")
        titles = [p.find("title").text for p in root.findall("programme")]
        self.assertIn("سرخط خبرها", titles)

    def test_unrequested_id_raises_value_error(self):
        with self.assertRaises(ValueError):
            rferl_epg.voa_xmltv({"IRIB1.ir"}, NOW, {})

    def test_dead_pages_raise_value_error_but_keep_other_days(self):
        good = {
            f"{rferl_epg.SOURCES[1].base_url}/2026/12/23": FARDA_PAGE,
            # tomorrow missing -> that request fails and is contained
        }
        with patch.object(rferl_epg, "_urlopen", fake_open(good)):
            data = rferl_epg.farda_xmltv({"RadioFardaTV.us"}, NOW, {})
        self.assertTrue(ET.fromstring(data).findall("programme"))

    def test_all_pages_dead_raises_value_error(self):
        with patch.object(rferl_epg, "_urlopen", fake_open({})):
            with self.assertRaises(ValueError):
                rferl_epg.farda_xmltv({"RadioFardaTV.us"}, NOW, {})


class RferlLiveGuideIntegrationTests(unittest.TestCase):
    def _channels(self, tvg_id):
        return [Channel((f'#EXTINF:-1 tvg-id="{tvg_id}",{tvg_id}',), "http://x/1")]

    def _options(self, **kw):
        base = dict(enabled=True, max_bytes=33554432, live_diaspora_epg=True)
        base.update(kw)
        return EPGOptions(**base)

    def test_live_guide_resources_include_voa_and_farda_when_requested(self):
        pages = {
            f"{rferl_epg.SOURCES[0].base_url}/2026/12/23": VOA_PAGE,
            f"{rferl_epg.SOURCES[0].base_url}/2026/12/24": VOA_PAGE,
            f"{rferl_epg.SOURCES[1].base_url}/2026/12/23": FARDA_PAGE,
            f"{rferl_epg.SOURCES[1].base_url}/2026/12/24": FARDA_PAGE,
        }
        options = self._options()
        channels = self._channels("VoATVPersian.us@SD") + self._channels("RadioFardaTV.us")
        with patch.object(rferl_epg, "_urlopen", fake_open(pages)):
            resources = _live_guide_resources(options, channels, NOW)
        labels = [r.url for r in resources]
        self.assertIn(rferl_epg.SOURCES[0].label, labels)
        self.assertIn(rferl_epg.SOURCES[1].label, labels)
        for resource in resources:
            self.assertEqual(resource.status, "live")
            self.assertTrue(resource.value)

    def test_unrequested_source_is_skipped_without_a_failed_entry(self):
        options = self._options()
        channels = self._channels("VoATVPersian.us@SD")  # no Farda id
        pages = {
            f"{rferl_epg.SOURCES[0].base_url}/2026/12/23": VOA_PAGE,
            f"{rferl_epg.SOURCES[0].base_url}/2026/12/24": VOA_PAGE,
        }
        with patch.object(rferl_epg, "_urlopen", fake_open(pages)):
            resources = _live_guide_resources(options, channels, NOW)
        labels = [r.url for r in resources]
        self.assertIn(rferl_epg.SOURCES[0].label, labels)
        self.assertNotIn(rferl_epg.SOURCES[1].label, labels)

    def test_dead_source_is_contained_as_failed(self):
        options = self._options()
        channels = self._channels("RadioFardaTV.us")
        with patch.object(rferl_epg, "_urlopen", fake_open({})):
            resources = _live_guide_resources(options, channels, NOW)
        self.assertEqual(len(resources), 1)
        self.assertEqual(resources[0].status, "failed")

    def test_flag_off_fetches_nothing(self):
        options = self._options(live_diaspora_epg=False)
        channels = self._channels("VoATVPersian.us@SD")
        with patch.object(rferl_epg, "_urlopen", side_effect=AssertionError("must not fetch")):
            self.assertEqual(_live_guide_resources(options, channels, NOW), [])

    def test_irib_sources_still_run_independently(self):
        options = self._options(live_irib_epg=True)
        channels = self._channels("IRIB1.ir")
        with patch.object(
            rferl_epg, "_urlopen", side_effect=AssertionError("no diaspora ids")
        ), patch("iptv_builder.epg.telewebion_epg.xmltv", side_effect=ValueError("no")), patch(
            "iptv_builder.epg.sepehr_epg.xmltv", side_effect=ValueError("no")
        ):
            resources = _live_guide_resources(options, channels, NOW)
        self.assertEqual(len(resources), 2)  # both IRIB sources failed, contained
        self.assertTrue(all(r.status == "failed" for r in resources))


class ConfigTests(unittest.TestCase):
    def test_live_diaspora_epg_defaults_off_and_is_enabled_in_config_json(self):
        self.assertFalse(EPGOptions().live_diaspora_epg)
        from pathlib import Path

        from iptv_builder.config import load_settings
        from tests.helpers import ROOT

        settings = load_settings(Path(ROOT) / "config.json")
        self.assertTrue(settings.epg.live_diaspora_epg)
        self.assertTrue(settings.epg.live_irib_epg)


if __name__ == "__main__":
    unittest.main()
