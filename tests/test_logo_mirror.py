"""Tests for self-hosted GitHub Pages channel logo mirror builder."""

from __future__ import annotations

import json
import struct
import tempfile
import unittest
import zlib
from pathlib import Path

from iptv_builder import logo_mirror


def _minimal_png() -> bytes:
    """Create a valid 1x1 RGBA PNG using only stdlib zlib."""
    def chunk(ctype: bytes, data: bytes) -> bytes:
        crc = zlib.crc32(ctype + data) & 0xFFFFFFFF
        return struct.pack(">I", len(data)) + ctype + data + struct.pack(">I", crc)

    sig = b"\x89PNG\r\n\x1a\n"
    ihdr = chunk(b"IHDR", struct.pack(">IIBBBBB", 1, 1, 8, 6, 0, 0, 0))
    idat = chunk(b"IDAT", zlib.compress(b"\x00\x10\x80\xff\xff"))
    iend = chunk(b"IEND", b"")
    return sig + ihdr + idat + iend


class LogoMirrorTests(unittest.TestCase):
    def test_normalize_logo_url_matches_android_contract(self):
        self.assertEqual(
            logo_mirror.normalize_logo_url(
                "https://upload.wikimedia.org/wikipedia/commons/thumb/a/ab/Logo.svg/60px-Logo.svg.png"
            ),
            "https://upload.wikimedia.org/wikipedia/commons/thumb/a/ab/Logo.svg/250px-Logo.svg.png",
        )
        self.assertEqual(
            logo_mirror.normalize_logo_url(
                "https://upload.wikimedia.org/wikipedia/commons/thumb/1/11/Ch.png/1920px-Ch.png"
            ),
            "https://upload.wikimedia.org/wikipedia/commons/thumb/1/11/Ch.png/250px-Ch.png",
        )
        self.assertEqual(
            logo_mirror.normalize_logo_url("https://cdn.example/logo-rtvi-us.png#676x536"),
            "https://cdn.example/logo-rtvi-us.png",
        )
        self.assertEqual(
            logo_mirror.normalize_logo_url("http://imgur.com/AbCd123"),
            "https://i.imgur.com/AbCd123.png",
        )
        self.assertEqual(logo_mirror.normalize_logo_url("javascript:alert(1)"), "")
        self.assertEqual(len(logo_mirror.mirror_key("https://i.imgur.com/AbCd123.png")), 16)

    def test_detect_image_format_rejects_svg_and_html(self):
        self.assertEqual(logo_mirror.detect_image_format(_minimal_png()), "png")
        # All raw SVGs (clean or scripted) must be rejected so same-origin Pages never hosts SVG XSS.
        self.assertIsNone(
            logo_mirror.detect_image_format(b'<svg xmlns="http://www.w3.org/2000/svg"></svg>')
        )
        self.assertIsNone(
            logo_mirror.detect_image_format(
                b'<svg xmlns="http://www.w3.org/2000/svg"><script>alert(1)</script></svg>'
            )
        )
        self.assertIsNone(
            logo_mirror.detect_image_format(
                b'<svg xmlns="http://www.w3.org/2000/svg"><animate onbegin="alert(1)"/></svg>'
            )
        )
        self.assertIsNone(logo_mirror.detect_image_format(b"<html><body>403</body></html>"))

    def test_redirect_handler_blocks_private_host_and_unsafe_scheme(self):
        from urllib.error import URLError
        from urllib.request import Request

        handler = logo_mirror._SafeRedirectHandler()
        base_req = Request("https://8.8.8.8/logo.png")
        with self.assertRaises(URLError):
            handler.redirect_request(base_req, None, 302, "Found", {}, "http://169.254.169.254/latest/meta-data/")
        with self.assertRaises(URLError):
            handler.redirect_request(base_req, None, 302, "Found", {}, "http://127.0.0.1:8080/secret")
        with self.assertRaises(URLError):
            handler.redirect_request(base_req, None, 302, "Found", {}, "file:///etc/passwd")
        # Public target allowed and sensitive headers stripped
        base_req.add_header("Authorization", "Bearer secret")
        base_req.add_header("Cookie", "sid=123")
        nxt = handler.redirect_request(base_req, None, 302, "Found", {}, "https://1.1.1.1/logo.webp")
        self.assertIsNotNone(nxt)
        self.assertFalse(nxt.has_header("Authorization"))
        self.assertFalse(nxt.has_header("Cookie"))
        # Exceeding MAX_REDIRECTS is blocked
        nxt._fk_redirect_hops = logo_mirror.MAX_REDIRECTS
        with self.assertRaises(URLError):
            handler.redirect_request(nxt, None, 302, "Found", {}, "https://8.8.4.4/final.png")

    def test_copy_logo_mirror_skips_legacy_cached_svg(self):
        png = _minimal_png()
        with tempfile.TemporaryDirectory() as tmp:
            cache = Path(tmp) / "cache"
            pages = Path(tmp) / "pages" / "logos"
            cache.mkdir()
            (cache / "aaaa1111bbbb2222.png").write_bytes(png)
            (cache / "cccc3333dddd4444.svg").write_bytes(b"<svg/>")
            (cache / "manifest.json").write_text(
                json.dumps({
                    "version": 1,
                    "base": "logos/",
                    "count": 2,
                    "entries": {
                        "aaaa1111bbbb2222": "aaaa1111bbbb2222.png",
                        "cccc3333dddd4444": "cccc3333dddd4444.svg",
                    },
                }),
                encoding="utf-8",
            )
            copied = logo_mirror.copy_logo_mirror(cache, pages)
            self.assertEqual(copied, 1)
            self.assertTrue((pages / "aaaa1111bbbb2222.png").is_file())
            self.assertFalse((pages / "cccc3333dddd4444.svg").exists())

    def test_is_public_host_blocks_private_and_loopback(self):
        self.assertFalse(logo_mirror.is_public_host("127.0.0.1"))
        self.assertFalse(logo_mirror.is_public_host("10.0.0.1"))
        self.assertFalse(logo_mirror.is_public_host("192.168.1.5"))
        self.assertFalse(logo_mirror.is_public_host("169.254.169.254"))
        self.assertFalse(logo_mirror.is_public_host("::1"))
        self.assertFalse(logo_mirror.is_public_host("localhost"))
        self.assertTrue(logo_mirror.is_public_host("8.8.8.8"))

    def test_incremental_build_cooldown_and_pages_copy(self):
        png = _minimal_png()
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp) / "repo"
            cache = Path(tmp) / "cache"
            pages = Path(tmp) / "pages" / "logos"
            root.mkdir()
            (root / "profile-persian-hd.m3u").write_text(
                "#EXTM3U\n"
                '#EXTINF:-1 tvg-logo="https://i.imgur.com/good123.png",Good TV\nhttps://s.test/1\n'
                '#EXTINF:-1 tvg-logo="https://i.imgur.com/dead999.png",Dead TV\nhttps://s.test/2\n'
                '#EXTINF:-1 tvg-logo="https://4kings6114.github.io/IPTV/icons/tv.png",Self\nhttps://s.test/3\n',
                encoding="utf-8",
            )
            calls: list[str] = []

            def fake_fetch(url: str):
                calls.append(url)
                return png if "good123" in url else None

            res1 = logo_mirror.build_logo_mirror(
                root, cache, workers=1, now_ts=1_000_000.0, fetcher=fake_fetch
            )
            self.assertEqual(res1["targets"], 2)
            self.assertEqual(res1["mirrored"], 1)
            self.assertEqual(res1["fetched_ok"], 1)
            self.assertEqual(res1["fetched_fail"], 1)

            # Second run shortly after should skip both cached ok and cooled-down failed URL
            calls.clear()
            res2 = logo_mirror.build_logo_mirror(
                root, cache, workers=1, now_ts=1_000_100.0, fetcher=fake_fetch
            )
            self.assertEqual(calls, [])
            self.assertEqual(res2["mirrored"], 1)

            copied = logo_mirror.copy_logo_mirror(cache, pages)
            self.assertEqual(copied, 1)
            manifest = json.loads((pages / "manifest.json").read_text(encoding="utf-8"))
            self.assertEqual(manifest["count"], 1)
            key = logo_mirror.mirror_key("https://i.imgur.com/good123.png")
            self.assertTrue((pages / manifest["entries"][key]).is_file())


if __name__ == "__main__":
    unittest.main()
