"""Self-hosted channel logo mirror builder for GitHub Pages (`logos/`).

Downloads and optimizes external `tvg-logo` images from priority playlists
(Persian HD/Clean, Sports HD, Bilingual FA-EN, 4K/FHD, Cinema HD, Full, Indian)
into compact <=160px WebP/PNG/SVG assets served directly from:

    https://4kings6114.github.io/IPTV/logos/<sha16>.<ext>
    https://4kings6114.github.io/IPTV/logos/manifest.json

Eliminates reliance on rate-limited or region-blocked third-party hosts
(e.g. `i.imgur.com`, `upload.wikimedia.org`) for both the Android app and
GitHub Pages users without routing traffic through third-party proxies.
Outputs stay inside `.cache/iptv/logo-mirror` and Pages staging — never Git.
"""

from __future__ import annotations

import argparse
import hashlib
import io
import ipaddress
import re
import shutil
import socket
import time
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.parse import urljoin, urlparse
from urllib.request import HTTPRedirectHandler, Request, build_opener

from .storage import atomic_write, atomic_write_bytes, compact_json_text, read_json

try:
    from PIL import Image  # type: ignore
except ImportError:  # pragma: no cover - optional in offline stdlib tests
    Image = None

MAX_IMAGE_PIXELS = 16_000_000
if Image is not None:
    Image.MAX_IMAGE_PIXELS = MAX_IMAGE_PIXELS

PRIORITY_PLAYLISTS: tuple[str, ...] = (
    "profile-persian-hd.m3u",
    "profile-persian-clean.m3u",
    "profile-sports-hd.m3u",
    "profile-fa-en.m3u",
    "profile-4k-fhd.m3u",
    "profile-cinema-hd.m3u",
    "profile-smart-tv.m3u",
    "playlist.m3u",
    "indian/playlist.m3u",
)

SELF_HOST_PREFIX = "https://4kings6114.github.io/IPTV/"
WIKIMEDIA_THUMB_RE = re.compile(r"(/thumb/.+?/)(\d+)px-([^/]+)$")
IMGUR_PAGE_RE = re.compile(
    r"^https?://(?:www\.|m\.)?imgur\.com/([A-Za-z0-9]{5,10})(?:[?#].*)?$",
    re.IGNORECASE,
)
TVG_LOGO_RE = re.compile(r'tvg-logo="([^"]+)"')
WIKIMEDIA_ALLOWED_WIDTHS = (250, 330, 500, 960)
UPGRADE_HTTPS_HOSTS = frozenset({
    "i.imgur.com",
    "imgur.com",
    "upload.wikimedia.org",
    "thumb.wikimedia.org",
    "raw.githubusercontent.com",
    "4kings6114.github.io",
    "i.ibb.co",
    "i.postimg.cc",
})
UA_BROWSER = (
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
)
UA_WIKIMEDIA = (
    "FourKingsTV/0.4.3 (https://github.com/4kings6114/IPTV; Pages logo mirror)"
)
# Request raster formats only — raw third-party SVGs are never mirrored on same-origin Pages (XSS guard).
ACCEPT_IMAGE = "image/webp,image/png,image/jpeg,image/gif;q=0.8,*/*;q=0.5"

MAX_INPUT_BYTES = 1_572_864  # 1.5 MiB per raw image
MAX_OUTPUT_BYTES = 163_840   # 160 KiB per mirrored asset
MAX_DIM_PX = 160
MAX_REDIRECTS = 5
ALLOWED_RASTER_EXTS = (".webp", ".png", ".jpg", ".gif")
FAIL_TTL_SECONDS = 72 * 3600
OK_TTL_SECONDS = 21 * 86400
DEFAULT_MAX_LOGOS = 1_600
DEFAULT_FETCH_PER_RUN = 350


def snap_wikimedia_width(requested_px: int = 250) -> int:
    for w in WIKIMEDIA_ALLOWED_WIDTHS:
        if w >= requested_px:
            return w
    return 250


def normalize_logo_url(raw: str, preferred_width_px: int = 250) -> str:
    """Must stay bit-for-bit aligned with Android `LogoUrlHelper.normalizeLogoUrl`."""
    url = (raw or "").strip()
    if not url:
        return ""
    hash_idx = url.find("#")
    if hash_idx > 0:
        url = url[:hash_idx].strip()
    if not url:
        return ""

    page_match = IMGUR_PAGE_RE.match(url)
    if page_match:
        return f"https://i.imgur.com/{page_match.group(1)}.png"

    parsed = urlparse(url)
    if parsed.scheme.lower() not in ("http", "https") or not parsed.hostname:
        return ""
    host = parsed.hostname.lower()
    if url.lower().startswith("http://") and host in UPGRADE_HTTPS_HOSTS:
        url = "https://" + url[7:]

    if host.endswith("wikimedia.org") and "/thumb/" in url:
        snapped = snap_wikimedia_width(preferred_width_px)
        m = WIKIMEDIA_THUMB_RE.search(url)
        if m:
            cur_w = int(m.group(2))
            if cur_w not in WIKIMEDIA_ALLOWED_WIDTHS or cur_w > snapped:
                url = url[: m.start()] + f"{m.group(1)}{snapped}px-{m.group(3)}"
    return url


def mirror_key(normalized_url: str) -> str:
    """Deterministic 16-hex-char SHA-256 prefix matching Android `LogoUrlHelper.mirrorKey`."""
    return hashlib.sha256(normalized_url.encode("utf-8")).hexdigest()[:16]


def user_agent_for_host(host: str) -> str:
    h = (host or "").lower()
    if h.endswith("wikimedia.org") or h.endswith("wikipedia.org"):
        return UA_WIKIMEDIA
    return UA_BROWSER


def is_public_host(host: str) -> bool:
    """Reject loopback, link-local, private, and reserved IP targets (SSRF guard)."""
    if not host or host in ("localhost", "localhost.localdomain"):
        return False
    try:
        ip = ipaddress.ip_address(host)
        return ip.is_global
    except ValueError:
        pass
    try:
        infos = socket.getaddrinfo(host, None, type=socket.SOCK_STREAM)
    except OSError:
        return False
    if not infos:
        return False
    for info in infos:
        addr = info[4][0]
        try:
            if not ipaddress.ip_address(addr).is_global:
                return False
        except ValueError:
            return False
    return True


def detect_image_format(data: bytes) -> str | None:
    """Validate raster image magic bytes; returns canonical extension or None.

    Raw SVGs are intentionally rejected so untrusted XML/script payloads are never
    hosted on the same origin as the static GitHub Pages dashboard.
    """
    if len(data) < 8:
        return None
    if data.startswith(b"\x89PNG\r\n\x1a\n"):
        return "png"
    if data.startswith(b"\xff\xd8\xff"):
        return "jpg"
    if data[:4] == b"RIFF" and data[8:12] == b"WEBP":
        return "webp"
    if data.startswith((b"GIF87a", b"GIF89a")):
        return "gif"
    return None


def optimize_image_bytes(data: bytes, max_dim: int = MAX_DIM_PX) -> tuple[str, bytes] | None:
    """Validate and optionally transcode raster logos into compact WebP (`<=160px`)."""
    if not data or len(data) > MAX_INPUT_BYTES:
        return None
    fmt = detect_image_format(data)
    if fmt is None:
        return None
    if Image is not None and fmt in ("png", "jpg", "webp"):
        try:
            with Image.open(io.BytesIO(data)) as img:
                # Reject oversized dimensions BEFORE decoding pixels into memory.
                if img.width <= 0 or img.height <= 0 or img.width * img.height > MAX_IMAGE_PIXELS:
                    return None
                img.load()
                converted = img.convert("RGBA" if "A" in img.getbands() or img.info.get("transparency") is not None else "RGB")
                if converted.width > max_dim or converted.height > max_dim:
                    resampler = getattr(Image, "Resampling", Image).LANCZOS
                    converted.thumbnail((max_dim, max_dim), resampler)
                out = io.BytesIO()
                converted.save(out, format="WEBP", quality=82, method=4)
                webp_bytes = out.getvalue()
                if webp_bytes and len(webp_bytes) <= MAX_OUTPUT_BYTES:
                    if len(webp_bytes) < len(data) or len(data) > MAX_OUTPUT_BYTES:
                        return ("webp", webp_bytes)
        except Exception:
            pass
    if len(data) <= MAX_OUTPUT_BYTES:
        return (fmt, data)
    return None


def collect_priority_urls(root: Path, max_logos: int = DEFAULT_MAX_LOGOS) -> list[tuple[str, str]]:
    """Return ordered unique `(key, normalized_url)` pairs prioritized by user profile."""
    seen: set[str] = set()
    ordered: list[tuple[str, str]] = []
    for rel in PRIORITY_PLAYLISTS:
        path = root / rel
        if not path.is_file() or path.is_symlink():
            continue
        try:
            text = path.read_text(encoding="utf-8", errors="replace")
        except OSError:
            continue
        for raw in TVG_LOGO_RE.findall(text):
            if raw.startswith(SELF_HOST_PREFIX):
                continue
            norm = normalize_logo_url(raw)
            if not norm or norm.startswith(SELF_HOST_PREFIX):
                continue
            key = mirror_key(norm)
            if key in seen:
                continue
            seen.add(key)
            ordered.append((key, norm))
            if len(ordered) >= max_logos:
                return ordered
    return ordered


class _SafeRedirectHandler(HTTPRedirectHandler):
    """Validates scheme, public host, and hop count BEFORE following every HTTP redirect."""

    max_redirections = MAX_REDIRECTS
    max_repeats = 2

    def redirect_request(self, req, fp, code, msg, headers, newurl):
        resolved = urljoin(req.full_url, newurl)
        parsed = urlparse(resolved)
        if parsed.scheme.lower() not in ("http", "https"):
            raise URLError(f"Blocked redirect scheme: {parsed.scheme}")
        target_host = (parsed.hostname or "").lower()
        if not is_public_host(target_host):
            raise URLError(f"Blocked redirect to non-public host: {target_host}")
        hops = getattr(req, "_fk_redirect_hops", 0) + 1
        if hops > MAX_REDIRECTS:
            raise URLError("Too many redirects")
        next_req = super().redirect_request(req, fp, code, msg, headers, resolved)
        if next_req is None:
            return None
        next_req.remove_header("Authorization")
        next_req.remove_header("Cookie")
        next_req.add_header("User-Agent", user_agent_for_host(target_host))
        next_req.add_header("Accept", ACCEPT_IMAGE)
        next_req._fk_redirect_hops = hops
        return next_req


_SAFE_OPENER = build_opener(_SafeRedirectHandler())


def _download_bytes(url: str, timeout: float = 8.0) -> bytes | None:
    parsed = urlparse(url)
    if parsed.scheme.lower() not in ("http", "https"):
        return None
    host = (parsed.hostname or "").lower()
    if not is_public_host(host):
        return None
    req = Request(
        url,
        headers={
            "User-Agent": user_agent_for_host(host),
            "Accept": ACCEPT_IMAGE,
        },
    )
    try:
        with _SAFE_OPENER.open(req, timeout=timeout) as resp:
            if getattr(resp, "status", 200) >= 400:
                return None
            final_parsed = urlparse(resp.geturl())
            final_host = (final_parsed.hostname or "").lower()
            if final_parsed.scheme.lower() not in ("http", "https"):
                return None
            if final_host and final_host != host and not is_public_host(final_host):
                return None
            buf = bytearray()
            while True:
                chunk = resp.read(32768)
                if not chunk:
                    break
                buf.extend(chunk)
                if len(buf) > MAX_INPUT_BYTES:
                    return None
            return bytes(buf)
    except (HTTPError, URLError, OSError, TimeoutError, ValueError):
        return None


def build_logo_mirror(
    root: Path,
    cache_dir: Path,
    *,
    max_logos: int = DEFAULT_MAX_LOGOS,
    max_fetch_per_run: int = DEFAULT_FETCH_PER_RUN,
    workers: int = 12,
    now_ts: float | None = None,
    fetcher=_download_bytes,
) -> dict:
    """Incrementally populate `cache_dir` with mirrored logo assets & `manifest.json`."""
    now = time.time() if now_ts is None else now_ts
    cache_dir.mkdir(parents=True, exist_ok=True)
    state_path = cache_dir / "_state.json"
    state = read_json(state_path) if state_path.is_file() else {}
    ok_meta: dict = dict(state.get("ok") or {})
    fail_meta: dict = dict(state.get("fail") or {})

    targets = collect_priority_urls(root, max_logos=max_logos)
    target_keys = {k for k, _ in targets}

    to_fetch: list[tuple[str, str]] = []
    for key, url in targets:
        rec = ok_meta.get(key)
        if rec and (cache_dir / rec["file"]).is_file():
            if now - float(rec.get("ts", 0)) < OK_TTL_SECONDS:
                continue
        failed_at = fail_meta.get(key)
        if failed_at and now - float(failed_at) < FAIL_TTL_SECONDS:
            continue
        to_fetch.append((key, url))
        if len(to_fetch) >= max_fetch_per_run:
            break

    fetched_ok = 0
    fetched_fail = 0
    if to_fetch:
        if workers > 1 and len(to_fetch) > 1:
            with ThreadPoolExecutor(max_workers=workers) as pool:
                futs = {pool.submit(fetcher, url): (key, url) for key, url in to_fetch}
                for fut in as_completed(futs):
                    key, _ = futs[fut]
                    try:
                        raw = fut.result()
                    except Exception:
                        raw = None
                    opt = optimize_image_bytes(raw) if raw else None
                    if opt is None:
                        fail_meta[key] = int(now)
                        fetched_fail += 1
                    else:
                        ext, payload = opt
                        fname = f"{key}.{ext}"
                        old_rec = ok_meta.get(key)
                        if old_rec and old_rec.get("file") and old_rec["file"] != fname:
                            (cache_dir / old_rec["file"]).unlink(missing_ok=True)
                        atomic_write_bytes(cache_dir / fname, payload)
                        ok_meta[key] = {"file": fname, "ts": int(now), "bytes": len(payload)}
                        fail_meta.pop(key, None)
                        fetched_ok += 1
        else:
            for key, url in to_fetch:
                raw = fetcher(url)
                opt = optimize_image_bytes(raw) if raw else None
                if opt is None:
                    fail_meta[key] = int(now)
                    fetched_fail += 1
                else:
                    ext, payload = opt
                    fname = f"{key}.{ext}"
                    atomic_write_bytes(cache_dir / fname, payload)
                    ok_meta[key] = {"file": fname, "ts": int(now), "bytes": len(payload)}
                    fail_meta.pop(key, None)
                    fetched_ok += 1

    # Prune stale logo files no longer in target set
    entries: dict[str, str] = {}
    total_bytes = 0
    for key in list(ok_meta):
        rec = ok_meta[key]
        fname = rec.get("file", "")
        fpath = cache_dir / fname
        allowed_ext = fname.lower().endswith(ALLOWED_RASTER_EXTS)
        if key not in target_keys or not fname or not allowed_ext or not fpath.is_file():
            if fname and (key not in target_keys or not allowed_ext):
                fpath.unlink(missing_ok=True)
            ok_meta.pop(key, None)
            continue
        entries[key] = fname
        total_bytes += int(rec.get("bytes") or fpath.stat().st_size)

    fail_meta = {
        k: v for k, v in fail_meta.items() if k in target_keys and now - float(v) < FAIL_TTL_SECONDS
    }

    manifest = {
        "version": 1,
        "base": "logos/",
        "count": len(entries),
        "total_bytes": total_bytes,
        "entries": entries,
    }
    atomic_write(cache_dir / "manifest.json", compact_json_text(manifest))
    atomic_write(state_path, compact_json_text({"ok": ok_meta, "fail": fail_meta}))
    return {
        "targets": len(targets),
        "mirrored": len(entries),
        "fetched_ok": fetched_ok,
        "fetched_fail": fetched_fail,
        "total_bytes": total_bytes,
        "pillow": Image is not None,
    }


def copy_logo_mirror(cache_dir: Path, destination: Path) -> int:
    """Copy staged mirror logos and `manifest.json` into Pages output directory."""
    manifest_path = cache_dir / "manifest.json"
    if not manifest_path.is_file():
        return 0
    manifest = read_json(manifest_path)
    entries = manifest.get("entries")
    if not isinstance(entries, dict) or not entries:
        return 0
    destination.mkdir(parents=True, exist_ok=True)
    copied: dict[str, str] = {}
    for key, fname in entries.items():
        if (
            not isinstance(fname, str)
            or "/" in fname
            or "\\" in fname
            or fname.startswith(".")
            or not fname.lower().endswith(ALLOWED_RASTER_EXTS)
        ):
            continue
        src = cache_dir / fname
        if src.is_file() and not src.is_symlink():
            shutil.copyfile(src, destination / fname)
            copied[key] = fname
    if not copied:
        return 0
    clean_manifest = {
        "version": 1,
        "base": "logos/",
        "count": len(copied),
        "entries": copied,
    }
    atomic_write(destination / "manifest.json", compact_json_text(clean_manifest))
    return len(copied)


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=Path("."))
    parser.add_argument("--cache", type=Path, default=Path(".cache/iptv/logo-mirror"))
    parser.add_argument("--max-logos", type=int, default=DEFAULT_MAX_LOGOS)
    parser.add_argument("--max-fetch", type=int, default=DEFAULT_FETCH_PER_RUN)
    parser.add_argument("--workers", type=int, default=12)
    args = parser.parse_args(argv)
    summary = build_logo_mirror(
        args.root,
        args.cache,
        max_logos=args.max_logos,
        max_fetch_per_run=args.max_fetch,
        workers=args.workers,
    )
    print(compact_json_text(summary))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
