"""Opt-in HLS playback preview in the generated dashboard and Pages staging."""

import json
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

from iptv_builder.dashboard import render_dashboard
from iptv_builder.m3u import render_m3u
from iptv_builder.site import stage_site
from iptv_builder.storage import json_text, read_json
from tests.helpers import channel

ROOT = Path(__file__).resolve().parents[1]


def render(sample=None):
    return render_dashboard(sample or {"channels": 1, "channel_catalog": [], "generated_at": "now"})


def csp_of(html):
    return html.split('http-equiv="Content-Security-Policy" content="', 1)[1].split('"', 1)[0]


class PreviewCspTests(unittest.TestCase):
    def test_csp_stays_locked_down_except_opt_in_playback(self):
        csp = csp_of(render())
        self.assertIn("default-src 'none'", csp)
        self.assertIn("connect-src https: http:", csp)
        self.assertIn("media-src https: http: blob:", csp)
        self.assertIn("img-src 'self' https:", csp)
        self.assertIn("base-uri 'none'", csp)
        self.assertIn("form-action 'none'", csp)
        script_src = csp.split("script-src ", 1)[1].split(";", 1)[0]
        self.assertIn("'self'", script_src)
        self.assertIn("'sha256-", script_src)
        self.assertNotIn("'unsafe-inline'", script_src)
        self.assertNotIn("unsafe-eval", csp)

    def test_csp_hash_still_matches_the_single_inline_script(self):
        import base64
        import hashlib

        html = render()
        script = html.rsplit("<script>", 1)[1].split("</script>", 1)[0]
        digest = base64.b64encode(hashlib.sha256(script.encode("utf-8")).digest()).decode()
        self.assertIn(f"script-src 'sha256-{digest}'", html)

    def test_page_still_never_uses_fetch_or_innerhtml(self):
        html = render()
        self.assertNotIn("fetch(", html)
        self.assertNotIn("innerHTML", html)


class PreviewMarkupTests(unittest.TestCase):
    def test_player_dialog_is_opt_in_and_honestly_labelled(self):
        html = render()
        self.assertIn('id="player-dialog"', html)
        self.assertIn('id="player-video" controls playsinline preload="none"', html)
        video_tag = html.split("<video", 1)[1].split(">", 1)[0]
        self.assertNotIn("autoplay", video_tag)
        # The old "this is not a player" claim must now describe the opt-in exception.
        self.assertIn("پیش‌نمایش پخش فقط با کلیک صریح شما", html)
        self.assertIn("هیچ استریمی خودکار بارگیری نمی‌شود", html)
        self.assertIn("تضمین پخش نیست", html)
        self.assertIn("پخش در مرورگر پشتیبانی نمی‌شود", html)

    def test_detail_dialog_offers_preview_button(self):
        html = render()
        self.assertIn('<button type="button" id="detail-preview">', html)
        self.assertIn('id="player-stop"', html)
        self.assertIn('id="close-player"', html)

    def test_preview_guards_in_inline_script(self):
        html = render()
        script = html.rsplit("<script>", 1)[1].split("</script>", 1)[0]
        # Guards: explicit click only, http(s) urls only, DRM refusal, no autoplay.
        self.assertIn("function openPreview(row)", script)
        self.assertIn("if(!/^https?:\\/\\//i.test(url))return;", script)
        self.assertIn("if(row.drm){", script)
        self.assertIn("$('detail-preview').disabled=!previewable;", script)
        self.assertIn("!sensitiveParam.test(urlQuery)", script)
        self.assertIn("$('player-dialog').addEventListener('cancel',stopPreview);", script)
        self.assertIn("function stopPreview()", script)
        # hls.js is lazy-loaded same-origin and never referenced by a static tag.
        self.assertIn("s.src='hls.min.js'", script)
        self.assertNotIn('<script src="hls.min.js"', html)
        self.assertIn("enableWorker:false", script)

    @unittest.skipUnless(shutil.which("node"), "Node is only used for optional JS syntax QA")
    def test_inline_script_parses_with_node(self):
        html = render({})
        script = html.rsplit("<script>", 1)[1].split("</script>", 1)[0]
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "dashboard.js"
            path.write_text(script, encoding="utf-8")
            result = subprocess.run(
                ["node", "--check", str(path)], capture_output=True, text=True, timeout=10
            )
        self.assertEqual(result.returncode, 0, result.stderr)


class VendoredHlsTests(unittest.TestCase):
    def test_hls_js_is_vendored_with_attribution_and_license(self):
        player = ROOT / "iptv_builder" / "hls.min.js"
        license_file = ROOT / "iptv_builder" / "hls_js_LICENSE.txt"
        self.assertTrue(player.is_file())
        self.assertTrue(license_file.is_file())
        head = player.read_text(encoding="utf-8")[:600]
        self.assertIn("hls.js", head)
        self.assertIn("Apache License 2.0", head)
        self.assertIn("vendored", head)
        self.assertIn("Apache License", license_file.read_text(encoding="utf-8"))
        # Sanity: it is the minified distribution, not an empty placeholder.
        self.assertGreater(player.stat().st_size, 100_000)


class PagesStagingTests(unittest.TestCase):
    def test_site_stages_hls_player_same_origin_and_reports_it(self):
        with tempfile.TemporaryDirectory() as tmp:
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
            stage_site(source, source / "runtime.json", output)
            staged = output / "hls.min.js"
            self.assertTrue(staged.is_file())
            self.assertEqual(
                staged.read_bytes(), (ROOT / "iptv_builder" / "hls.min.js").read_bytes()
            )
            report = read_json(output / "build_report.json")
            self.assertTrue(report["site"]["hls_player"])
            # The staged page lazy-loads it same-origin; no CDN URL is introduced.
            html = (output / "index.html").read_text(encoding="utf-8")
            self.assertIn("s.src='hls.min.js'", html)
            self.assertNotIn("cdn.jsdelivr", html)
            self.assertNotIn("unpkg.com", html)
            self.assertNotIn("<script src=\"http", html)
            # The playlist manifest must not absorb the player asset.
            manifest = read_json(output / "publication.json")
            self.assertNotIn("hls.min.js", manifest.get("files", {}))
            # Staged report remains valid JSON with the same snapshot semantics.
            self.assertEqual(json.loads((output / "build_report.json").read_text())["channels"], 1)


if __name__ == "__main__":
    unittest.main()
