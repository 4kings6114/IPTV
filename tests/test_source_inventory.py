import json
import tempfile
import unittest
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path

from iptv_builder.config import load_settings
from iptv_builder.project_epg import SOURCES as PROJECT_EPG_SOURCES
from tests.helpers import ROOT
from tools.source_inventory import (
    build_report,
    collect_records,
    main,
    render_markdown,
    source_record,
)


class SourceInventoryTests(unittest.TestCase):
    def test_repository_inventory_matches_configured_lists_without_duplicates(self):
        records = collect_records(ROOT)
        report = build_report(records)
        counts = report["summary"]["counts_by_pipeline"]
        main = load_settings(ROOT / "config.json")
        indian = load_settings(ROOT / "indian/config.json")
        self.assertEqual(counts["main_epg_validation"]["entries"], len(main.epg_urls))
        self.assertEqual(
            counts.get("main_alternative_streams", {}).get("entries", 0),
            len(main.alternative_sources),
        )
        self.assertEqual(
            counts.get("indian_alternative_streams", {}).get("entries", 0),
            len(indian.alternative_sources),
        )
        self.assertEqual(counts["indian_epg_validation"]["entries"], len(indian.epg_urls))
        self.assertEqual(counts["project_epg_aggregation"]["entries"], len(PROJECT_EPG_SOURCES))
        self.assertEqual(report["summary"]["duplicate_groups_within_pipeline"], 0)
        self.assertEqual(report["summary"]["duplicate_entries_within_pipeline"], 0)
        # The public header points at the combined project guide; reuse across
        # validation and publication roles is reported separately, not as a duplicate.
        self.assertGreater(report["summary"]["urls_shared_across_pipelines"], 0)

    def test_exact_repeats_and_cross_pipeline_reuse_are_distinguished(self):
        url = "https://epg.example/guide.xml.gz"
        report = build_report(
            [
                source_record(
                    url,
                    pipeline="runtime_epg",
                    kind="epg_feed",
                    origin="config.json:epg_urls[0]",
                ),
                source_record(
                    url,
                    pipeline="runtime_epg",
                    kind="epg_feed",
                    origin="config.json:epg_urls[1]",
                ),
                source_record(
                    url,
                    pipeline="project_epg",
                    kind="epg_feed",
                    origin="project_epg.py:SOURCES[0]",
                ),
            ]
        )
        self.assertEqual(report["summary"]["duplicate_groups_within_pipeline"], 1)
        self.assertEqual(report["summary"]["duplicate_entries_within_pipeline"], 1)
        self.assertEqual(report["summary"]["urls_shared_across_pipelines"], 1)
        self.assertEqual(report["duplicates_within_pipeline"][0]["pipeline"], "runtime_epg")
        self.assertEqual(report["shared_across_pipelines"][0]["pipelines"], ["project_epg", "runtime_epg"])

    def test_credentials_and_signed_query_values_are_redacted(self):
        record = source_record(
            "https://user:password@epg.example/guide.xml?token=do-not-publish",
            pipeline="runtime_epg",
            kind="epg_feed",
            origin="test",
        )
        report = build_report([record])
        serialized = json.dumps(report)
        markdown = render_markdown(report)
        for secret in ("user", "password", "do-not-publish"):
            self.assertNotIn(secret, serialized)
            self.assertNotIn(secret, markdown)
        self.assertIn("url_fingerprint", serialized)

    def test_cli_writes_json_and_markdown_and_can_gate_duplicates(self):
        with tempfile.TemporaryDirectory() as tmp, redirect_stdout(StringIO()):
            out = Path(tmp) / "audit"
            result = main(
                ["--root", str(ROOT), "--output-dir", str(out), "--fail-on-duplicates"]
            )
            self.assertEqual(result, 0)
            data = json.loads((out / "sources.json").read_text(encoding="utf-8"))
            self.assertEqual(data["summary"]["duplicate_groups_within_pipeline"], 0)
            self.assertIn("Full inventory", (out / "sources.md").read_text(encoding="utf-8"))


if __name__ == "__main__":
    unittest.main()
