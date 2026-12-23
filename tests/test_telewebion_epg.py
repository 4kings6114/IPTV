"""Offline tests for the Telewebion anonymous EPG API renderer and integration."""

import gzip
import tempfile
import unittest
import xml.etree.ElementTree as ET
from datetime import datetime, timedelta, timezone
from pathlib import Path
from unittest.mock import patch

from iptv_builder import telewebion_epg
from iptv_builder.project_epg import TELEWEBION_EPG_SOURCE, create

NOW = datetime(2026, 12, 23, 12, tzinfo=timezone.utc)
ALIASES = {"tv1": "IRIB1.ir", "tv2": "IRIB2.ir"}


def episode(start, stop, title=None, program_title=None):
    item = {"started_at": start, "ended_at": stop}
    if title is not None:
        item["title"] = title
    if program_title is not None:
        item["program"] = {"title": program_title}
    return item


def api_payload(episodes):
    return {"body": {"queryChannel": [{"episodes": episodes}]}}


class TelewebionXmltvTests(unittest.TestCase):
    def test_tehran_wall_clock_times_gain_an_explicit_0330_offset(self):
        rows = telewebion_epg._episode_rows(
            episode("2026-12-23T08:00:09", "2026-12-23T08:26:49", title="اخبار ساعت ۸")
        )
        self.assertIsNotNone(rows)
        title, start, stop, sub = rows
        self.assertEqual(title, "اخبار ساعت ۸")
        # 08:00:09 Tehran == 04:30:09 UTC, never 08:00:09 UTC.
        self.assertEqual(start.astimezone(timezone.utc).hour, 4)
        self.assertEqual(start.astimezone(timezone.utc).minute, 30)
        self.assertEqual(start.utcoffset(), timedelta(hours=3, minutes=30))

    def test_xmltv_fetches_only_requested_ids_and_declares_channels_first(self):
        calls = []

        def fake_api(slug, from_date, to_date):
            calls.append((slug, from_date, to_date))
            return [
                episode(
                    "2026-12-23T15:00:00",
                    "2026-12-23T16:00:00",
                    title="سریال",
                    program_title="سریال الف",
                )
            ]

        with patch.object(telewebion_epg, "_api_json", side_effect=fake_api):
            xml = telewebion_epg.xmltv({"IRIB1.ir"}, NOW, ALIASES)
        self.assertEqual([c[0] for c in calls], ["tv1"])  # IRIB2.ir not requested
        self.assertEqual(calls[0][1], "2026-12-21")  # now-2d in Tehran
        self.assertEqual(calls[0][2], "2026-12-24")  # now+1d in Tehran
        text = xml.decode("utf-8")
        root = ET.fromstring(text)
        tags = [child.tag for child in root]
        self.assertEqual(tags[0], "channel")  # declaration before programmes
        self.assertIn("programme", tags)
        programme = root.find("programme")
        self.assertEqual(programme.get("channel"), "IRIB1.ir")
        self.assertEqual(programme.get("start"), "20261223150000 +0330")
        self.assertEqual(programme.find("title").text, "سریال الف")
        self.assertEqual(programme.find("sub-title").text, "سریال")

    def test_bad_episodes_are_skipped_and_sub_title_only_when_different(self):
        good = telewebion_epg._episode_rows(
            episode("2026-12-23T10:00:00", "2026-12-23T11:00:00", title="A", program_title="A")
        )
        self.assertEqual(good[3], "")  # identical sub-title suppressed
        for bad in (
            {"started_at": "bad", "ended_at": "2026-12-23T11:00:00", "title": "x"},
            {"started_at": "2026-12-23T11:00:00", "ended_at": "2026-12-23T10:00:00", "title": "x"},
            {"started_at": "2026-12-23T10:00:00", "ended_at": "2026-12-23T11:00:00"},
            "not-a-dict",
        ):
            self.assertIsNone(telewebion_epg._episode_rows(bad))

    def test_one_dead_slug_does_not_lose_the_other_channels(self):
        def fake_api(slug, from_date, to_date):
            if slug == "tv1":
                raise OSError("boom")
            return [episode("2026-12-23T10:00:00", "2026-12-23T11:00:00", title="خبر")]

        with patch.object(telewebion_epg, "_api_json", side_effect=fake_api):
            xml = telewebion_epg.xmltv({"IRIB1.ir", "IRIB2.ir"}, NOW, ALIASES)
        root = ET.fromstring(xml.decode("utf-8"))
        channels = {c.get("id") for c in root.findall("channel")}
        self.assertEqual(channels, {"IRIB2.ir"})
        self.assertEqual(len(root.findall("programme")), 1)

    def test_no_usable_schedule_raises_instead_of_publishing_empty_xml(self):
        with patch.object(telewebion_epg, "_api_json", return_value=[]):
            with self.assertRaises(ValueError):
                telewebion_epg.xmltv({"IRIB1.ir"}, NOW, ALIASES)
        with self.assertRaises(ValueError):
            telewebion_epg.xmltv(set(), NOW, ALIASES)

    def test_episode_volume_is_bounded_per_channel(self):
        many = [
            episode(
                f"2026-12-23T{hour:02d}:{minute:02d}:00",
                f"2026-12-23T{hour:02d}:{minute:02d}:30",
                title=f"p{hour}-{minute}",
            )
            for hour in range(24)
            for minute in range(60)
        ]
        with patch.object(telewebion_epg, "_api_json", return_value=many):
            xml = telewebion_epg.xmltv({"IRIB1.ir"}, NOW, ALIASES)
        root = ET.fromstring(xml.decode("utf-8"))
        self.assertLessEqual(len(root.findall("programme")), 300)


class TelewebionProjectGuideIntegrationTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.main = self.root / "main.m3u"
        self.indian = self.root / "in.m3u"
        self.main.write_text(
            '#EXTM3U\n#EXTINF:-1 tvg-id="IRIB1.ir",IRIB 1\nhttps://a.test/x\n'
            '#EXTINF:-1 tvg-id="Other.us",Other\nhttps://b.test/x\n',
            encoding="utf-8",
        )
        self.indian.write_text("#EXTM3U\n#EXTINF:-1 tvg-id=\"Film.in\",Film\nhttps://in.test/x\n", encoding="utf-8")
        self.paths = {"main": self.main, "indian": self.indian}
        self.out = self.root / "output"

    def api_episodes(self):
        # 17:00-19:00 Tehran == 13:30-15:30 UTC: running after NOW (12:00 UTC).
        return [
            episode("2026-12-23T17:00:00", "2026-12-23T18:00:00", title="صبح بخیر ایران"),
            episode("2026-12-23T18:00:00", "2026-12-23T19:00:00", title="اخبار"),
        ]

    def test_telewebion_programmes_flow_through_the_regular_pipeline(self):
        with patch.object(telewebion_epg, "_api_json", return_value=self.api_episodes()):
            report = create(
                self.paths,
                self.out,
                sources=(TELEWEBION_EPG_SOURCE,),
                now=NOW,
                fetch=self._never_called,
            )
        self.assertEqual(report["covered"], 1)  # IRIB1.ir matched, Other.us untouched
        source = report["sources"][0]
        self.assertEqual(source["url"], TELEWEBION_EPG_SOURCE)
        self.assertEqual(source["status"], "ok")
        self.assertEqual(source["channels"], 1)
        self.assertEqual(source["programmes"], 2)
        xml = gzip.decompress((self.out / "guide.xml.gz").read_bytes()).decode("utf-8")
        self.assertIn('<channel id="IRIB1.ir"', xml)
        self.assertIn('channel="IRIB1.ir"', xml)
        self.assertIn("صبح بخیر ایران", xml)
        self.assertIn("+0330", xml)

    def test_failed_telewebion_source_preserves_previous_guide(self):
        with patch.object(telewebion_epg, "_api_json", side_effect=OSError("down")):
            with self.assertRaises(ValueError):
                create(
                    self.paths,
                    self.out,
                    sources=(TELEWEBION_EPG_SOURCE,),
                    now=NOW,
                    fetch=self._never_called,
                )
        self.assertFalse((self.out / "guide.xml.gz").exists())

    @staticmethod
    def _never_called(url, path):
        raise AssertionError("plain fetch must not be used for the telewebion source")


if __name__ == "__main__":
    unittest.main()
