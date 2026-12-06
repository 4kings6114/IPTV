import json
import struct
import tempfile
import unittest
import zlib
from collections import Counter
from datetime import datetime, timedelta, timezone
from pathlib import Path
from unittest import mock

from iptv_builder import catalog as g
from iptv_builder.builder import select_channels
from iptv_builder.classification import classify, load_overrides, prepare_channels
from iptv_builder.config import Source, load_settings
from iptv_builder.epg import parse_xmltv, validate_epg
from iptv_builder.health import ProbeResult
from iptv_builder.icons import (
    ICON_BASE_URL,
    ensure_channel_logo,
    ensure_logos,
    fallback_logo_url,
    icon_slug_for,
    is_fallback_logo,
    write_icons,
)
from iptv_builder.m3u import Channel, parse
from iptv_builder.privacy import exportable_channel
from iptv_builder.resources import Resource

ROOT = Path(__file__).resolve().parents[1]


def _png_info(data: bytes) -> tuple[int, int, int, bytes]:
    assert data[:8] == b"\x89PNG\r\n\x1a\n"
    pos = 8
    width = height = color_type = 0
    idat = bytearray()
    while pos < len(data):
        length = struct.unpack(">I", data[pos : pos + 4])[0]
        ctype = data[pos + 4 : pos + 8]
        payload = data[pos + 8 : pos + 8 + length]
        crc = struct.unpack(">I", data[pos + 8 + length : pos + 12 + length])[0]
        assert (zlib.crc32(ctype + payload) & 0xFFFFFFFF) == crc
        if ctype == b"IHDR":
            width, height, _bit_depth, color_type = struct.unpack(">IIBB", payload[:10])
        elif ctype == b"IDAT":
            idat.extend(payload)
        elif ctype == b"IEND":
            break
        pos += 12 + length
    return width, height, color_type, zlib.decompress(bytes(idat))


class IconGenerationTests(unittest.TestCase):
    def test_write_icons_creates_valid_rgba_pngs_for_every_group(self):
        with tempfile.TemporaryDirectory() as tmp:
            dest = Path(tmp) / "icons"
            written = write_icons(dest)
            self.assertGreaterEqual(len(written), 20)
            pngs = sorted(dest.glob("*.png"))
            self.assertEqual(len(pngs), len(written))
            for path in pngs:
                w, h, color_type, raw = _png_info(path.read_bytes())
                self.assertEqual((w, h, color_type), (96, 96, 6), msg=path.name)
                self.assertEqual(len(raw), h * (1 + w * 4), msg=path.name)
            for group in (*g.ORDER, "فیلم هندی", "موزیک هندی", "Unknown Custom Group"):
                ch = Channel((f'#EXTINF:-1 group-title="{group}",Sample',), "https://example.com/s.m3u8")
                slug = icon_slug_for(ch)
                self.assertTrue((dest / f"{slug}.png").is_file(), msg=f"missing icon for {group}")
                url = fallback_logo_url(ch)
                self.assertTrue(url.startswith(f"{ICON_BASE_URL}/"))
                self.assertTrue(is_fallback_logo(url))

    def test_ensure_logos_backfills_missing_and_preserves_real_logos(self):
        missing = Channel(('#EXTINF:-1 group-title="موزیک - راک",Rock One',), "https://example.com/1.m3u8")
        bad = Channel(
            ('#EXTINF:-1 group-title="فیلم هندی" tvg-logo="javascript:alert(1)",Bad Logo',),
            "https://example.com/2.m3u8",
        )
        real = Channel(
            ('#EXTINF:-1 group-title="موزیک - راک" tvg-logo="https://cdn.example.com/logo.png",Real',),
            "https://example.com/3.m3u8",
        )
        fixed = ensure_logos([missing, bad, real])
        self.assertEqual(fixed[0].attrs["tvg-logo"], fallback_logo_url(missing))
        self.assertEqual(fixed[1].attrs["tvg-logo"], fallback_logo_url(bad))
        self.assertEqual(fixed[2].attrs["tvg-logo"], "https://cdn.example.com/logo.png")
        self.assertFalse(is_fallback_logo(fixed[2].attrs["tvg-logo"]))

    def test_real_logo_beats_fallback_during_selection_and_prepare(self):
        sample_rock = Channel(('#EXTINF:-1 group-title="موزیک - راک",Rock',), "https://example.com/r.m3u8")
        fallback_url = fallback_logo_url(sample_rock)
        ch_primary = Channel(
            (f'#EXTINF:-1 group-title="موزیک - راک" tvg-id="Rock.us" tvg-logo="{fallback_url}",Rock',),
            "https://example.com/a.m3u8",
            source="src1",
            manual=True,
        )
        ch_alt = Channel(
            ('#EXTINF:-1 group-title="موزیک - راک" tvg-id="Rock.us" tvg-logo="https://cdn.example.com/rock.png",Rock',),
            "https://example.com/b.m3u8",
            source="src2",
        )
        results = {
            ch_primary.probe_key: ProbeResult(status="healthy", reason="ok", resolution=1080),
            ch_alt.probe_key: ProbeResult(status="healthy", reason="ok", resolution=720),
        }
        settings = load_settings(ROOT / "config.json")
        sel = select_channels([ch_primary, ch_alt], results, {}, {}, settings)
        self.assertEqual(len(sel.channels), 1)
        self.assertEqual(sel.channels[0].attrs["tvg-logo"], "https://cdn.example.com/rock.png")

        ov = {"channels": {}, "names": {}}
        m3u = f'#EXTM3U\n#EXTINF:-1 tvg-id="PersianaSeries.fr" tvg-logo="{fallback_url}",Persiana Series\nhttps://example.com/p.m3u8\n'
        ref = mock.Mock()
        ref.lookup.return_value = {"logo": "https://cdn.example.com/real-persiana.png"}
        prepped = prepare_channels(m3u, Source(url="manual.m3u", country="", language=""), settings, ov, (set(), set()), manual=True, reference=ref)
        self.assertEqual(prepped[0].attrs["tvg-logo"], "https://cdn.example.com/real-persiana.png")
        self.assertEqual(ensure_channel_logo(prepped[0]).attrs["tvg-logo"], "https://cdn.example.com/real-persiana.png")


class MusicAndClassificationTests(unittest.TestCase):
    def test_retro_and_concert_groups_registered_in_catalog(self):
        self.assertIn(g.MUS_RETRO, g.ORDER)
        self.assertIn(g.MUS_CONCERT, g.ORDER)
        self.assertIn(g.MUS_RETRO, g.SPLIT["music.m3u"])
        self.assertIn(g.MUS_CONCERT, g.SPLIT["music.m3u"])

    def test_music_subgenres_override_generic_music_metadata(self):
        self.assertEqual(classify("Vevo '80s (1080p)", "us", "en", "music"), g.MUS_RETRO)
        self.assertEqual(classify("Now 90s & 00s (1080p)", "uk", "en", "music"), g.MUS_RETRO)
        self.assertEqual(classify("Stingray Flashback 70s", "ca", "en", "music"), g.MUS_RETRO)
        self.assertEqual(classify("Metal Rocks (720p)", "es", "es", "music"), g.MUS_ROCK)
        self.assertEqual(classify("Rolling Stones Takeover", "uk", "en", "music"), g.MUS_ROCK)
        self.assertEqual(classify("Qello Concerts by Stingray", "ca", "en", "music"), g.MUS_CONCERT)
        self.assertEqual(classify("Conciertos por Stingray", "mx", "es", "music"), g.MUS_CONCERT)
        self.assertEqual(classify("Radio Italia Live", "it", "it", "music"), g.MUS_CONCERT)
        self.assertEqual(classify("Magenta Musik 360", "de", "de", "music"), g.MUS_CONCERT)
        self.assertEqual(classify("Vevo Hip-Hop (US)", "us", "en", "music"), g.MUS_HIP)
        self.assertEqual(classify("Def Jam (UK)", "uk", "en", "music"), g.MUS_HIP)
        self.assertEqual(classify("Skyrock", "fr", "fr", "music"), g.MUS_HIP)
        self.assertEqual(classify("Trace Urban", "fr", "fr", "music"), g.MUS_HIP)
        self.assertEqual(classify("Yo! MTV (1080p)", "us", "en", "music"), g.MUS_HIP)
        self.assertEqual(classify("XITE R&B Classic Jams", "de", "de", "music"), g.MUS_HIP)
        self.assertEqual(classify("XITE 80s Flashback", "us", "en", "music"), g.MUS_RETRO)
        self.assertEqual(classify("Classic Rock", "us"), g.MUS_ROCK)
        self.assertEqual(classify("Example Music", "us", "es"), g.MUS_OTHER)

    def test_other_reduction_languages_and_ntd_news(self):
        self.assertEqual(classify("NTD TV (1080p)", "us", "zho"), g.WORLD_NEWS)
        self.assertEqual(classify("Sample Dari TV", "", "prd"), g.FA_TV)
        self.assertEqual(classify("Sample Azeri TV", "", "aze"), g.ENT_ME)
        self.assertEqual(classify("Sample Armenian TV", "", "hye"), g.ENT_EU)
        self.assertEqual(classify("Sample Irish TV", "", "gle"), g.ENT_EU)
        self.assertEqual(classify("Sample Maori TV", "", "mri"), g.ENT_EN)
        self.assertEqual(classify("Super! Spongebob – Pluto TV"), g.KIDS_EU)


class EpgIconAndAliasFallbackTests(unittest.TestCase):
    def test_epg_backfills_https_icon_and_prefers_covered_fallback_id(self):
        now = datetime.now(timezone.utc)
        start = (now - timedelta(minutes=10)).strftime("%Y%m%d%H%M%S +0000")
        stop = (now + timedelta(minutes=50)).strftime("%Y%m%d%H%M%S +0000")
        xml_payload = (
            '<?xml version="1.0" encoding="UTF-8"?>'
            "<tv>"
            '  <channel id="182">'
            "    <display-name>B4U Movies</display-name>"
            '    <icon src="https://cdn.example.com/b4u.png"/>'
            "  </channel>"
            '  <channel id="Direct.in">'
            "    <display-name>Direct TV</display-name>"
            '    <icon src="http://insecure.example.com/skip.png"/>'
            "  </channel>"
            f'  <programme channel="182" start="{start}" stop="{stop}"><title>Movie A</title></programme>'
            f'  <programme channel="Direct.in" start="{start}" stop="{stop}"><title>Show B</title></programme>'
            "</tv>"
        ).encode("utf-8")

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            cache_dir = root / "cache"
            cache_dir.mkdir()
            (root / "epg_aliases.json").write_text(
                json.dumps({"channels": {"B4UMovies.in": "182", "Direct.in": "999999"}}),
                encoding="utf-8",
            )
            cfg_path = root / "config.json"
            cfg_path.write_text(
                json.dumps(
                    {
                        "epg_urls": ["https://epg.example.com/guide.xml.gz"],
                        "epg": {
                            "enabled": True,
                            "cache_hours": 24,
                            "refresh_hours": 12,
                            "freshness_hours": 48,
                            "aliases_file": "epg_aliases.json",
                            "keep_unverified": True,
                        },
                    }
                ),
                encoding="utf-8",
            )
            settings = load_settings(cfg_path)
            c1 = Channel(('#EXTINF:-1 tvg-id="B4UMovies.in",B4U Movies',), "https://example.com/1.m3u8")
            c2 = Channel(('#EXTINF:-1 tvg-id="Direct.in",Direct TV',), "https://example.com/2.m3u8")
            parsed = parse_xmltv(xml_payload)
            fake_res = Resource(
                url="https://epg.example.com/guide.xml.gz",
                value=parsed,
                status="fresh",
            )
            with mock.patch("iptv_builder.epg.fetch_resource", return_value=fake_res):
                updated, _urls, report, _status = validate_epg(settings, [c1, c2], cache_dir, root)
            self.assertEqual(updated[0].attrs["tvg-id"], "182")
            self.assertEqual(updated[0].attrs["tvg-logo"], "https://cdn.example.com/b4u.png")
            # Alias 999999 isn't present in the feed, so Direct.in falls back to its own covered ID.
            self.assertEqual(updated[1].attrs["tvg-id"], "Direct.in")
            self.assertNotIn("tvg-logo", updated[1].attrs)
            self.assertEqual(report["covered"], 2)


class RepoConfigAndPlaylistContractTests(unittest.TestCase):
    def test_indian_epg_config_aliases_and_dhooltv_fix(self):
        cfg = json.loads((ROOT / "indian/config.json").read_text(encoding="utf-8"))
        self.assertEqual(
            cfg["epg_urls"][0], "https://4kings6114.github.io/IPTV/indian/guide.xml.gz"
        )
        self.assertIn("https://4kings6114.github.io/IPTV/epg/guide.xml.gz", cfg["epg_urls"])
        joined = "\n".join(cfg["epg_urls"])
        self.assertIn("jiotv/epg.xml.gz", joined)
        self.assertIn("epg_ripper_IN1.xml.gz", joined)
        self.assertIn("epg_ripper_IN4.xml.gz", joined)
        self.assertTrue(cfg["epg"]["enabled"])
        self.assertEqual(cfg["epg"]["aliases_file"], "epg_aliases.json")
        self.assertTrue(cfg["epg"]["keep_unverified"])

        aliases = json.loads((ROOT / "indian/epg_aliases.json").read_text(encoding="utf-8"))["channels"]
        self.assertGreaterEqual(len(aliases), 45)
        entries = parse((ROOT / "indian/channels.m3u").read_text(encoding="utf-8"))
        ids = {c.channel_id for c in entries if c.channel_id}
        for src_id, target_id in aliases.items():
            self.assertIn(src_id, ids)
            self.assertTrue(target_id.isdigit(), msg=f"unexpected jiotv id {target_id!r}")
        dhool = [c for c in entries if c.channel_id == "DhoolTV.in"]
        self.assertEqual(dhool, [])
        self.assertFalse(any("subhartitv" in c.request_url for c in entries))
        self.assertFalse(any("fta.ektv.in/live/631" in c.request_url for c in entries))

    def test_overrides_and_manual_music_additions(self):
        ov = load_overrides(ROOT / "overrides.json")
        for key in ("PersianaSeries.fr", "PersianaTurkiye.fr", "PersianaFolk.fr", "PersianaFight.fr", "DHE.us"):
            self.assertTrue(ov["channels"][key.casefold()]["logo"].startswith("https://"), msg=key)
        for name in ("Action Hollywood Movies", "GOD TV"):
            self.assertTrue(ov["names"][name.casefold()]["logo"].startswith("https://"), msg=name)

        entries = parse((ROOT / "manual.m3u").read_text(encoding="utf-8"))
        urls = [c.request_url for c in entries]
        self.assertEqual(len(urls), len(set(urls)), msg="duplicate URLs in manual.m3u")
        counts = Counter(c.group for c in entries)
        self.assertGreaterEqual(counts[g.MUS_RETRO], 35)
        self.assertGreaterEqual(counts[g.MUS_ROCK], 10)
        self.assertGreaterEqual(counts[g.MUS_CONCERT], 10)
        self.assertGreaterEqual(counts[g.MUS_HIP], 28)
        for entry in entries:
            if entry.group in {g.MUS_RETRO, g.MUS_CONCERT, g.MUS_HIP}:
                self.assertTrue(exportable_channel(entry), msg=entry.name)


if __name__ == "__main__":
    unittest.main()
