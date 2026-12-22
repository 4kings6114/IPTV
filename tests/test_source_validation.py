import io
import unittest
from unittest.mock import patch

from iptv_builder.health import ProbeResult
from tests.helpers import channel
from tools.source_validation import download, indian_films_music, summarize


class SourceReviewTests(unittest.TestCase):
    def test_candidate_download_uses_pinned_public_opener_and_bounds_response(self):
        playlist = b"#EXTM3U\n#EXTINF:-1,Fixture\nhttps://example.test/live.m3u8\n"
        with patch(
            "tools.source_validation.open_public_url",
            return_value=io.BytesIO(playlist),
        ) as opened:
            self.assertEqual(
                download("https://raw.githubusercontent.com/example/list.m3u"),
                playlist.decode(),
            )
        opened.assert_called_once()
        self.assertEqual(opened.call_args.kwargs["timeout"], 30)

        with patch(
            "tools.source_validation.open_public_url",
            return_value=io.BytesIO(b"x" * (2 * 1024 * 1024 + 1)),
        ):
            with self.assertRaisesRegex(ValueError, "exceeds size limit"):
                download("https://raw.githubusercontent.com/example/large.m3u")

    def test_india_only_film_and_music_no_international(self):
        rows = [
            channel(name=str(index), tvg_id=f"Channel{index}.in", group=group)
            for index, group in enumerate(
                (
                    "Hindi - Movies",
                    "Tamil - Music",
                    "Hindi - News",
                    "International | Movies",
                    "Hindi - Entertainment",
                )
            )
        ]
        self.assertEqual(
            [item.group for item in indian_films_music(rows)],
            ["Hindi - Movies", "Tamil - Music"],
        )

    def test_report_contains_no_urls_and_distinguishes_duplicate_and_healthy(self):
        existing = channel(name="Existing", tvg_id="Existing.in", url="https://example.test/one")
        new = channel(name="New", tvg_id="New.in", url="https://example.test/two")
        report = summarize(
            [existing, new],
            [existing],
            {
                existing.probe_key: ProbeResult("healthy", "ok"),
                new.probe_key: ProbeResult("timeout", "late"),
            },
        )
        self.assertEqual(report["existing_identity"], 1)
        self.assertEqual(report["existing_url"], 1)
        self.assertEqual(report["healthy_entries"], 1)
        self.assertNotIn("example.test", str(report))


if __name__ == "__main__":
    unittest.main()
