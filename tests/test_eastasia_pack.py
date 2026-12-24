"""Independent East Asia playlist: config, build guards, staging, EPG and dashboard."""

import gzip
import hashlib
import json
import tempfile
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

from build_eastasia import EASTASIA_COUNTRIES, build
from iptv_builder.catalog import COUNTRY_GROUP_LABELS
from iptv_builder.config import load_settings
from iptv_builder.dashboard import render_dashboard
from iptv_builder.m3u import render_m3u
from iptv_builder.project_epg import create as create_project_epg
from iptv_builder.site import stage_site
from iptv_builder.storage import json_text, read_json
from iptv_builder.user_guide import render_user_guide
from tests.helpers import channel

ROOT = Path(__file__).resolve().parents[1]


def guide_xml(*ids):
    from datetime import datetime, timedelta, timezone

    now = datetime.now(timezone.utc)
    start = (now - timedelta(hours=1)).strftime("%Y%m%d%H%M%S +0000")
    stop = (now + timedelta(hours=2)).strftime("%Y%m%d%H%M%S +0000")
    root = ET.Element("tv")
    for identifier in ids:
        ch = ET.SubElement(root, "channel", {"id": identifier})
        ET.SubElement(ch, "display-name").text = identifier
        p = ET.SubElement(
            root,
            "programme",
            {"channel": identifier, "start": start, "stop": stop},
        )
        ET.SubElement(p, "title").text = "Schedule"
    root[:] = sorted(root, key=lambda item: item.tag != "channel")
    return ET.tostring(root, encoding="utf-8")


class EastAsiaConfigTests(unittest.TestCase):
    def test_config_enables_exactly_the_seven_countries_with_sources_and_epg(self):
        settings = load_settings(ROOT / "eastasia/config.json")
        self.assertEqual(tuple(sorted(settings.allowed_countries)), EASTASIA_COUNTRIES)
        self.assertEqual(settings.country_groups, EASTASIA_COUNTRIES)
        self.assertEqual(settings.blocked_countries, ())
        sources = settings.sources()
        self.assertEqual(len(sources), 7)
        self.assertEqual({source.country for source in sources}, set(EASTASIA_COUNTRIES))
        for source in sources:
            self.assertTrue(source.url.startswith("https://"))
            self.assertIn(f"/streams/{source.country}.m3u", source.url)
        epg = set(settings.epg_urls)
        for cc in ("kr", "tw", "th", "hk", "cn", "jp"):
            self.assertIn(f"https://iptv-epg.org/files/epg-{cc}.xml.gz", epg)
        self.assertIn(
            "https://epgshare01.online/epgshare01/epg_ripper_MN1.xml.gz", epg
        )
        # The empty manual input exists so the builder never reads a directory.
        self.assertTrue((ROOT / "eastasia/channels.m3u").is_file())

    def test_country_group_labels_are_persian_for_all_seven(self):
        self.assertEqual(set(COUNTRY_GROUP_LABELS), set(EASTASIA_COUNTRIES))
        for label in COUNTRY_GROUP_LABELS.values():
            self.assertTrue(label.strip())

    def test_country_groups_setting_validates_codes(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "config.json"
            base = json.loads((ROOT / "eastasia/config.json").read_text(encoding="utf-8"))
            base["country_groups"] = ["kr", "not-a-code"]
            path.write_text(json.dumps(base), encoding="utf-8")
            with self.assertRaises(ValueError):
                load_settings(path)

    def test_main_playlist_config_keeps_blocking_the_east_asia_countries(self):
        # The independent East Asia list must not leak into the main playlist.
        main = load_settings(ROOT / "config.json")
        for cc in EASTASIA_COUNTRIES:
            if cc == "mn":
                continue  # never part of the main allowlist anyway
            self.assertIn(cc, main.blocked_countries)
        self.assertNotIn("kr", main.allowed_countries)
        self.assertEqual(main.country_groups, ())


class EastAsiaBuildGuardTests(unittest.TestCase):
    def _config(self, tmp, **changes):
        base = json.loads((ROOT / "eastasia/config.json").read_text(encoding="utf-8"))
        base.update(changes)
        path = Path(tmp) / "config.json"
        path.write_text(json.dumps(base), encoding="utf-8")
        (Path(tmp) / "channels.m3u").write_text("#EXTM3U\n", encoding="utf-8")
        return path

    def test_wrong_country_set_or_blocked_countries_are_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            bad = self._config(tmp, allowed_countries=["kr", "jp"])
            with self.assertRaises(ValueError):
                build(bad, Path(tmp) / "out", dry_run=True)
        with tempfile.TemporaryDirectory() as tmp:
            bad = self._config(tmp, blocked_countries=["cn"])
            with self.assertRaises(ValueError):
                build(bad, Path(tmp) / "out", dry_run=True)
        with tempfile.TemporaryDirectory() as tmp:
            bad = self._config(tmp, stream_template="", extra_sources=[])
            with self.assertRaises(ValueError):
                build(bad, Path(tmp) / "out", dry_run=True)


class EastAsiaStagingTests(unittest.TestCase):
    def _stage(self, tmp):
        root = Path(tmp)
        source, output = root / "source", root / "site"
        source.mkdir()
        item = channel()
        snapshot = {
            "generated_at": "2026-12-24T10:00:00+00:00",
            "channels": 1,
            "channel_catalog": [{"identity": item.identity, "name": item.name}],
            "personalization": {"managed_files": []},
        }
        runtime = {**snapshot, "status": "unchanged", "checked_links": 0, "cached_links": 1}
        (source / "playlist.m3u").write_text(render_m3u([item]), encoding="utf-8")
        (source / "build_report.json").write_text(json_text(snapshot), encoding="utf-8")
        (source / "runtime.json").write_text(json_text(runtime), encoding="utf-8")
        east = source / "eastasia"
        east.mkdir()
        kbs = channel(
            name="KBS1",
            tvg_id="KBS1.kr",
            url="https://streams.test/kbs1.m3u8",
            group="کرهٔ جنوبی",
        ).with_attribute("tvg-country", "kr")
        (east / "playlist.m3u").write_text(render_m3u([kbs]), encoding="utf-8")
        return source, output

    def test_site_stages_eastasia_playlists_catalog_and_dashboard_panel(self):
        with tempfile.TemporaryDirectory() as tmp:
            source, output = self._stage(tmp)
            stage_site(source, source / "runtime.json", output)
            staged = output / "eastasia/playlist.m3u"
            self.assertTrue(staged.is_file())
            report = read_json(output / "build_report.json")
            catalog = report["eastasia_catalog"]
            self.assertEqual(len(catalog), 1)
            self.assertEqual(catalog[0]["country"], "kr")
            self.assertEqual(catalog[0]["group"], "کرهٔ جنوبی")
            self.assertEqual(report["site"]["eastasia_playlists"], ["eastasia/playlist.m3u"])
            dashboard = (output / "index.html").read_text(encoding="utf-8")
            self.assertIn('id="eastasia-panel"', dashboard)
            self.assertIn("پلی‌لیست مستقل شرق آسیا", dashboard)
            # The eastasia playlist never joins the main manifest/editor data.
            manifest = read_json(output / "publication.json")
            self.assertNotIn("eastasia/playlist.m3u", manifest.get("files", {}))

    def test_eastasia_rows_get_programmes_from_the_digest_verified_guide(self):
        with tempfile.TemporaryDirectory() as tmp:
            source, output = self._stage(tmp)
            epg_dir = source / ".cache/iptv/project-epg"
            epg_dir.mkdir(parents=True)
            from datetime import datetime, timedelta, timezone

            now = datetime.now(timezone.utc)
            start = (now - timedelta(hours=1)).strftime("%Y%m%d%H%M%S +0000")
            stop = (now + timedelta(hours=2)).strftime("%Y%m%d%H%M%S +0000")
            body = (
                '<?xml version="1.0" encoding="UTF-8"?>\n<tv>'
                '<programme channel="KBS1.kr" start="' + start + '" stop="' + stop + '">'
                "<title>Morning News</title></programme></tv>"
            ).encode("utf-8")
            guide = epg_dir / "guide.xml.gz"
            guide.write_bytes(gzip.compress(body))
            (epg_dir / "coverage.json").write_text(
                json.dumps({"sha256": hashlib.sha256(guide.read_bytes()).hexdigest()}),
                encoding="utf-8",
            )
            stage_site(source, source / "runtime.json", output)
            report = read_json(output / "build_report.json")
            rows = report["eastasia_catalog"]
            self.assertEqual(rows[0]["programmes"][0]["title"], "Morning News")

    def test_eastasia_guide_flag_requires_matching_digest_and_staged_playlist(self):
        with tempfile.TemporaryDirectory() as tmp:
            source, output = self._stage(tmp)
            epg_dir = source / ".cache/iptv/project-epg"
            epg_dir.mkdir(parents=True)
            guide = epg_dir / "guide.xml.gz"
            eastasia_guide = epg_dir / "eastasia-guide.xml.gz"
            guide.write_bytes(b"main-guide")
            eastasia_guide.write_bytes(b"eastasia-guide")
            coverage = {
                "sha256": hashlib.sha256(guide.read_bytes()).hexdigest(),
                "eastasia_sha256": hashlib.sha256(eastasia_guide.read_bytes()).hexdigest(),
                "playlists": {
                    "main": {"missing_ids": []},
                    "eastasia": {"missing_ids": []},
                },
            }
            (epg_dir / "coverage.json").write_text(json.dumps(coverage), encoding="utf-8")
            stage_site(source, source / "runtime.json", output)
            report = read_json(output / "build_report.json")
            self.assertEqual(report["site"]["eastasia_guide_file"], "eastasia/guide.xml.gz")


class EastAsiaProjectEpgTests(unittest.TestCase):
    def test_create_writes_compact_eastasia_guide_only_for_matching_ids(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            main_m3u = root / "main.m3u"
            east_m3u = root / "eastasia.m3u"
            main_m3u.write_text(
                '#EXTM3U\n#EXTINF:-1 tvg-id="Main.us",Main\nhttps://a.test/m.m3u8\n',
                encoding="utf-8",
            )
            east_m3u.write_text(
                '#EXTM3U\n#EXTINF:-1 tvg-id="KBS1.kr",KBS1\nhttps://a.test/k.m3u8\n',
                encoding="utf-8",
            )

            def fake_fetch(_url, dest):
                dest.write_bytes(gzip.compress(guide_xml("KBS1.kr", "Main.us", "Other.tw")))

            out = root / "epg"
            report = create_project_epg(
                {"main": main_m3u, "indian": root / "missing.m3u", "eastasia": east_m3u},
                out,
                sources=("https://fake.test/g.xml.gz",),
                fetch=fake_fetch,
            )
            east_guide = out / "eastasia-guide.xml.gz"
            self.assertTrue(east_guide.is_file())
            self.assertEqual(report["eastasia_sha256"], hashlib.sha256(east_guide.read_bytes()).hexdigest())
            self.assertEqual(report["eastasia_covered"], 1)
            body = gzip.decompress(east_guide.read_bytes()).decode("utf-8")
            self.assertIn('channel="KBS1.kr"', body)
            self.assertNotIn('channel="Main.us"', body)
            # A missing eastasia playlist must never break the main guide.
            out2 = root / "epg2"
            report2 = create_project_epg(
                {"main": main_m3u, "indian": root / "missing.m3u", "eastasia": root / "missing2.m3u"},
                out2,
                sources=("https://fake.test/g.xml.gz",),
                fetch=fake_fetch,
            )
            self.assertNotIn("eastasia_sha256", report2)
            self.assertTrue((out2 / "guide.xml.gz").is_file())


class EastAsiaDashboardAndGuideTests(unittest.TestCase):
    def test_dashboard_renders_country_summary_search_and_guide_link(self):
        html = render_dashboard(
            {
                "channels": 1,
                "channel_catalog": [],
                "eastasia_catalog": [
                    {"name": "KBS1", "group": "کرهٔ جنوبی", "country": "kr", "language": "ko", "identity": "kbs1.kr"},
                    {"name": "NHK", "group": "ژاپن", "country": "jp", "language": "ja", "identity": "nhk.jp"},
                ],
                "site": {
                    "eastasia_playlists": ["eastasia/playlist.m3u", "eastasia/playlist-stable.m3u"],
                    "eastasia_guide_file": "eastasia/guide.xml.gz",
                },
            }
        )
        for needle in (
            'id="eastasia-panel"',
            "eastasiaNames={kr:'کرهٔ جنوبی',tw:'تایوان',th:'تایلند',hk:'هنگ‌کنگ',cn:'چین',jp:'ژاپن',mn:'مغولستان'}",
            "شبکهٔ مستقل شرق آسیا",
            "eastasia/playlist.m3u",
            "eastasia/playlist-stable.m3u",
            "eastasia/guide.xml.gz",
        ):
            self.assertIn(needle, html, needle)

    def test_user_guide_mentions_the_eastasia_playlist(self):
        html = render_user_guide({})
        self.assertIn("eastasia/playlist.m3u", html)
        self.assertIn("مغولستان", html)


class EastAsiaStageGeneratedFilesTests(unittest.TestCase):
    def test_allowlist_adds_eastasia_files_only_after_success(self):
        from tools.stage_generated_files import build_names

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "build_report.json").write_text(
                json_text({"personalization": {"managed_files": []}}), encoding="utf-8"
            )
            without = build_names(root, None, None)
            self.assertFalse(any(name.startswith("eastasia/") for name in without))
            with_east = build_names(root, None, "success")
            self.assertIn("eastasia/playlist.m3u", with_east)
            self.assertIn("eastasia/publication.json", with_east)
            failed = build_names(root, None, "failure")
            self.assertFalse(any(name.startswith("eastasia/") for name in failed))


class PipelineSkipSafetyTests(unittest.TestCase):
    def test_commit_step_and_stage_chain_are_guarded_when_pipeline_skips(self):
        workflow = (ROOT / ".github/workflows/main.yml").read_text(encoding="utf-8")
        commit = workflow.split("- name: Commit and push generated files only", 1)[1]
        self.assertIn("PIPELINE_SKIPPED: ${{ steps.pipeline.outputs.skip }}", commit)
        self.assertIn("Pipeline gate skipped the build; nothing to publish", commit)
        stage = workflow.split("- name: Stage Pages with latest telemetry", 1)[1]
        self.assertIn("if: steps.pipeline.outputs.skip != 'true'", stage.split("run:", 1)[0])
        guide = workflow.split("- name: Include last valid project guide in Pages", 1)[1]
        self.assertIn("if: steps.pipeline.outputs.skip != 'true'", guide.split("run:", 1)[0])
        upload = workflow.split("- name: Upload Pages artifact", 1)[1]
        self.assertIn("if: steps.pipeline.outputs.skip != 'true'", upload.split("uses:", 1)[0])

    def test_eastasia_inputs_participate_in_the_pipeline_skip_fingerprint(self):
        from tools.pipeline_gate import LOCAL_INPUTS

        for name in (
            "eastasia/config.json",
            "eastasia/channels.m3u",
            "eastasia/exclude.txt",
            "eastasia/overrides.json",
        ):
            self.assertIn(name, LOCAL_INPUTS)


if __name__ == "__main__":
    unittest.main()
