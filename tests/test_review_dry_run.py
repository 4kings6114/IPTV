import base64
import hashlib
import io
import json
import unittest
from unittest.mock import patch

from tests.helpers import channel
from tools.review_dry_run import INDIA_IDS, github_blob, select


class ReviewDryRunTests(unittest.TestCase):
    def test_blob_download_uses_public_opener_and_scopes_optional_api_token(self):
        content = b"#EXTM3U\n"
        blob_header = b"blob " + str(len(content)).encode() + b"\0"
        sha = hashlib.sha1(blob_header + content).hexdigest()
        payload = json.dumps(
            {
                "sha": sha,
                "encoding": "base64",
                "content": base64.b64encode(content).decode("ascii"),
            }
        ).encode()
        with (
            patch.dict("os.environ", {"GITHUB_TOKEN": "synthetic-token"}),
            patch(
                "tools.review_dry_run.open_public_url",
                return_value=io.BytesIO(payload),
            ) as opened,
        ):
            self.assertEqual(github_blob("owner/repo", sha), content.decode())
        request = opened.call_args.args[0]
        self.assertEqual(request.get_header("Authorization"), "Bearer synthetic-token")
        self.assertEqual(opened.call_args.kwargs["timeout"], 30)

    def test_selection_only_seven_exact_ids_and_two_categories(self):
        rows = [
            channel(
                name=key,
                tvg_id=key,
                url=f"https://test.invalid/{index}",
                group="Hindi - Movies" if index % 2 else "Tamil - Music",
            )
            for index, key in enumerate(sorted(INDIA_IDS))
        ]
        rows.append(
            channel(
                name="Unrelated",
                tvg_id="News.in",
                url="https://test.invalid/news",
                group="Hindi - News",
            )
        )
        selected = select("india", rows, [])
        self.assertEqual(len(selected), 7)
        self.assertEqual(
            {item.group for item in selected},
            {"فیلم هندی و بالیوود", "موزیک هندی"},
        )
        self.assertNotIn("News.in", {item.channel_id for item in selected})

    def test_mislabelled_selected_id_fails_closed(self):
        rows = [
            channel(
                name=key,
                tvg_id=key,
                url=f"https://test.invalid/{index}",
                group="Hindi - News",
            )
            for index, key in enumerate(sorted(INDIA_IDS))
        ]
        with self.assertRaises(ValueError):
            select("india", rows, [])

    def test_oldenburg_not_added_if_same_url(self):
        item = channel(name="oldenburg eins", tvg_id="", url="https://test.invalid/local")
        self.assertEqual(select("main", [item], [item]), [])


if __name__ == "__main__":
    unittest.main()
