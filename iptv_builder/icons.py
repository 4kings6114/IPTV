"""Self-hosted deterministic PNG fallback icons so every channel has a tvg-logo.

Real broadcaster/reference logos always win. Only channels that remain without a
valid HTTP(S) tvg-logo after overrides, source attributes, iptv-org metadata and
XMLTV channel icons receive a category-matched badge served from GitHub Pages.
PNG (not SVG) is generated using only the Python standard library because many
hardware IPTV players (TiviMate, Smarters, ExoPlayer, Kodi) ignore SVG logos.
"""

from __future__ import annotations

import math
import struct
import zlib
from pathlib import Path

from . import catalog as g
from .config import http_url
from .m3u import Channel
from .storage import atomic_write_bytes

ICON_BASE_URL = "https://4kings6114.github.io/IPTV/icons"
ICON_SIZE = 96

# (slug, top_rgb, bottom_rgb, accent_rgb, glyph)
_SPECS: tuple[tuple[str, tuple[int, int, int], tuple[int, int, int], tuple[int, int, int], str], ...] = (
    ("persian-tv", (15, 118, 110), (17, 24, 39), (52, 211, 153), "persian"),
    ("persian-movies", (159, 18, 57), (24, 24, 27), (251, 191, 36), "play"),
    ("persian-music", (109, 40, 217), (15, 118, 110), (244, 114, 182), "note"),
    ("indian-movies", (234, 88, 12), (124, 45, 18), (254, 240, 138), "play"),
    ("indian-music", (219, 39, 119), (154, 52, 18), (253, 224, 71), "note"),
    ("movies", (225, 29, 72), (76, 5, 25), (254, 205, 211), "play"),
    ("action", (234, 88, 12), (67, 20, 7), (253, 224, 71), "bolt"),
    ("horror", (153, 27, 27), (15, 15, 19), (248, 113, 113), "moon"),
    ("classic", (180, 83, 9), (41, 20, 6), (253, 230, 138), "vinyl"),
    ("series", (79, 70, 229), (30, 27, 75), (165, 180, 252), "screen"),
    ("music", (147, 51, 234), (46, 16, 101), (233, 213, 255), "note"),
    ("rock", (220, 38, 38), (17, 24, 39), (254, 202, 202), "bolt"),
    ("retro", (8, 145, 178), (112, 26, 117), (250, 204, 21), "vinyl"),
    ("concert", (217, 119, 6), (88, 28, 135), (254, 243, 199), "mic"),
    ("mtv", (219, 39, 119), (29, 78, 216), (125, 211, 252), "eq"),
    ("hiphop", (202, 138, 4), (15, 23, 42), (254, 240, 138), "eq"),
    ("news", (37, 99, 235), (23, 37, 84), (147, 197, 253), "globe"),
    ("sports", (22, 163, 74), (5, 46, 22), (187, 247, 208), "ring"),
    ("gaming", (91, 33, 182), (15, 23, 42), (34, 211, 238), "bolt"),
    ("kids", (14, 165, 233), (7, 89, 133), (253, 224, 71), "star"),
    ("documentary", (13, 148, 136), (17, 52, 50), (153, 246, 228), "diamond"),
    ("animals", (21, 128, 61), (10, 34, 18), (163, 230, 53), "paw"),
    ("lifestyle", (244, 63, 94), (136, 19, 55), (254, 215, 170), "diamond"),
    ("entertainment", (67, 56, 202), (15, 23, 42), (196, 181, 253), "screen"),
    ("tv", (59, 130, 246), (15, 23, 42), (191, 219, 254), "screen"),
)

ICON_SLUGS: frozenset[str] = frozenset(spec[0] for spec in _SPECS)
_CACHE: dict[str, bytes] = {}

_GROUP_TO_SLUG: dict[str, str] = {
    g.FA_TV: "persian-tv",
    g.FA_MOV: "persian-movies",
    g.FA_MUS: "persian-music",
    g.FA_NEWS: "news",
    g.EN_NEWS: "news",
    g.WORLD_NEWS: "news",
    g.SPORT: "sports",
    g.GAMING: "gaming",
    g.MUS_EN: "music",
    g.MUS_EU: "music",
    g.MUS_LATAM: "music",
    g.MUS_ME: "music",
    g.MUS_OTHER: "music",
    g.MUS_ROCK: "rock",
    g.MUS_MTV: "mtv",
    g.MUS_HIP: "hiphop",
    g.MOV_EN: "movies",
    g.MOV_EU: "movies",
    g.MOV_LATAM: "movies",
    g.MOV_ME: "movies",
    g.MOV_ACT: "action",
    g.MOV_HOR: "horror",
    g.MOV_CLASS: "classic",
    g.SERIES: "series",
    g.ENT_EN: "entertainment",
    g.ENT_EU: "entertainment",
    g.ENT_LATAM: "entertainment",
    g.ENT_ME: "entertainment",
    g.KIDS_EN: "kids",
    g.KIDS_EU: "kids",
    g.KIDS_LATAM: "kids",
    g.KIDS_ME: "kids",
    g.DOC: "documentary",
    g.DOC_OTHER: "documentary",
    g.LIFE: "lifestyle",
    g.ANIMALS: "animals",
    "فیلم هندی و بالیوود": "indian-movies",
    "فیلم هندی": "indian-movies",
    "موزیک هندی": "indian-music",
    "موزیک - دهه ۷۰ تا ۲۰۰۰ و کلاسیک": "retro",
    "موزیک - کنسرت و زنده": "concert",
}


def icon_slug_for(channel: Channel) -> str:
    group = channel.group.strip()
    if group in _GROUP_TO_SLUG:
        return _GROUP_TO_SLUG[group]
    lower = group.casefold()
    if "بالیوود" in group or ("هندی" in group and "فیلم" in group):
        return "indian-movies"
    if "هندی" in group and ("موزیک" in group or "موسیقی" in group):
        return "indian-music"
    if "کنسرت" in group or "concert" in lower:
        return "concert"
    if "دهه" in group or "retro" in lower:
        return "retro"
    if "راک" in group or "متال" in group or "rock" in lower or "metal" in lower:
        return "rock"
    if "موزیک" in group or "موسیقی" in group or "music" in lower:
        return "music"
    if "فیلم" in group or "movie" in lower or "cinema" in lower:
        return "movies"
    if "گیمینگ" in group or "پوکر" in group or "gaming" in lower or "esport" in lower or "poker" in lower:
        return "gaming"
    if "ورزش" in group or "sport" in lower:
        return "sports"
    if "خبر" in group or "اخبار" in group or "news" in lower:
        return "news"
    if "کودک" in group or "کارتون" in group or "kid" in lower:
        return "kids"
    if "مستند" in group or "doc" in lower:
        return "documentary"
    if "فارسی" in group:
        return "persian-tv"
    return "tv"


def fallback_logo_url(channel: Channel) -> str:
    return f"{ICON_BASE_URL}/{icon_slug_for(channel)}.png"


def is_fallback_logo(url: str) -> bool:
    return isinstance(url, str) and url.startswith(f"{ICON_BASE_URL}/")


def ensure_channel_logo(channel: Channel) -> Channel:
    existing = channel.attrs.get("tvg-logo", "")
    if isinstance(existing, str) and http_url(existing) and '"' not in existing:
        return channel
    return channel.with_attribute("tvg-logo", fallback_logo_url(channel))


def ensure_logos(channels: list[Channel]) -> list[Channel]:
    return [ensure_channel_logo(channel) for channel in channels]


def _png_chunk(tag: bytes, payload: bytes) -> bytes:
    crc = zlib.crc32(tag + payload) & 0xFFFFFFFF
    return struct.pack("!I", len(payload)) + tag + payload + struct.pack("!I", crc)


def _glyph_alpha(glyph: str, nx: float, ny: float) -> tuple[float, bool]:
    """Return (coverage 0..1, use_accent) in normalized [-1, 1] icon coordinates."""
    dist = math.hypot(nx, ny)
    if glyph == "play":
        # Crisp ring + centered right-pointing triangle
        ring = max(0.0, 1.0 - abs(dist - 0.56) * 20.0)
        tri = 1.0 if (-0.22 <= nx <= 0.34 and abs(ny) <= (0.34 - nx) * 0.62) else 0.0
        if tri > 0:
            return (1.0, False)
        return (ring * 0.9, True)
    if glyph == "note":
        # Beamed eighth notes
        head1 = 1.0 if ((nx + 0.25) / 0.17) ** 2 + ((ny - 0.30) / 0.13) ** 2 <= 1.0 else 0.0
        head2 = 1.0 if ((nx - 0.22) / 0.17) ** 2 + ((ny - 0.20) / 0.13) ** 2 <= 1.0 else 0.0
        stem1 = 1.0 if (-0.15 <= nx <= -0.07 and -0.34 <= ny <= 0.30) else 0.0
        stem2 = 1.0 if (0.31 <= nx <= 0.39 and -0.44 <= ny <= 0.20) else 0.0
        beam_y = -0.34 + (nx + 0.15) * (-0.10 / 0.54)
        beam = 1.0 if (-0.15 <= nx <= 0.39 and beam_y <= ny <= beam_y + 0.12) else 0.0
        if max(head1, head2, stem1, stem2, beam) > 0:
            return (1.0, False)
        ring = max(0.0, 1.0 - abs(dist - 0.62) * 18.0)
        return (ring * 0.55, True)
    if glyph == "vinyl":
        # Retro LP disc with grooves & accent center label
        if dist <= 0.10:
            return (0.0, False)
        if dist <= 0.24:
            return (1.0, True)
        if dist <= 0.58:
            groove = 0.22 if int(dist * 34) % 2 == 0 else 0.92
            return (groove, False)
        return (0.0, False)
    if glyph == "bolt":
        # Sharp rock/action lightning bolt
        if -0.56 <= ny <= 0.04:
            cx = 0.12 - (ny + 0.56) * 0.62
            if cx - 0.14 <= nx <= cx + 0.18:
                return (1.0, ny > -0.10)
        if -0.06 <= ny <= 0.08 and -0.32 <= nx <= 0.32:
            return (1.0, True)
        if 0.04 <= ny <= 0.58:
            cx = 0.20 - (ny - 0.04) * 0.68
            if cx - 0.18 <= nx <= cx + 0.12:
                return (1.0, False)
        return (0.0, False)
    if glyph == "mic":
        # Stage microphone + broadcast waves
        cap = 1.0 if (abs(nx) <= 0.16 and -0.46 <= ny <= -0.02) or math.hypot(nx, ny + 0.36) <= 0.16 or math.hypot(nx, ny + 0.06) <= 0.16 else 0.0
        arc = 1.0 if (ny >= -0.06 and abs(math.hypot(nx, ny + 0.06) - 0.28) <= 0.05) else 0.0
        stand = 1.0 if (abs(nx) <= 0.04 and 0.20 <= ny <= 0.48) or (abs(nx) <= 0.22 and 0.44 <= ny <= 0.52) else 0.0
        if max(cap, arc, stand) > 0:
            return (1.0, cap > 0 and ny < -0.22)
        wave = 1.0 if (abs(nx) > 0.34 and abs(ny + 0.20) < 0.32 and (abs(math.hypot(nx, ny + 0.20) - 0.46) <= 0.035 or abs(math.hypot(nx, ny + 0.20) - 0.60) <= 0.03)) else 0.0
        return (wave * 0.85, True)
    if glyph == "eq":
        # 5 crisp equalizer bars
        bars = ((-0.42, 0.28), (-0.21, 0.56), (0.0, 0.80), (0.21, 0.48), (0.42, 0.66))
        for bx, bh in bars:
            if abs(nx - bx) <= 0.075 and 0.44 - bh <= ny <= 0.44:
                return (1.0, ny < 0.44 - bh * 0.68)
        return (0.0, False)
    if glyph == "globe":
        outer = abs(dist - 0.50) <= 0.055
        if dist <= 0.50 and (outer or abs(ny) <= 0.04 or abs(ny - 0.25) <= 0.03 or abs(ny + 0.25) <= 0.03 or abs(nx) <= 0.04 or abs(abs(nx) / 0.52 - math.sqrt(max(0.0, 1.0 - (ny / 0.50) ** 2)) * 0.55) <= 0.07):
            return (1.0, outer)
        return (0.0, False)
    if glyph == "ring":
        if abs(dist - 0.48) <= 0.07:
            return (1.0, True)
        if abs(nx) + abs(ny) <= 0.28:
            return (1.0, False)
        return (0.0, False)
    if glyph == "star":
        ang = math.atan2(ny, nx) + math.pi / 2
        sector = (ang % (2 * math.pi / 5)) - math.pi / 5
        r_lim = 0.24 / max(0.32, math.cos(sector * 2.15))
        if dist <= min(0.58, r_lim):
            return (1.0, True)
        return (0.0, False)
    if glyph == "moon":
        if dist <= 0.48 and math.hypot(nx - 0.20, ny + 0.10) >= 0.36:
            return (1.0, False)
        if math.hypot(nx - 0.32, ny + 0.24) <= 0.09:
            return (1.0, True)
        return (0.0, False)
    if glyph == "diamond":
        man = abs(nx) + abs(ny)
        if 0.34 <= man <= 0.56:
            return (1.0, False)
        if man <= 0.20:
            return (1.0, True)
        return (0.0, False)
    if glyph == "paw":
        main = 1.0 if ((nx / 0.28) ** 2 + ((ny - 0.18) / 0.22) ** 2) <= 1.0 else 0.0
        toes = any(
            math.hypot(nx - tx, ny - ty) <= 0.11
            for tx, ty in ((-0.32, -0.10), (-0.12, -0.28), (0.12, -0.28), (0.32, -0.10))
        )
        return (1.0 if (main or toes) else 0.0, toes)
    if glyph == "persian":
        # Subtle TV frame with green/white/red top accent strip
        if abs(nx) <= 0.52 and -0.34 <= ny <= 0.34:
            if abs(nx) >= 0.43 or ny <= -0.25 or ny >= 0.25:
                return (1.0, False)
            if -0.10 <= nx <= 0.16 and abs(ny) <= (0.16 - nx) * 0.65:
                return (1.0, True)
        if abs(nx) <= 0.24 and 0.40 <= ny <= 0.47:
            return (1.0, False)
        return (0.0, False)
    # Default "screen" TV glyph
    frame = abs(nx) <= 0.54 and -0.36 <= ny <= 0.32 and (abs(nx) >= 0.45 or ny <= -0.27 or ny >= 0.23)
    stand = (abs(nx) <= 0.06 and 0.32 <= ny <= 0.44) or (abs(nx) <= 0.26 and 0.42 <= ny <= 0.49)
    tri = -0.12 <= nx <= 0.18 and abs(ny + 0.02) <= (0.18 - nx) * 0.62
    if tri:
        return (1.0, True)
    return (1.0 if (frame or stand) else 0.0, False)


def render_icon_png(slug: str) -> bytes:
    cached = _CACHE.get(slug)
    if cached is not None:
        return cached
    spec = next((item for item in _SPECS if item[0] == slug), _SPECS[-1])
    _, top, bot, accent, glyph = spec
    size = ICON_SIZE
    radius = size * 0.22
    half = size / 2.0
    limit = half - radius
    rows = bytearray()
    for y in range(size):
        rows.append(0)  # PNG filter type 0 (None)
        ty = y / (size - 1)
        br = top[0] + (bot[0] - top[0]) * ty
        bg = top[1] + (bot[1] - top[1]) * ty
        bb = top[2] + (bot[2] - top[2]) * ty
        dy = max(0.0, abs(y + 0.5 - half) - limit)
        ny = (y + 0.5 - half) / (half * 0.86)
        for x in range(size):
            dx = max(0.0, abs(x + 0.5 - half) - limit)
            sdf = math.hypot(dx, dy) - radius
            if sdf >= 1.0:
                rows.extend((0, 0, 0, 0))
                continue
            alpha = 1.0 if sdf <= 0.0 else 1.0 - sdf
            r, gr, b = br, bg, bb
            # Subtle inner highlight border
            if -2.5 <= sdf <= -0.4:
                r = r * 0.72 + 255 * 0.28
                gr = gr * 0.72 + 255 * 0.28
                b = b * 0.72 + 255 * 0.28
            nx = (x + 0.5 - half) / (half * 0.86)
            # Subtle Persian tricolor accent bar along top edge
            if glyph == "persian" and 0.09 <= ty <= 0.145 and abs(nx) <= 0.60:
                if nx < -0.20:
                    r, gr, b = 34.0, 197.0, 94.0
                elif nx <= 0.20:
                    r, gr, b = 248.0, 250.0, 252.0
                else:
                    r, gr, b = 239.0, 68.0, 68.0
            ga, use_accent = _glyph_alpha(glyph, nx, ny)
            if ga > 0.0:
                fr, fg, fb = accent if use_accent else (248, 250, 252)
                r = r * (1.0 - ga) + fr * ga
                gr = gr * (1.0 - ga) + fg * ga
                b = b * (1.0 - ga) + fb * ga
            rows.extend((int(r), int(gr), int(b), int(alpha * 255)))
    ihdr = struct.pack("!IIBBBBB", size, size, 8, 6, 0, 0, 0)
    png = (
        b"\x89PNG\r\n\x1a\n"
        + _png_chunk(b"IHDR", ihdr)
        + _png_chunk(b"IDAT", zlib.compress(bytes(rows), 9))
        + _png_chunk(b"IEND", b"")
    )
    _CACHE[slug] = png
    return png


def write_icons(directory: Path) -> list[str]:
    """Write all category fallback PNG badges into ``directory``."""
    directory.mkdir(parents=True, exist_ok=True)
    written = []
    for spec in _SPECS:
        slug = spec[0]
        filename = f"{slug}.png"
        atomic_write_bytes(directory / filename, render_icon_png(slug))
        written.append(filename)
    return written
