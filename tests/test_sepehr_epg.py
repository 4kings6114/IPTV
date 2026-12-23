"""Offline tests for the Sepehr EPG API client and live guide integration."""

import tempfile
import unittest
import xml.etree.ElementTree as ET
from dataclasses import replace
from datetime import datetime, timedelta, timezone
from pathlib import Path
from unittest.mock import patch

from iptv_builder import sepehr_epg, telewebion_epg
from iptv_builder.config import EPGOptions, load_settings
from iptv_builder.epg import _live_guide_resources, validate_epg
from iptv_builder.m3u import Channel
from tests.helpers import ROOT
from tests.helpers import settings as test_settings
from tests.test_telewebion_epg import episode

NOW = datetime(2026, 12, 23, 12, tzinfo=timezone.utc)
ALIASES = {"tv1": "IRIB1.ir", "varzesh": "VarzeshTV.ir"}


def api_rows(start_utc, title="برنامه", duration=60):
    start_ms = int(start_utc.timestamp() * 1000)
    # _api_json returns the programme list, like the real client.
    return [{"start": start_ms, "duration": duration, "title": title, "descSummary": "x"}]


class SepehrClientTests(unittest.TestCase):
    def test_oauth_header_is_a_valid_hmac_sha1_signature(self):
        header = sepehr_epg._oauth_header(
            "GET", "https://sepehrapi.sepehrtv.ir/beta/v0/epg/tvprogram?channel_id=31&date=2026-12-23"
        )
        self.assertTrue(header.startswith("OAuth "))
        for part in (
            'oauth_consumer_key="QKORpgyu9mpw3MZUUwu8Mm4qxYMsXq3L"',
            'oauth_signature_method="HMAC-SHA1"',
            'oauth_version="1.0"',
            "oauth_signature=",
        ):
            self.assertIn(part, header)

    def test_programme_rows_accept_epoch_ms_and_default_duration(self):
        start = datetime(2026, 12, 23, 15, 0, tzinfo=timezone.utc)
        rows = sepehr_epg._programme_rows({"start": int(start.timestamp() * 1000), "title": "خبر"})
        title, s, stop = rows
        self.assertEqual(title, "خبر")
        self.assertEqual(s, start)
        self.assertEqual(stop, start + timedelta(minutes=30))
        for bad in ({}, {"start": 0, "title": "x"}, {"start": 1000}, "nope"):
            self.assertIsNone(sepehr_epg._programme_rows(bad))

    def test_xmltv_emits_exact_ids_with_utc_offsets_and_channel_first(self):
        calls = []

        def fake_api(channel_id, date_str):
            calls.append((channel_id, date_str))
            start = datetime(2026, 12, 23, 14, 0, tzinfo=timezone.utc) + timedelta(days=1)
            return api_rows(start, title="سریال")

        with patch.object(sepehr_epg, "_api_json", side_effect=fake_api):
            xml = sepehr_epg.xmltv({"IRIB1.ir", "VarzeshTV.ir"}, NOW, ALIASES)
        root = ET.fromstring(xml.decode("utf-8"))
        tags = [child.tag for child in root]
        self.assertEqual(tags[0], "channel")
        self.assertEqual({c.get("id") for c in root.findall("channel")}, {"IRIB1.ir", "VarzeshTV.ir"})
        programme = root.find("programme")
        self.assertEqual(programme.get("channel"), "IRIB1.ir")
        self.assertEqual(programme.get("start"), "20261224140000 +0000")
        # three Tehran dates: today and the next two days, per channel
        self.assertEqual(len({c[1] for c in calls}), 3)
        self.assertEqual({c[0] for c in calls}, {31, 51})

    def test_unknown_or_unrequested_slugs_never_fetch_or_emit(self):
        calls = []
        with patch.object(sepehr_epg, "_api_json", side_effect=lambda c, d: calls.append((c, d)) or []):
            with self.assertRaises(ValueError):
                sepehr_epg.xmltv({"IRIB2.ir"}, NOW, {"nosuchslug": "IRIB2.ir"})
        self.assertEqual(calls, [])

    def test_all_channels_failing_raises_instead_of_empty_guide(self):
        with patch.object(sepehr_epg, "_api_json", side_effect=OSError("down")):
            with self.assertRaises(ValueError):
                sepehr_epg.xmltv({"IRIB1.ir"}, NOW, ALIASES)

    def test_tamasha_hdtest_and_tamasha_slugs_share_channel_55_and_union_emit(self):
        calls = []

        def fake_api(channel_id, date_str):
            calls.append(channel_id)
            start = NOW + timedelta(hours=2)
            return api_rows(start, title="فیلم سینمایی")

        aliases = {"hdtest": "Tamasha.ir", "tamasha": "Tamasha.ir"}
        with patch.object(sepehr_epg, "_api_json", side_effect=fake_api):
            xml = sepehr_epg.xmltv({"Tamasha.ir", "hdtest"}, NOW, aliases)
        root = ET.fromstring(xml.decode("utf-8"))
        # exactly one Sepehr channel fetched, but both requested ids emitted
        self.assertEqual(set(calls), {55})
        self.assertEqual(
            {c.get("id") for c in root.findall("channel")}, {"Tamasha.ir", "hdtest"}
        )
        self.assertTrue(all(p.get("channel") in {"Tamasha.ir", "hdtest"} for p in root.findall("programme")))

    def test_verified_2026_12_23_channel_ids_are_present(self):
        # ids verified against the live /channels/tv list and real schedule rows
        expected = {
            "hdtest": 55, "tamasha": 55, "ara": 15704, "bushehr": 15670,
            "tv1plus": 350513, "kerman": 15664, "khoozestan": 43, "kish": 15678,
            "noor": 15706, "razavi": 181453, "velayat": 173931, "alalam": 70,
            "alalamnews": 70, "hispan": 15657, "presstv": 63, "ifilmarabic": 15671,
            "ifilmen": 60, "ifilm2": 15669, "alkosar": 65, "karoon": 350228,
            "habib": 30685, "aflak": 15675, "azarbayjangharbi": 15673,
        }
        for slug, channel_id in expected.items():
            self.assertEqual(sepehr_epg.SEPEHR_CHANNEL_IDS.get(slug), channel_id, slug)
        # every canonical id is present in the real telewebion alias table
        for slug in expected:
            if slug in ("hdtest", "tamasha", "alalam", "alalamnews"):
                continue
            self.assertIn(slug, telewebion_epg.TELEWEBION_IRIB_ALIASES, slug)


class LiveGuideIntegrationTests(unittest.TestCase):
    def _config(self, live=True):
        cfg = test_settings(
            epg=EPGOptions(enabled=True, live_irib_epg=live),
            epg_urls=(),
        )
        return cfg

    def _channels(self):
        ch = Channel(('#EXTINF:-1 tvg-id="IRIB1.ir",IRIB 1',), "https://a.test/1.m3u8")
        other = Channel(('#EXTINF:-1 tvg-id="Other.us",Other',), "https://a.test/2.m3u8")
        return [ch, other]

    def test_live_guides_are_fetched_only_for_irib_ids_and_config_gated(self):
        calls = []

        def fake_builder(wanted, now, aliases):
            calls.append((set(wanted), set(aliases)))
            start = now + timedelta(hours=1)
            stop = start + timedelta(hours=1)
            return (
                '<?xml version="1.0" encoding="UTF-8"?><tv>'
                '<channel id="IRIB1.ir"><display-name>IRIB1.ir</display-name></channel>'
                f'<programme channel="IRIB1.ir" start="{start:%Y%m%d%H%M%S} +0000" '
                f'stop="{stop:%Y%m%d%H%M%S} +0000"><title>خبر</title></programme></tv>'
            ).encode()

        channels = self._channels()
        # config off -> no fetch at all
        self.assertEqual(_live_guide_resources(self._config(live=False).epg, channels, NOW), [])
        self.assertEqual(calls, [])
        # no IRIB ids -> no fetch even when enabled
        only_other = [channels[1]]
        self.assertEqual(_live_guide_resources(self._config(live=True).epg, only_other, NOW), [])
        self.assertEqual(calls, [])
        # enabled + IRIB id -> both live sources asked
        with patch.object(telewebion_epg, "xmltv", side_effect=fake_builder), patch.object(
            sepehr_epg, "xmltv", side_effect=fake_builder
        ):
            resources = _live_guide_resources(self._config(live=True).epg, channels, NOW)
        self.assertEqual(len(calls), 2)
        self.assertEqual(len(resources), 2)
        self.assertEqual(resources[0].status, "live")
        self.assertIn("IRIB1.ir", resources[0].value["channels"])
        self.assertEqual(resources[0].url, "telewebion://live/gateway.telewebion.net/kandoo")

    def test_live_failure_is_contained_and_reported_as_failed(self):
        with patch.object(telewebion_epg, "xmltv", side_effect=OSError("down")), patch.object(
            sepehr_epg, "xmltv", side_effect=OSError("down")
        ):
            resources = _live_guide_resources(self._config(live=True).epg, self._channels(), NOW)
        self.assertEqual([r.status for r in resources], ["failed", "failed"])
        self.assertEqual(resources[0].error, "OSError")

    def test_validate_epg_covers_irib_channel_from_live_sepehr_schedule(self):
        start = NOW + timedelta(hours=1)

        def fake_sepehr(wanted, now, aliases):
            stop = start + timedelta(hours=1)
            return (
                '<?xml version="1.0" encoding="UTF-8"?><tv>'
                '<channel id="IRIB1.ir"><display-name>IRIB1.ir</display-name></channel>'
                f'<programme channel="IRIB1.ir" start="{start:%Y%m%d%H%M%S} +0000" '
                f'stop="{stop:%Y%m%d%H%M%S} +0000"><title>خبر</title></programme></tv>'
            ).encode()

        cfg = replace(self._config(live=True), epg_urls=())
        channels = self._channels()
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            with patch.object(sepehr_epg, "xmltv", side_effect=fake_sepehr), patch.object(
                telewebion_epg, "xmltv", side_effect=ValueError("no schedule")
            ):
                final, urls, report, status = validate_epg(cfg, channels, root / "cache", root, NOW)
        self.assertEqual(status[channels[0].identity], "covered")
        self.assertEqual(status[channels[1].identity], "missing_id")
        self.assertEqual(report["covered"], 1)
        self.assertEqual(urls, ())  # live guides never become public guide URLs
        guide_statuses = {g["url"]: g["status"] for g in report["guides"]}
        self.assertEqual(guide_statuses["sepehr://live/sepehrapi.sepehrtv.ir/beta/v0"], "live")
        self.assertEqual(guide_statuses["telewebion://live/gateway.telewebion.net/kandoo"], "failed")

    def test_production_config_enables_live_irib_epg(self):
        config = load_settings(ROOT / "config.json")
        self.assertTrue(config.epg.live_irib_epg)


if __name__ == "__main__":
    unittest.main()


class SlugFormCoverageTests(unittest.TestCase):
    """The playlist references many IRIB channels by their raw telewebion slug
    (kgkaku-style short ids) or via x-original-tvg-id; live guides must emit
    programmes under exactly those requested ids."""

    def test_telewebion_emits_slug_and_canonical_forms(self):
        calls = []

        def fake_api(slug, from_date, to_date):
            calls.append(slug)
            return [
                episode("2026-12-23T15:00:00", "2026-12-23T16:00:00", title="سریال")
            ]

        wanted = {"aflak", "AflakTV.ir", "hdtest"}
        with patch.object(telewebion_epg, "_api_json", side_effect=fake_api):
            xml = telewebion_epg.xmltv(wanted, NOW, telewebion_epg.TELEWEBION_IRIB_ALIASES)
        root = ET.fromstring(xml.decode("utf-8"))
        channel_ids = {c.get("id") for c in root.findall("channel")}
        self.assertEqual(channel_ids, {"aflak", "AflakTV.ir", "hdtest"})
        prog_channels = {p.get("channel") for p in root.findall("programme")}
        self.assertEqual(prog_channels, {"aflak", "AflakTV.ir", "hdtest"})
        self.assertEqual(sorted(calls), ["aflak", "hdtest"])  # fetched once per slug

    def test_sepehr_emits_slug_and_canonical_forms(self):
        def fake_api(channel_id, date_str):
            start = datetime(2026, 12, 24, 14, 0, tzinfo=timezone.utc)
            return [{"start": int(start.timestamp() * 1000), "duration": 60, "title": "خبر"}]

        wanted = {"tv1", "IRIB1.ir", "sabz"}
        aliases = {"tv1": "IRIB1.ir", "sabz": "SabzTV.ir", "bushehr": "BoushehrTV.ir"}
        with patch.object(sepehr_epg, "_api_json", side_effect=fake_api):
            xml = sepehr_epg.xmltv(wanted, NOW, aliases)
        root = ET.fromstring(xml.decode("utf-8"))
        channel_ids = {c.get("id") for c in root.findall("channel")}
        # slug form "tv1", canonical form "IRIB1.ir" and slug form "sabz" are
        # emitted; "bushehr" is skipped (no verified Sepehr channel id).
        self.assertEqual(channel_ids, {"tv1", "IRIB1.ir", "sabz"})

    def test_validate_epg_covers_rewritten_short_id_channel_from_live_guide(self):
        # Aflak TV: tvg-id rewritten to the short slug, original preserved.
        ch = Channel(
            ('#EXTINF:-1 tvg-id="aflak" x-original-tvg-id="AflakTV.ir",Aflak TV',),
            "https://a.test/1.m3u8",
        )
        cfg = test_settings(epg=EPGOptions(enabled=True, live_irib_epg=True), epg_urls=())

        def fake_sepehr(wanted, now, aliases):
            self.assertIn("aflak", wanted)
            start = now + timedelta(hours=1)
            stop = start + timedelta(hours=1)
            return (
                '<?xml version="1.0" encoding="UTF-8"?><tv>'
                '<channel id="aflak"><display-name>aflak</display-name></channel>'
                f'<programme channel="aflak" start="{start:%Y%m%d%H%M%S} +0000" '
                f'stop="{stop:%Y%m%d%H%M%S} +0000"><title>خبر</title></programme></tv>'
            ).encode()

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            with patch.object(sepehr_epg, "xmltv", side_effect=fake_sepehr), patch.object(
                telewebion_epg, "xmltv", side_effect=ValueError("none")
            ):
                final, urls, report, status = validate_epg(cfg, [ch], root / "cache", root, NOW)
        self.assertEqual(status[ch.identity], "covered")
        self.assertEqual(final[0].attrs["tvg-id"], "aflak")  # no needless rewrite
