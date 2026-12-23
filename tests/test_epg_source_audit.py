"""Offline tests for the read-only EPG source audit tool."""

import io
import json
import tempfile
import unittest
from contextlib import redirect_stdout
from pathlib import Path

from tools import epg_source_audit

GUIDES = [
    {"url": "https://good.test/guide.xml", "status": "fresh", "channels": 100, "covered": 90},
    {"url": "https://dead.test/guide.xml", "status": "failed", "channels": 0, "covered": 0},
    {"url": "https://empty.test/guide.xml", "status": "fresh", "channels": 45, "covered": 0},
]


class EpgSourceAuditTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.report = self.root / "build_summary.json"
        self.report.write_text(
            json.dumps({"generated_at": "2026-12-23T00:00:00+00:00", "epg": {"guides": GUIDES}}),
            encoding="utf-8",
        )

    def run_audit(self, *argv):
        buffer = io.StringIO()
        with redirect_stdout(buffer):
            code = epg_source_audit.main(list(argv))
        return code, buffer.getvalue()

    def test_flags_failed_and_zero_covered_but_not_healthy_sources(self):
        code, output = self.run_audit("--report", str(self.report))
        self.assertEqual(code, 0)
        self.assertIn("Prune candidates", output)
        self.assertIn("https://dead.test/guide.xml", output.split("Prune candidates", 1)[1])
        self.assertIn("https://empty.test/guide.xml", output.split("Prune candidates", 1)[1])
        flagged = output.split("Prune candidates", 1)[1]
        self.assertNotIn("https://good.test/guide.xml", flagged)
        self.assertIn("[failed in 1 run(s)]", flagged)
        self.assertIn("[zero-covered in 1 run(s)]", flagged)

    def test_missing_report_fails_cleanly(self):
        code, _output = self.run_audit("--report", str(self.root / "nope.json"))
        self.assertEqual(code, 1)

    def test_verdict_requires_every_examined_run_to_be_bad(self):
        good = {"status": "fresh", "covered": 5}
        bad = {"status": "failed", "covered": 0}
        zero = {"status": "fresh", "covered": 0}
        self.assertEqual(epg_source_audit.guide_verdict([bad, bad]), "failed")
        self.assertEqual(epg_source_audit.guide_verdict([zero, zero]), "zero-covered")
        self.assertEqual(epg_source_audit.guide_verdict([zero, good]), "ok")
        self.assertEqual(epg_source_audit.guide_verdict([bad, good]), "ok")


if __name__ == "__main__":
    unittest.main()
