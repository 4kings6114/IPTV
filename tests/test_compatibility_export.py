import tempfile
import unittest
from pathlib import Path

from iptv_builder.compatibility import audit
from iptv_builder.compatibility_export import PROJECT_GUIDE, export, single_guide_playlist
from iptv_builder.m3u import attributes, parse, render_m3u
from tests.helpers import channel


class CompatibilityExportTests(unittest.TestCase):
    def test_rewrites_only_guide_and_preserves_headers_and_other_attributes(self):
        original = render_m3u(
            [
                channel(name="News", directives=("#EXTVLCOPT:http-referrer=https://site.test/",)),
                channel(
                    name="Kids",
                    tvg_id="Kids.us",
                    url="https://stream.test/live?mode=1|User-Agent=Test",
                    directives=("#KODIPROP:inputstream.adaptive.license_type=drm",),
                ),
            ],
            ("https://one.test/guide.xml", "https://two.test/guide.xml"),
        )
        original = original.replace(
            "#EXTM3U ", '#EXTM3U custom="kept" x-tvg-url="https://old.test/guide" ', 1
        )
        output = single_guide_playlist(original)
        header = attributes(output.splitlines()[0])
        self.assertEqual(header["custom"], "kept")
        self.assertEqual(header["url-tvg"], PROJECT_GUIDE)
        self.assertEqual(header["x-tvg-url"], PROJECT_GUIDE)
        self.assertEqual(original.partition("\n")[2], output.partition("\n")[2])
        self.assertEqual(
            [(c.ext, c.url) for c in parse(original)], [(c.ext, c.url) for c in parse(output)]
        )

    def test_rejects_unsafe_or_ambiguous_header_and_guide(self):
        original = render_m3u([channel()])
        for guide in (
            "https://host.test/guide?token=secret",
            'https://host.test/"x',
            "javascript:foo",
        ):
            with self.subTest(guide=guide), self.assertRaises(ValueError):
                single_guide_playlist(original, guide)
        with self.assertRaises(ValueError):
            single_guide_playlist(original.replace("#EXTM3U", "#EXTM3U url-tvg=unquoted", 1))
        with self.assertRaises(ValueError):
            single_guide_playlist("#EXTM3U\n")

    def test_never_overwrites_original_or_existing_output(self):
        with tempfile.TemporaryDirectory() as tmp:
            source = Path(tmp) / "main.m3u"
            source.write_text(render_m3u([channel()]))
            before = source.read_bytes()
            with self.assertRaises(ValueError):
                export(source, source)
            output = Path(tmp) / "new.m3u"
            self.assertEqual(export(source, output), 1)
            with self.assertRaises(ValueError):
                export(source, output)
            self.assertEqual(source.read_bytes(), before)
            self.assertEqual(audit(output)["x_tvg_urls"], 1)

    def test_audit_warns_without_exposing_urls_or_header_values(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "list.m3u"
            path.write_text(
                render_m3u(
                    [channel(directives=("#EXTVLCOPT:http-user-agent=SecretAgent",))],
                    ("https://epg.test/1", "https://epg.test/2"),
                )
            )
            result = audit(path)
            self.assertEqual(result["features"]["with_known_request_headers"], 1)
            self.assertEqual(len(result["warnings"]), 2)
            self.assertNotIn("SecretAgent", str(result))


if __name__ == "__main__":
    unittest.main()
