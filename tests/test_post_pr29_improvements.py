"""Unit tests for post-PR #29 improvements (items 1, 2, 4, and 5)."""

import gzip
import tempfile
import unittest
from datetime import datetime, timezone
from pathlib import Path
from unittest import mock

from iptv_builder import builder, project_epg, telegram
from iptv_builder import catalog as g
from iptv_builder.classification import classify
from iptv_builder.m3u import parse
from local_bot.iptv_bot.views import compact_report

ROOT = Path(__file__).resolve().parent.parent


class SinglePassProjectEpgTests(unittest.TestCase):
    def setUp(self):
        self.now = datetime(2026, 12, 5, 19, 0, tzinfo=timezone.utc)

    def _write_playlist(self, directory: Path, entries: list[tuple[str, str]]) -> Path:
        lines = ["#EXTM3U"]
        for idx, (tvg_id, name) in enumerate(entries):
            lines.append(f'#EXTINF:-1 tvg-id="{tvg_id}",{name}')
            lines.append(f"https://example.test/live/{idx}.m3u8")
        path = directory / "playlist.m3u"
        path.write_text("\n".join(lines) + "\n", encoding="utf-8")
        return path

    def test_single_pass_rewrites_aliases_and_preserves_source_priority(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            main = self._write_playlist(
                root,
                [
                    ("IRIBTV1.ir", "IRIB TV1"),
                    ("IRIBTV1.ir@HD", "IRIB TV1 HD"),
                    ("Other.us", "Other"),
                ],
            )
            src1 = (
                b'<?xml version="1.0" encoding="utf-8"?><tv>'
                b'<channel id="iribtv1.ir"><display-name>TV1</display-name></channel>'
                b'<channel id="Noise.us"><display-name>Noise</display-name></channel>'
                b'<programme start="20261205180000 +0000" stop="20261205200000 +0000" '
                b'channel="Noise.us"><title>Ignored</title></programme>'
                b'<programme start="20261205180000 +0000" stop="20261205200000 +0000" '
                b'channel="iribtv1.ir"><title>First Show</title></programme>'
                b'<programme start="20261205200000 +0000" stop="20261205210000 +0000" '
                b'channel="iribtv1.ir"><title>Second Show</title></programme>'
                b"</tv>"
            )
            src2 = (
                b'<?xml version="1.0" encoding="utf-8"?><tv>'
                b'<channel id="IRIBTV1.ir"><display-name>TV1 Low</display-name></channel>'
                b'<channel id="Other.us"><display-name>Other</display-name></channel>'
                b'<programme start="20261205180000 +0000" stop="20261205200000 +0000" '
                b'channel="IRIBTV1.ir"><title>Must Not Override</title></programme>'
                b'<programme start="20261205180000 +0000" stop="20261205200000 +0000" '
                b'channel="Other.us"><title>Other Show</title></programme>'
                b"</tv>"
            )
            payloads = {
                "https://s1.test/a.xml.gz": gzip.compress(src1),
                "https://s2.test/b.xml": src2,
            }

            def fake_fetch(url, dest):
                dest.write_bytes(payloads[url])

            out = root / "epg"
            meta = project_epg.create(
                {"main": main},
                out,
                sources=list(payloads),
                now=self.now,
                fetch=fake_fetch,
            )
            xml_text = gzip.decompress((out / "guide.xml.gz").read_bytes()).decode("utf-8")
            self.assertIn('channel="IRIBTV1.ir"', xml_text)
            self.assertIn('channel="IRIBTV1.ir@HD"', xml_text)
            self.assertIn("First Show", xml_text)
            self.assertIn("Second Show", xml_text)
            self.assertLess(xml_text.index("First Show"), xml_text.index("Second Show"))
            self.assertIn("Other Show", xml_text)
            self.assertNotIn("Ignored", xml_text)
            self.assertNotIn("Must Not Override", xml_text)
            self.assertEqual(meta["sources"][0]["channels"], 2)
            self.assertEqual(meta["sources"][0]["programmes"], 4)
            self.assertEqual(meta["sources"][1]["channels"], 1)
            self.assertEqual(meta["sources"][1]["programmes"], 1)

    def test_single_pass_rejects_malformed_tail_and_cleans_spool(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            main = self._write_playlist(root, [("Ch1.us", "Ch1"), ("Ch2.us", "Ch2")])
            broken = (
                b'<?xml version="1.0" encoding="utf-8"?><tv>'
                b'<channel id="Ch1.us"><display-name>Ch1</display-name></channel>'
                b'<programme start="20261205180000 +0000" stop="20261205200000 +0000" '
                b'channel="Ch1.us"><title>Before Corruption</title></programme>'
                b"<programme><unclosed>"
            )
            valid = (
                b'<?xml version="1.0" encoding="utf-8"?><tv>'
                b'<channel id="Ch2.us"><display-name>Ch2</display-name></channel>'
                b'<programme start="20261205180000 +0000" stop="20261205200000 +0000" '
                b'channel="Ch2.us"><title>Healthy</title></programme>'
                b"</tv>"
            )
            payloads = {"https://bad.test/a.xml": broken, "https://good.test/b.xml": valid}

            out = root / "epg"
            meta = project_epg.create(
                {"main": main},
                out,
                sources=list(payloads),
                now=self.now,
                fetch=lambda url, dest: dest.write_bytes(payloads[url]),
            )
            xml_text = gzip.decompress((out / "guide.xml.gz").read_bytes()).decode("utf-8")
            self.assertEqual(meta["sources"][0]["status"], "failed")
            self.assertEqual(meta["sources"][1]["status"], "ok")
            self.assertNotIn("Before Corruption", xml_text)
            self.assertIn("Healthy", xml_text)
            self.assertEqual(list(out.glob("epg-*")), [])

    def test_single_pass_skips_timestamp_parsing_for_unmatched_channels(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            main = self._write_playlist(root, [("Wanted.us", "Wanted")])
            xml = (
                b'<?xml version="1.0" encoding="utf-8"?><tv>'
                b'<channel id="Wanted.us"><display-name>Wanted</display-name></channel>'
                b'<channel id="Noise.us"><display-name>Noise</display-name></channel>'
                + (
                    b'<programme start="20261205180000 +0000" stop="20261205200000 +0000" '
                    b'channel="Noise.us"><title>Noise</title></programme>'
                )
                * 25
                + b'<programme start="20261205180000 +0000" stop="20261205200000 +0000" '
                b'channel="Wanted.us"><title>Hit</title></programme></tv>'
            )
            real_pt = project_epg.programme_time
            with mock.patch.object(project_epg, "programme_time", side_effect=real_pt) as spy:
                project_epg.create(
                    {"main": main},
                    root / "epg",
                    sources=["https://s.test/a.xml"],
                    now=self.now,
                    fetch=lambda _url, dest: dest.write_bytes(xml),
                )
            self.assertEqual(spy.call_count, 1)


class SummaryReportAndVisibilityTests(unittest.TestCase):
    def _sample_report(self, *, epg_enabled: bool = True) -> dict:
        epg = (
            {
                "enabled": True,
                "covered": 1850,
                "missing": 3128,
                "rewritten_ids": 129,
                "missing_channels": [{"name": "Secret Huge List"}],
                "guides": [
                    {
                        "url": "https://example.test/g1.xml.gz",
                        "status": "fresh",
                        "channels": 500,
                        "coverage": {"covered": 120},
                    },
                    {
                        "url": "https://example.test/g2.xml.gz",
                        "status": "cached",
                        "channels": 300,
                        "coverage": {"covered": 80},
                    },
                    {
                        "url": "https://example.test/g3.xml.gz",
                        "status": "failed",
                        "channels": 0,
                    },
                ],
            }
            if epg_enabled
            else {"enabled": False}
        )
        return {
            "generated_at": "2026-12-05T19:00:00+00:00",
            "channels": 4978,
            "added": 1,
            "removed": 7,
            "changed_urls": 1,
            "upgraded": 0,
            "downgraded": 1,
            "recovered": 24,
            "retained_unverified": 0,
            "checked_links": 1753,
            "cached_links": 6339,
            "cached_dead_links": 1137,
            "unavailable_links": [{"name": "x"}, {"name": "y"}],
            "health": {"healthy": 6373},
            "sources": [
                {"url": "https://s1.test", "status": "fresh"},
                {"url": "https://s2.test", "status": "cached"},
                {"url": "https://s3.test", "status": "error"},
            ],
            "epg": epg,
            "groups": {"فارسی - تلویزیون": 98},
            "profiles": {},
            "alternatives": {"channels_with_alternative": 765},
            "channel_catalog": [],
            "changes": {},
            "important_alerts": [],
            "epg_gaps": {},
        }

    def test_summary_report_includes_compact_epg_and_sources_without_missing_list(self):
        summary = builder.summary_report(self._sample_report(epg_enabled=True))
        self.assertEqual(summary["checked_links"], 1753)
        self.assertEqual(summary["cached_links"], 6339)
        self.assertEqual(summary["cached_dead_links"], 1137)
        self.assertEqual(summary["unavailable_count"], 2)
        self.assertEqual(summary["sources"], {"total": 3, "fresh": 1, "cached": 1, "failed": 1})
        self.assertTrue(summary["epg"]["enabled"])
        self.assertEqual(summary["epg"]["covered"], 1850)
        self.assertEqual(summary["epg"]["missing"], 3128)
        self.assertEqual(summary["epg"]["rewritten_ids"], 129)
        self.assertEqual(summary["epg"]["guides_total"], 3)
        self.assertEqual(summary["epg"]["guides_fresh"], 1)
        self.assertEqual(summary["epg"]["guides_cached"], 1)
        self.assertEqual(summary["epg"]["guides_failed"], 1)
        self.assertNotIn("missing_channels", summary["epg"])
        self.assertEqual(summary["epg"]["guides"][0]["covered"], 120)
        self.assertEqual(summary["epg"]["guides"][2]["covered"], 0)
        # Compatible with local Telegram bot snapshot parser.
        compacted = compact_report(summary)
        self.assertEqual(compacted["channels"], 4978)

    def test_summary_report_when_epg_disabled(self):
        summary = builder.summary_report(self._sample_report(epg_enabled=False))
        self.assertEqual(summary["epg"], {"enabled": False})

    def test_stats_text_and_telegram_show_epg_and_dead_backoff(self):
        report = self._sample_report(epg_enabled=True)
        stats = builder._stats_text(report)
        self.assertIn("EPG: 1850/4978 covered (37.2%) | Missing: 3128 | Rewritten IDs: 129", stats)
        msg = telegram.message_text(report, "owner/repo", "123")
        self.assertIn("بک‌آف مرده: 1137", msg)
        self.assertIn("پوشش EPG: 1850/4978 (37.2%) | بدون EPG: 3128", msg)

    def test_stats_text_surfaces_new_health_signals(self):
        report = self._sample_report(epg_enabled=True)
        report["quarantined"] = 3
        report["at_risk"] = {
            "count": 12,
            "channels": [{"name": "Edge TV", "status": "restricted", "reason": "HTTP 403"}],
        }
        report["uptime"] = {"average": 97, "observed_channels": 4000, "days_min": 7}
        report["stable"] = {"channels": 1200, "uptime_min": 90, "days_min": 7}
        report["geo_probe"] = {
            "checked": 600,
            "geo_blocked": 140,
            "blocked_everywhere": 420,
        }
        report["alternative_suggestions"] = {
            "count": 2,
            "suggestions": [{"name": "Star Plus", "suggested_url": "https://q.test/x"}],
        }
        report["epg"]["name_suggestions"] = [
            {"name": "Zee TV", "candidates": ["guide.zee", "guide.zee2"]}
        ]
        stats = builder._stats_text(report)
        self.assertIn("| Quarantined: 3", stats)
        self.assertIn("At risk: 12 published links failing now", stats)
        self.assertIn("Edge TV (restricted)", stats)
        self.assertIn("Uptime: avg 97% over 4000 channels", stats)
        self.assertIn("Stable list: 1200 channels", stats)
        self.assertIn("Geo probe: 600 restricted links rechecked", stats)
        self.assertIn("healthy from another region: 140", stats)
        self.assertIn("Alternative suggestions: 2 cross-identity", stats)
        self.assertIn("EPG suggestions: 1 pending manual aliases", stats)
        # Without the new keys the classic lines stay byte-identical.
        plain = builder._stats_text(self._sample_report(epg_enabled=True))
        for absent in ("Quarantined:", "At risk:", "Uptime:", "Stable list:", "Geo probe:"):
            self.assertNotIn(absent, plain)

    def test_summary_carries_epg_suggestions_and_aliases(self):
        report = self._sample_report(epg_enabled=True)
        report["epg"]["name_suggestions"] = [
            {"identity": "id:z.in", "name": "Zee", "id": "z.in", "candidates": ["guide.z"]}
        ]
        report["epg"]["aliases"] = {"old.in": "guide.old"}
        summary = builder.summary_report(report)
        self.assertEqual(len(summary["epg"]["suggestions"]), 1)
        self.assertEqual(summary["epg"]["suggestions"][0]["name"], "Zee")
        self.assertEqual(summary["epg"]["aliases"], {"old.in": "guide.old"})

    def test_stats_text_breaks_down_missing_alternatives(self):
        report = self._sample_report(epg_enabled=False)
        report["alternatives"] = {
            "channels_with_alternative": 2,
            "channels_without_alternative": 3,
            "missing_no_candidate": 1,
            "missing_no_healthy_candidate": 1,
            "missing_no_selectable_candidate": 0,
            "missing_primary_unhealthy": 1,
        }
        stats = builder._stats_text(report)
        self.assertIn("Channels with manual alternative: 2", stats)
        self.assertIn(
            "Without alternative: 3 (no candidate: 1 | no healthy candidate: 1"
            " | candidate taken: 0 | primary unhealthy: 1)",
            stats,
        )
        # Without the breakdown keys (older report) only the total is printed.
        report["alternatives"] = {"channels_with_alternative": 2}
        stats = builder._stats_text(report)
        self.assertNotIn("Without alternative:", stats)


class ClassificationAndManualTests(unittest.TestCase):
    def test_movies_category_refined_by_specific_channel_name(self):
        self.assertEqual(classify("Pluto TV Action", "", "", "Movies"), g.MOV_ACT)
        self.assertEqual(classify("Pluto TV Horror", "", "", "Movies"), g.MOV_HOR)
        self.assertEqual(classify("Pluto TV Comedy", "", "", "Movies"), g.SERIES)
        self.assertEqual(classify("Pluto TV Documentaries", "", "", "Movies"), g.DOC_OTHER)
        self.assertEqual(classify("70s Cinema", "", "", "Movies"), g.MOV_CLASS)
        self.assertEqual(classify("Pluto TV Romance", "", "", "Movies"), g.MOV_EN)

    def test_pluto_and_international_keywords_reduce_other(self):
        self.assertEqual(classify("PFL MMA – Pluto TV"), g.SPORT)
        self.assertEqual(classify("Top Gear – Pluto TV"), g.SPORT)
        self.assertEqual(classify("Super! Spongebob – Pluto TV"), g.KIDS_EU)
        self.assertEqual(classify("Anime – Pluto TV"), g.KIDS_EU)
        self.assertEqual(classify("The Pet Collective – Pluto TV"), g.ANIMALS)
        self.assertEqual(classify("Storia – Pluto TV"), g.DOC_OTHER)
        self.assertEqual(classify("Affare Fatto – Pluto TV"), g.LIFE)
        self.assertEqual(classify("VH1+ Canzoni Italiane – Pluto TV"), g.MUS_OTHER)
        self.assertEqual(classify("BBC Drama"), g.SERIES)
        self.assertEqual(classify("AMC en Espanol (1080p)", "us", "es"), g.MOV_LATAM)
        self.assertEqual(classify("Nasim", "ir", "fa"), g.FA_MOV)
        # Preserve explicit language invariant for music.
        self.assertEqual(classify("Example Music", "us", "es"), g.MUS_OTHER)

    def test_manual_m3u_cleaned_safely(self):
        entries = parse((ROOT / "manual.m3u").read_text(encoding="utf-8"))
        urls = [c.request_url for c in entries]
        self.assertEqual(len(urls), len(set(urls)))
        self.assertIn("https://live2.snn.ir/hls/snn2_hd720/index.m3u8", urls)
        self.assertNotIn(
            "http://204.11.235.251:1935/live_transcoder/ngrp:mohabat.stream_all/playlist.m3u8",
            urls,
        )
        self.assertNotIn("https://2gblive.akamaized.net/hls/live/2033805/2GB/index.m3u8", urls)


if __name__ == "__main__":
    unittest.main()
