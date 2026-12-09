"""On-demand local ffmpeg/ffprobe stream inspection for the private Telegram bot.

Stream URLs are parsed transiently in memory from the published playlist and
never written to disk caches or surfaced in error messages.
"""

import ipaddress
import json
import re
import shutil
import socket
import subprocess
import tempfile
import time
from pathlib import Path
from urllib.parse import urlsplit

from .views import clean, normalized

_ATTR_RE = re.compile(r'([A-Za-z0-9_-]+)="([^"]*)"')
_VLC_HEADER_MAP = {
    "http-user-agent": "user-agent",
    "http-referrer": "referer",
    "http-origin": "origin",
}
_SAFE_HEADER_KEYS = frozenset({"user-agent", "referer", "origin"})
_UNIVERSAL_VIDEO = frozenset({"h264", "mpeg2video", "mpeg4"})
_UNIVERSAL_AUDIO = frozenset({"aac", "mp3", "mp2"})
_INTERLACED_ORDERS = frozenset({"tt", "bb", "tb", "bt"})
_TEN_BIT_HINTS = ("10le", "10be", "p010", "12le", "12be", "p012")
_PROTOCOL_WHITELIST = "http,https,tcp,tls,crypto,httpproxy"
_STDERR_MAX_BYTES = 131072
_MAX_PHOTO_BYTES = 2 * 1024 * 1024
_MAX_VIDEO_BYTES = 12 * 1024 * 1024
_MIN_CLIP_SECONDS = 5
_MAX_CLIP_SECONDS = 15
_DEFAULT_CLIP_SECONDS = 8

_SPEED_RE = re.compile(r"^speed=\s*([0-9]+(?:\.[0-9]+)?)x", re.M)
_BLACK_START_RE = re.compile(r"black_start:\s*([0-9]+(?:\.[0-9]+)?)")
_BLACK_DUR_RE = re.compile(r"black_duration:\s*([0-9]+(?:\.[0-9]+)?)")
_FREEZE_START_RE = re.compile(r"freeze_start:\s*([0-9]+(?:\.[0-9]+)?)")
_FREEZE_DUR_RE = re.compile(r"freeze_duration:\s*([0-9]+(?:\.[0-9]+)?)")
_SILENCE_START_RE = re.compile(r"silence_start:\s*([0-9]+(?:\.[0-9]+)?)")
_SILENCE_DUR_RE = re.compile(r"silence_duration:\s*([0-9]+(?:\.[0-9]+)?)")

ANOMALY_LABELS_FA = {
    "black": "صفحه سیاه",
    "frozen": "تصویر فریز",
    "silent": "بی‌صدا",
    "no_audio": "بدون ترک صدا",
}


_CGNAT_NET = ipaddress.ip_network("100.64.0.0/10")
_BLOCKED_HOST_SUFFIXES = (".localhost", ".local", ".internal", ".home.arpa", ".localdomain")


def _is_global_ip(raw_ip: str) -> bool:
    try:
        ip = ipaddress.ip_address(raw_ip.split("%", 1)[0])
    except ValueError:
        return False
    if isinstance(ip, ipaddress.IPv6Address) and ip.ipv4_mapped is not None:
        ip = ip.ipv4_mapped
    if isinstance(ip, ipaddress.IPv4Address) and ip in _CGNAT_NET:
        return False
    return bool(
        ip.is_global
        and not ip.is_private
        and not ip.is_loopback
        and not ip.is_link_local
        and not ip.is_multicast
        and not ip.is_reserved
        and not ip.is_unspecified
    )


def _has_safe_hostname_syntax(host: str) -> bool:
    clean = (host or "").strip().rstrip(".").lower()
    if not clean or len(clean) > 253:
        return False
    if clean == "localhost" or clean.endswith(_BLOCKED_HOST_SUFFIXES):
        return False
    bare = clean.split("%", 1)[0]
    try:
        ipaddress.ip_address(bare)
        return _is_global_ip(bare)
    except ValueError:
        pass
    if "." not in clean:
        return False
    parts = clean.split(".")
    if any(not p for p in parts):
        return False
    # Reject non-canonical integer/octal/hex IPv4 shorthands (e.g. 0177.0.0.1, 0x7f.1).
    if all(p.isdigit() or p.startswith("0x") for p in parts):
        return False
    return True


def _is_public_host(host: str) -> bool:
    if not _has_safe_hostname_syntax(host):
        return False
    clean = host.strip().rstrip(".").lower().split("%", 1)[0]
    try:
        ipaddress.ip_address(clean)
        return _is_global_ip(clean)
    except ValueError:
        pass
    try:
        infos = socket.getaddrinfo(clean, None, type=socket.SOCK_STREAM)
    except OSError:
        return False
    if not infos:
        return False
    return all(_is_global_ip(info[4][0]) for info in infos)


def _safe_http_url(url: str) -> bool:
    if not url or len(url) > 2048 or any(ch in url for ch in "\r\n\x00"):
        return False
    try:
        parsed = urlsplit(url)
        _ = parsed.port
    except ValueError:
        return False
    if parsed.scheme.lower() not in {"http", "https"}:
        return False
    if parsed.username is not None or parsed.password is not None:
        return False
    return bool(parsed.hostname) and _has_safe_hostname_syntax(parsed.hostname)


def _safe_public_stream_url(url: str) -> bool:
    if not _safe_http_url(url):
        return False
    host = urlsplit(url).hostname or ""
    return _is_public_host(host)


def _split_url_and_headers(raw_url: str, vlc_headers: dict[str, str]) -> tuple[str, dict[str, str]]:
    headers = dict(vlc_headers)
    url = raw_url.strip()
    if "|" in url:
        base, _, tail = url.partition("|")
        url = base.strip()
        for part in tail.split("&"):
            if "=" not in part:
                continue
            k, _, v = part.partition("=")
            key = k.strip().lower()
            val = v.strip()
            if key in _SAFE_HEADER_KEYS and val and not any(ch in val for ch in "\r\n\x00"):
                headers[key] = val[:512]
    return url, headers


def iter_m3u_channels(m3u_text: str):
    """Yield sanitized channel dicts from M3U text without touching disk."""
    attrs: dict[str, str] = {}
    name = ""
    vlc_headers: dict[str, str] = {}
    pending = False
    for raw_line in m3u_text.splitlines():
        line = raw_line.strip()
        if not line:
            continue
        if line.startswith("#EXTINF:"):
            head, _, title = line.partition(",")
            attrs = {k.lower(): v for k, v in _ATTR_RE.findall(head)}
            name = title.strip()
            vlc_headers = {}
            pending = True
        elif pending and line.startswith("#EXTVLCOPT:"):
            opt = line.partition(":")[2]
            if "=" in opt:
                k, _, v = opt.partition("=")
                mapped = _VLC_HEADER_MAP.get(k.strip().lower())
                val = v.strip()
                if mapped and val and not any(ch in val for ch in "\r\n\x00"):
                    vlc_headers[mapped] = val[:512]
        elif line.startswith("#"):
            continue
        elif pending:
            url, headers = _split_url_and_headers(line, vlc_headers)
            pending = False
            if _safe_http_url(url):
                yield {
                    "name": clean(name, 120),
                    "group": clean(attrs.get("group-title", ""), 80),
                    "tvg_id": clean(attrs.get("tvg-id", ""), 80),
                    "chno": clean(attrs.get("tvg-chno", ""), 12),
                    "url": url,
                    "headers": headers,
                }
            attrs = {}
            name = ""
            vlc_headers = {}


def find_channel_in_m3u(m3u_text: str, query: str) -> tuple[dict | None, int]:
    """Find best matching channel by exact #chno / tvg-id / name, else substring."""
    raw = (query or "").strip()
    if not raw or len(raw) > 128:
        return None, 0
    channels = list(iter_m3u_channels(m3u_text))
    num_query = raw[1:].strip() if raw.startswith("#") else raw
    if num_query.isdigit():
        for ch in channels:
            if ch["chno"] == num_query:
                return ch, 1
    term = normalized(raw)
    if not term:
        return None, 0
    for ch in channels:
        if ch["tvg_id"] and normalized(ch["tvg_id"]) == term:
            return ch, 1
    for ch in channels:
        if normalized(ch["name"]) == term:
            return ch, 1
    matches = [
        ch
        for ch in channels
        if term in normalized(f"{ch['name']} {ch['tvg_id']}")
    ]
    if not matches:
        return None, 0
    matches.sort(key=lambda c: (not normalized(c["name"]).startswith(term), len(c["name"])))
    return matches[0], len(matches)


def _run_tool(command: list[str], timeout: float) -> tuple[int, bytes, bytes]:
    with tempfile.TemporaryFile() as out, tempfile.TemporaryFile() as err:
        proc = subprocess.run(
            command,
            stdin=subprocess.DEVNULL,
            stdout=out,
            stderr=err,
            timeout=max(0.5, timeout),
            check=False,
        )
        out.seek(0)
        err.seek(0, 2)
        size = err.tell()
        err.seek(max(0, size - _STDERR_MAX_BYTES))
        return proc.returncode, out.read(65536), err.read(_STDERR_MAX_BYTES)


def _parse_fps(raw) -> float:
    if not isinstance(raw, str) or not raw.strip():
        return 0.0
    text = raw.strip()
    try:
        if "/" in text:
            num_s, den_s = text.split("/", 1)
            den = float(den_s)
            if den <= 0:
                return 0.0
            fps = float(num_s) / den
        else:
            fps = float(text)
    except ValueError:
        return 0.0
    if not (0.5 <= fps <= 240.0):
        return 0.0
    return round(fps, 2) if abs(fps - round(fps)) > 0.01 else float(round(fps))


def _parse_bitrate(raw) -> int:
    if type(raw) is int:
        val = raw
    elif isinstance(raw, str) and raw.strip().isdigit():
        val = int(raw.strip())
    else:
        return 0
    return val if 1_000 <= val <= 200_000_000 else 0


def _event_dur(text: str, start_re: re.Pattern, dur_re: re.Pattern, total_s: float) -> float:
    durs = [float(m.group(1)) for m in dur_re.finditer(text)]
    starts = [float(m.group(1)) for m in start_re.finditer(text)]
    best = sum(durs)
    if len(starts) > len(durs) and total_s > 0:
        best = max(best, sum(durs) + max(0.0, total_s - starts[-1]))
    return best


def probe_stream(
    url: str,
    headers: dict[str, str] | None = None,
    *,
    seconds: float = 3.0,
    timeout: float = 25.0,
    snapshot: bool = False,
) -> tuple[dict, bytes | None]:
    """Run bounded ffprobe + short ffmpeg decode (and optional temporary JPEG frame)."""
    if not _safe_public_stream_url(url):
        return {"status": "failed", "reason": "آدرس استریم عمومی و معتبر نیست."}, None
    ffmpeg = shutil.which("ffmpeg")
    ffprobe = shutil.which("ffprobe")
    if not ffmpeg:
        return {"status": "unavailable", "reason": "ffmpeg روی سیستم محلی نصب نیست."}, None

    network = [
        "-protocol_whitelist",
        _PROTOCOL_WHITELIST,
        "-rw_timeout",
        str(int(min(15.0, timeout) * 1_000_000)),
        "-analyzeduration",
        str(int(seconds * 1_000_000)),
        "-probesize",
        "1048576",
    ]
    clean_headers = {
        k.lower(): v
        for k, v in (headers or {}).items()
        if k.lower() in _SAFE_HEADER_KEYS
        and isinstance(v, str)
        and v
        and not any(ch in v for ch in "\r\n\x00")
    }
    if clean_headers:
        network += [
            "-headers",
            "".join(f"{k}: {v}\r\n" for k, v in sorted(clean_headers.items())),
        ]

    started = time.monotonic()
    deadline = started + timeout
    details: dict = {}
    try:
        if ffprobe:
            code, body, _ = _run_tool(
                [
                    ffprobe,
                    "-v",
                    "fatal",
                    *network,
                    "-read_intervals",
                    f"%+{seconds}",
                    "-show_entries",
                    "stream=codec_type,codec_name,height,width,avg_frame_rate,r_frame_rate,"
                    "bit_rate,pix_fmt,channels,field_order:format=bit_rate",
                    "-of",
                    "json",
                    url,
                ],
                deadline - time.monotonic(),
            )
            if code:
                return {"status": "failed", "reason": "ffprobe نتوانست استریم را بخواند."}, None
            data = json.loads(body)
            streams = data.get("streams", []) if isinstance(data, dict) else []
            video = [s for s in streams if isinstance(s, dict) and s.get("codec_type") == "video"]
            audio = [s for s in streams if isinstance(s, dict) and s.get("codec_type") == "audio"]
            if not video and not audio:
                return {"status": "failed", "reason": "ترک صدا یا تصویر پیدا نشد."}, None
            v_codecs = {str(s.get("codec_name", "")).lower()[:40] for s in video if s.get("codec_name")}
            a_codecs = {str(s.get("codec_name", "")).lower()[:40] for s in audio if s.get("codec_name")}
            details = {
                "video": bool(video),
                "audio": bool(audio),
                "codecs": sorted({str(s.get("codec_name", "unknown"))[:40] for s in video + audio}),
                "resolution": max(
                    (s.get("height", 0) for s in video if type(s.get("height")) is int), default=0
                ),
                "width": max(
                    (s.get("width", 0) for s in video if type(s.get("width")) is int), default=0
                ),
            }
            for s in video:
                fps = _parse_fps(s.get("avg_frame_rate")) or _parse_fps(s.get("r_frame_rate"))
                if fps > 0:
                    details["fps"] = fps
                    break
            pix = next(
                (
                    str(s.get("pix_fmt", "")).strip().lower()[:24]
                    for s in video
                    if isinstance(s.get("pix_fmt"), str) and s.get("pix_fmt").strip()
                ),
                "",
            )
            hdr10 = bool(pix and any(h in pix for h in _TEN_BIT_HINTS))
            if hdr10:
                details["hdr_or_10bit"] = True
            if any(str(s.get("field_order", "")).lower() in _INTERLACED_ORDERS for s in video):
                details["interlaced"] = True
            fmt = data.get("format") if isinstance(data.get("format"), dict) else {}
            br = _parse_bitrate(fmt.get("bit_rate"))
            if not br:
                v_brs = [_parse_bitrate(s.get("bit_rate")) for s in video]
                a_brs = [_parse_bitrate(s.get("bit_rate")) for s in audio]
                if (not video) or any(v_brs):
                    stream_sum = sum(v_brs) + sum(a_brs)
                    if 1_000 <= stream_sum <= 200_000_000:
                        br = stream_sum
            if br:
                details["bitrate"] = br
            ach = max(
                (s.get("channels", 0) for s in audio if type(s.get("channels")) is int), default=0
            )
            if ach > 0:
                details["audio_channels"] = ach
            if v_codecs or a_codecs:
                univ = (
                    not hdr10
                    and (not v_codecs or v_codecs <= _UNIVERSAL_VIDEO)
                    and (not a_codecs or a_codecs <= _UNIVERSAL_AUDIO)
                )
                details["tv_compat"] = "universal" if univ else "modern"

        filters: list[str] = []
        if details.get("video"):
            filters += ["-vf", "blackdetect=d=2.1:pix_th=0.10,freezedetect=n=0.003:d=2.25"]
        if details.get("audio"):
            filters += ["-af", "silencedetect=n=-55dB:d=2.25"]
        code, stdout_b, stderr_b = _run_tool(
            [
                ffmpeg,
                "-nostdin",
                "-hide_banner",
                "-v",
                "info" if filters else "fatal",
                "-xerror",
                "-threads",
                "1",
                *network,
                "-i",
                url,
                "-t",
                str(seconds),
                "-map",
                "0:v:0?",
                "-map",
                "0:a:0?",
                *filters,
                "-threads",
                "1",
                "-progress",
                "pipe:1",
                "-nostats",
                "-f",
                "null",
                "-",
            ],
            deadline - time.monotonic(),
        )
        progress = stdout_b.decode("utf-8", "replace")
        err_text = stderr_b.decode("utf-8", "replace")
        us_vals = [
            int(v)
            for line in progress.splitlines()
            if line.startswith("out_time_us=")
            for v in (line.partition("=")[2].strip(),)
            if v.lstrip("-").isdigit() and int(v) > 0
        ]
        probe_ms = max(0, int((time.monotonic() - started) * 1000))
        if code or not us_vals:
            return {
                **details,
                "status": "failed",
                "probe_ms": probe_ms,
                "reason": "رمزگشایی ناموفق بود یا خروجی صدا/تصویر نداشت.",
            }, None
        decoded_s = max(us_vals) / 1_000_000.0
        anoms = []
        if details.get("video") and not details.get("audio"):
            anoms.append("no_audio")
        if details.get("video"):
            if _event_dur(err_text, _BLACK_START_RE, _BLACK_DUR_RE, decoded_s) >= max(
                0.25, decoded_s * 0.75
            ):
                anoms.append("black")
            if _event_dur(err_text, _FREEZE_START_RE, _FREEZE_DUR_RE, decoded_s) >= max(
                0.25, decoded_s * 0.80
            ):
                anoms.append("frozen")
        if details.get("audio"):
            if _event_dur(err_text, _SILENCE_START_RE, _SILENCE_DUR_RE, decoded_s) >= max(
                0.25, decoded_s * 0.80
            ):
                anoms.append("silent")
        result = {
            **details,
            "status": "decoded",
            "seconds": seconds,
            "probe_ms": probe_ms,
            "reason": "رمزگشایی زنده با موفقیت انجام شد.",
        }
        if anoms:
            result["anomalies"] = sorted(anoms)
        speeds = _SPEED_RE.findall(progress)
        if speeds:
            try:
                spd = float(speeds[-1])
                if 0 < spd <= 1000:
                    result["speed"] = round(spd, 2)
            except ValueError:
                pass

        photo_bytes = None
        remaining = deadline - time.monotonic()
        if snapshot and details.get("video", True) and remaining > 2.0:
            with tempfile.TemporaryDirectory() as tmp:
                shot_path = Path(tmp) / "frame.jpg"
                shot_code, _, _ = _run_tool(
                    [
                        ffmpeg,
                        "-nostdin",
                        "-hide_banner",
                        "-v",
                        "fatal",
                        "-threads",
                        "1",
                        *network,
                        "-i",
                        url,
                        "-frames:v",
                        "1",
                        "-vf",
                        "scale='min(960,iw)':-2",
                        "-q:v",
                        "5",
                        "-y",
                        str(shot_path),
                    ],
                    min(15.0, remaining),
                )
                if shot_code == 0 and shot_path.is_file():
                    raw_img = shot_path.read_bytes()
                    if 0 < len(raw_img) <= _MAX_PHOTO_BYTES:
                        photo_bytes = raw_img
        return result, photo_bytes
    except subprocess.TimeoutExpired:
        return {
            **details,
            "status": "timeout",
            "probe_ms": max(0, int((time.monotonic() - started) * 1000)),
            "reason": "زمان تست زنده به پایان رسید (timeout).",
        }, None
    except (OSError, ValueError, TypeError):
        return {
            **details,
            "status": "failed",
            "reason": "اجرای ابزار تست یا خواندن خروجی آن ناموفق بود.",
        }, None


def format_probe_result(channel: dict, result: dict, total_matches: int = 1) -> str:
    """Format a safe Persian plain-text probe result (never embeds stream URLs)."""
    status = result.get("status", "failed")
    if status == "unavailable":
        return (
            "⚠️ ابزار ffmpeg روی این سیستم نصب نیست.\n"
            "برای فعال شدن دستور /probe یکی از دستورهای زیر را اجرا کنید:\n"
            "• ویندوز: winget install Gyan.FFmpeg\n"
            "• مک: brew install ffmpeg\n"
            "• اوبونتو/دبیان: sudo apt install ffmpeg"
        )
    icon = {"decoded": "✅", "timeout": "⏱️", "failed": "❌"}.get(status, "ℹ️")
    label = {"decoded": "پخش سالم (decoded)", "timeout": "اتمام زمان (timeout)", "failed": "ناموفق"}.get(
        status, status
    )
    chno = f"#{channel['chno']} · " if channel.get("chno") else ""
    lines = [
        f"{icon} تست زنده ffmpeg: {chno}{channel.get('name', 'نامشخص')}",
    ]
    if channel.get("group"):
        lines.append(f"دسته: {channel['group']}")
    lines.append(f"وضعیت: {label}")
    specs = []
    if result.get("resolution"):
        res_txt = (
            f"{result['width']}×{result['resolution']} ({result['resolution']}p)"
            if result.get("width")
            else f"{result['resolution']}p"
        )
        specs.append(res_txt)
    if result.get("fps"):
        specs.append(f"{result['fps']} fps")
    if result.get("codecs"):
        specs.append("+".join(result["codecs"]))
    if result.get("bitrate"):
        specs.append(f"{result['bitrate'] / 1_000_000:.2f} Mbps")
    if result.get("audio_channels"):
        ch_n = result["audio_channels"]
        ch_lbl = {1: "Mono", 2: "Stereo", 6: "5.1"}.get(ch_n, f"{ch_n}ch")
        specs.append(f"صدا: {ch_lbl}")
    if result.get("hdr_or_10bit"):
        specs.append("10-bit/HDR")
    if result.get("interlaced"):
        specs.append("Interlaced")
    if specs:
        lines.append("مشخصات: " + " · ".join(specs))
    compat = result.get("tv_compat")
    if compat == "universal":
        lines.append("سازگاری: عمومی (Smart TV / گوشی / مرورگر ✓)")
    elif compat == "modern":
        lines.append("سازگاری: کدک مدرن (HEVC/10-bit/AC3 — نیازمند پلیر جدیدتر)")
    timing = []
    if result.get("probe_ms"):
        timing.append(f"زمان بررسی: {result['probe_ms'] / 1000:.1f} ثانیه")
    if result.get("speed"):
        timing.append(f"سرعت decode: {result['speed']}x")
    if timing:
        lines.append(" · ".join(timing))
    anoms = result.get("anomalies") or []
    if anoms:
        fa_anoms = "، ".join(ANOMALY_LABELS_FA.get(a, a) for a in anoms)
        lines.append(f"⚠️ هشدار محتوا: {fa_anoms}")
    if status != "decoded" and result.get("reason"):
        lines.append(f"جزئیات: {result['reason']}")
    if total_matches > 1:
        lines.append(f"(از بین {total_matches} نتیجهٔ مشابه؛ برای دقت بیشتر شماره #کانال را بدهید)")
    return "\n".join(lines)


def clamp_clip_seconds(raw) -> int:
    """Clamp clip length strictly to [_MIN_CLIP_SECONDS, _MAX_CLIP_SECONDS]."""
    try:
        val = int(raw)
    except (TypeError, ValueError):
        return _DEFAULT_CLIP_SECONDS
    return max(_MIN_CLIP_SECONDS, min(_MAX_CLIP_SECONDS, val))


def parse_clip_argument(argument: str) -> tuple[str, int]:
    """Parse '/clip <query> [seconds]' or '/clip [seconds] <query>' safely."""
    raw = (argument or "").strip()
    if not raw:
        return "", _DEFAULT_CLIP_SECONDS
    parts = raw.split()
    if len(parts) >= 2:
        if parts[-1].isdigit() and not parts[-1].startswith("#"):
            sec = int(parts[-1])
            if 1 <= sec <= 60:
                return " ".join(parts[:-1]).strip(), clamp_clip_seconds(sec)
        if parts[0].isdigit() and not parts[0].startswith("#"):
            sec = int(parts[0])
            if 1 <= sec <= 60:
                return " ".join(parts[1:]).strip(), clamp_clip_seconds(sec)
    return raw, _DEFAULT_CLIP_SECONDS


def record_clip(
    url: str,
    headers: dict[str, str] | None = None,
    *,
    seconds: int = _DEFAULT_CLIP_SECONDS,
    timeout: float = 45.0,
) -> tuple[dict, bytes | None]:
    """Record a short temporary MP4 test clip (5-15s, <=12 MB) and delete it immediately."""
    if not _safe_public_stream_url(url):
        return {"status": "failed", "reason": "آدرس استریم عمومی و معتبر نیست."}, None
    ffmpeg = shutil.which("ffmpeg")
    if not ffmpeg:
        return {"status": "unavailable", "reason": "ffmpeg روی سیستم محلی نصب نیست."}, None

    duration = clamp_clip_seconds(seconds)
    network = [
        "-protocol_whitelist",
        _PROTOCOL_WHITELIST,
        "-rw_timeout",
        str(int(min(15.0, timeout) * 1_000_000)),
    ]
    clean_headers = {
        k.lower(): v
        for k, v in (headers or {}).items()
        if k.lower() in _SAFE_HEADER_KEYS
        and isinstance(v, str)
        and v
        and not any(ch in v for ch in "\r\n\x00")
    }
    if clean_headers:
        network += [
            "-headers",
            "".join(f"{k}: {v}\r\n" for k, v in sorted(clean_headers.items())),
        ]

    started = time.monotonic()
    deadline = started + max(15.0, float(timeout))
    try:
        with tempfile.TemporaryDirectory(prefix="iptv-clip-") as tmpdir:
            clip_path = Path(tmpdir) / "clip.mp4"
            attempts = (
                (
                    "copy",
                    [
                        ffmpeg,
                        "-nostdin",
                        "-v",
                        "error",
                        "-y",
                        *network,
                        "-i",
                        url,
                        "-t",
                        str(duration),
                        "-map",
                        "0:v:0?",
                        "-map",
                        "0:a:0?",
                        "-c",
                        "copy",
                        "-bsf:a",
                        "aac_adtstoasc",
                        "-movflags",
                        "+faststart",
                        "-fs",
                        str(_MAX_VIDEO_BYTES),
                        str(clip_path),
                    ],
                ),
                (
                    "transcode",
                    [
                        ffmpeg,
                        "-nostdin",
                        "-v",
                        "error",
                        "-y",
                        *network,
                        "-i",
                        url,
                        "-t",
                        str(duration),
                        "-map",
                        "0:v:0?",
                        "-map",
                        "0:a:0?",
                        "-c:v",
                        "libx264",
                        "-preset",
                        "ultrafast",
                        "-crf",
                        "28",
                        "-vf",
                        "scale='min(854,iw)':-2",
                        "-pix_fmt",
                        "yuv420p",
                        "-c:a",
                        "aac",
                        "-b:a",
                        "96k",
                        "-movflags",
                        "+faststart",
                        "-fs",
                        str(_MAX_VIDEO_BYTES),
                        str(clip_path),
                    ],
                ),
            )
            for mode, cmd in attempts:
                remaining = deadline - time.monotonic()
                if remaining < 5.0:
                    break
                if clip_path.exists():
                    clip_path.unlink()
                code, _, _ = _run_tool(cmd, remaining)
                if code == 0 and clip_path.is_file():
                    data = clip_path.read_bytes()
                    if 0 < len(data) <= _MAX_VIDEO_BYTES:
                        return {
                            "status": "ok",
                            "seconds": duration,
                            "bytes": len(data),
                            "mode": mode,
                            "elapsed_ms": max(0, int((time.monotonic() - started) * 1000)),
                        }, data
            return {
                "status": "failed",
                "seconds": duration,
                "reason": "ضبط کلیپ موقت ناموفق بود یا حجم فایل از ۱۲ مگابایت بیشتر شد.",
            }, None
    except subprocess.TimeoutExpired:
        return {
            "status": "timeout",
            "seconds": duration,
            "elapsed_ms": max(0, int((time.monotonic() - started) * 1000)),
            "reason": "زمان ضبط کلیپ به پایان رسید (timeout).",
        }, None
    except (OSError, ValueError, TypeError):
        return {
            "status": "failed",
            "seconds": duration,
            "reason": "اجرای ffmpeg برای ضبط کلیپ ناموفق بود.",
        }, None


def format_clip_caption(channel: dict, result: dict, total_matches: int = 1) -> str:
    """Format a safe Persian plain-text caption/message for /clip (never embeds URLs)."""
    status = result.get("status", "failed")
    if status == "unavailable":
        return (
            "⚠️ ابزار ffmpeg روی این سیستم نصب نیست.\n"
            "برای فعال شدن دستور /clip یکی از دستورهای زیر را اجرا کنید:\n"
            "• ویندوز: winget install Gyan.FFmpeg\n"
            "• مک: brew install ffmpeg\n"
            "• اوبونتو/دبیان: sudo apt install ffmpeg"
        )
    chno = f"#{channel['chno']} · " if channel.get("chno") else ""
    name = channel.get("name", "نامشخص")
    if status == "ok":
        size_mb = result.get("bytes", 0) / (1024 * 1024)
        mode_lbl = "کپی مستقیم" if result.get("mode") == "copy" else "تبدیل سریع H.264"
        lines = [
            f"🎬 کلیپ تست زنده: {chno}{name}",
            f"مدت: {result.get('seconds', _DEFAULT_CLIP_SECONDS)} ثانیه · حجم: {size_mb:.2f} MB · حالت: {mode_lbl}",
            "فایل موقت بلافاصله پس از ارسال حذف شد.",
        ]
        if total_matches > 1:
            lines.append(f"(از بین {total_matches} نتیجهٔ مشابه؛ برای دقت بیشتر #شماره بدهید)")
        return "\n".join(lines)
    icon = "⏱️" if status == "timeout" else "❌"
    reason = result.get("reason", "ضبط کلیپ ناموفق بود.")
    return f"{icon} ضبط کلیپ ناموفق بود: {chno}{name}\nجزئیات: {reason}"
