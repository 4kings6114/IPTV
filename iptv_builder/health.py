"""Bounded GET probes: HTTP success alone is not proof of a playable stream."""

import gzip
import io
import re
import socket
import ssl
import time
import xml.etree.ElementTree as ET
import zlib
from concurrent.futures import ThreadPoolExecutor, as_completed
from contextlib import contextmanager
from dataclasses import dataclass, field, replace
from datetime import datetime, timezone
from email.utils import parsedate_to_datetime
from http.client import HTTPException
from threading import BoundedSemaphore, Lock
from urllib.error import HTTPError, URLError
from urllib.parse import urljoin, urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener

from . import budget
from .config import Settings, http_url
from .m3u import Channel

_NON_RETRYABLE_GAI_ERRNOS = frozenset(
    code
    for name in ("EAI_NONAME", "EAI_NODATA")
    if (code := getattr(socket, name, None)) is not None
)
_MANIFEST_CONTENT_TYPES = frozenset(
    {
        "application/vnd.apple.mpegurl",
        "application/x-mpegurl",
        "audio/mpegurl",
        "audio/x-mpegurl",
        "application/dash+xml",
        "application/vnd.ms-sstr+xml",
    }
)
_KNOWN_PROTOCOLS = frozenset(
    {"", "hls", "dash", "smooth", "mpegts", "fmp4", "flv", "ogg", "webm", "audio", "media"}
)
KNOWN_PROTOCOLS = frozenset(_KNOWN_PROTOCOLS - {""})
_BITRATE_SOURCES = frozenset(
    {"", "hls_peak", "hls_average", "hls_master_max", "dash_max", "smooth_max", "ffprobe"}
)
_WEBPAGE_HOSTS = (
    "youtube.com",
    "youtu.be",
    "twitch.tv",
    "dailymotion.com",
    "vimeo.com",
    "facebook.com",
)
_DRM_METHODS = frozenset({"SAMPLE-AES", "SAMPLE-AES-CTR", "SAMPLE-AES-CENC"})
_DRM_KEYFORMAT = re.compile(
    r"streamingkeydelivery|widevine|edef8ba9-79d6-4ace-a3c8-27dcd51d21ed"
    r"|playready|9a04f079-9840-4286-ab92-e65be0885f95"
    r"|clearkey|e2719d58-a985-b3c9-781a-b030af78d30e",
    re.I,
)
_HLS_ATTR = re.compile(r'([A-Z0-9-]+)=("(?:[^"\\]|\\.)*"|[^,]*)', re.I)
_CONTENT_RANGE = re.compile(r"^bytes\s+(\d{1,15})-(\d{1,15})/(\d{1,15}|\*)$", re.I)
_ICY_HEADERS = frozenset({"icy-name", "icy-br", "icy-metaint", "icy-genre"})
_MP3_BITRATES_V1 = (0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0)
_MP3_BITRATES_V2 = (0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0)
_MP3_RATES = {
    3: (44100, 48000, 32000),  # MPEG 1
    2: (22050, 24000, 16000),  # MPEG 2
    0: (11025, 12000, 8000),  # MPEG 2.5
}


@dataclass(frozen=True)
class MediaVariant:
    url: str
    resolution: int = 0
    bitrate: int = 0
    bitrate_source: str = ""


@dataclass(frozen=True)
class ProbeResult:
    status: str
    reason: str
    resolution: int = 0
    cached: bool = False
    checked_at: str = ""
    bitrate: int = 0
    bitrate_source: str = ""
    variants: tuple[MediaVariant, ...] = ()
    protocol: str = ""
    drm: bool = False
    vod: bool = False
    segment_url: str = field(default="", repr=False, compare=False)
    segment_origin: str = field(default="", repr=False, compare=False)

    @property
    def healthy(self) -> bool:
        return self.status == "healthy"


@dataclass(frozen=True)
class _Fetched:
    data: bytes
    content_type: str
    final_url: str
    truncated: bool
    compressed: bool = False
    icy: bool = False


class ProbeFailure(Exception):
    def __init__(self, status: str, reason: str, retryable: bool = False, retry_after: float = 0):
        super().__init__(reason)
        self.result = ProbeResult(status, reason)
        self.retryable = retryable
        self.retry_after = retry_after


class HostLimiter:
    """Limit in-flight requests, including HLS children and redirect targets."""

    def __init__(self, settings: Settings):
        self.options = settings.host_limit
        self.lock = Lock()
        self.hosts = {}

    def _state(self, url: str):
        parsed = urlsplit(url)
        host = (
            (parsed.hostname or "").casefold(),
            parsed.port or (443 if parsed.scheme == "https" else 80),
        )
        with self.lock:
            return self.hosts.setdefault(host, [BoundedSemaphore(self.options.concurrent), 0.0])

    @contextmanager
    def request(self, url: str):
        state = self._state(url)
        with state[0]:
            # Re-evaluate after sleep: another request may have received 429.
            while True:
                with self.lock:
                    wait = state[1] - time.monotonic()
                    if wait <= 0:
                        state[1] = time.monotonic() + self.options.interval
                        break
                budget.pause(wait)
            yield

    def defer(self, url: str, seconds: float) -> None:
        state = self._state(url)
        with self.lock:
            state[1] = max(state[1], time.monotonic() + min(seconds, self.options.max_retry_after))


def retry_after(value: str, maximum: float) -> float:
    try:
        seconds = float(value)
    except (ValueError, TypeError):
        try:
            seconds = (parsedate_to_datetime(value) - datetime.now(timezone.utc)).total_seconds()
        except (ValueError, TypeError, OverflowError):
            return 0
    return min(maximum, max(0, seconds))


class _NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def urlopen(request, timeout):
    # Follow redirects ourselves so their destination shares the host limiter.
    return build_opener(_NoRedirect()).open(request, timeout=timeout)


def _header(headers, name: str) -> str:
    if not headers:
        return ""
    value = headers.get(name)
    if value is not None:
        return str(value)
    target = name.lower()
    for key, item in headers.items():
        if key.lower() == target:
            return str(item)
    return ""


def _has_icy_headers(headers) -> bool:
    return bool(headers) and any(key.lower() in _ICY_HEADERS for key in headers.keys())


def _response_status(response) -> int:
    status = getattr(response, "status", None)
    if isinstance(status, int):
        return status
    getter = getattr(response, "getcode", None)
    if callable(getter):
        code = getter()
        if isinstance(code, int):
            return code
    return 200


def _is_truncated(raw_len: int, limit: int, status: int, content_range: str) -> bool:
    if raw_len > limit:
        return True
    if status == 206:
        match = _CONTENT_RANGE.match(content_range.strip())
        if not match:
            return raw_len >= limit
        end, total = int(match[2]), match[3]
        return total == "*" or end + 1 < int(total)
    return False


def _open_read(
    url: str, headers: dict, settings: Settings, limiter: HostLimiter, limit: int
) -> _Fetched:
    visited = set()
    for _ in range(6):
        if not http_url(url) or url in visited:
            raise ProbeFailure("invalid", "Invalid or cyclic HTTP redirect")
        visited.add(url)
        try:
            request = Request(url, headers=headers, method="GET")
            with limiter.request(url):
                with urlopen(request, timeout=budget.timeout(settings.timeout)) as response:
                    raw = budget.read_response(response, limit + 1)
                    resp_headers = response.headers
                    content_type = _header(resp_headers, "Content-Type")
                    content_range = _header(resp_headers, "Content-Range")
                    encoding = (
                        _header(resp_headers, "Content-Encoding").split(",", 1)[0].strip().lower()
                    )
                    status = _response_status(response)
                    final_url = response.geturl()
                    icy = _has_icy_headers(resp_headers)
            truncated = _is_truncated(len(raw), limit, status, content_range)
            compressed = encoding in {"gzip", "x-gzip"}
            data = raw[:limit]
            if compressed and not truncated and data:
                try:
                    with gzip.GzipFile(fileobj=io.BytesIO(data)) as stream:
                        expanded = stream.read(limit + 1)
                except (OSError, EOFError, zlib.error) as error:
                    raise ProbeFailure("invalid", "Malformed gzip stream response") from error
                if len(expanded) > limit:
                    data = expanded[:limit]
                    truncated = True
                else:
                    data = expanded
            return _Fetched(data, content_type, final_url, truncated, compressed, icy)
        except HTTPError as error:
            if error.code not in {301, 302, 303, 307, 308}:
                raise
            location = _header(error.headers, "Location")
            error.close()
            if not location:
                raise ProbeFailure("invalid", "HTTP redirect has no destination") from error
            destination = urljoin(url, location)
            if (urlsplit(url).scheme, urlsplit(url).netloc.casefold()) != (
                urlsplit(destination).scheme,
                urlsplit(destination).netloc.casefold(),
            ):
                headers = {
                    key: value
                    for key, value in headers.items()
                    if key.casefold() not in {"authorization", "cookie", "proxy-authorization"}
                }
            url = destination
    raise ProbeFailure("invalid", "Too many HTTP redirects")


def _fetch(
    url: str,
    headers: dict,
    settings: Settings,
    limiter: HostLimiter | None = None,
    *,
    limit: int | None = None,
    allow_range: bool = True,
    accept_gzip: bool = False,
) -> _Fetched:
    if not http_url(url):
        raise ProbeFailure("invalid", "Non-HTTP stream URL")
    limiter = limiter or HostLimiter(settings)
    max_bytes = settings.probe_bytes if limit is None else limit
    request_headers = {
        "user-agent": "Mozilla/5.0 (compatible; playlist-bot/6.0)",
        "accept": "*/*",
        **headers,
    }
    if accept_gzip and not any(key.lower() == "accept-encoding" for key in request_headers):
        request_headers["accept-encoding"] = "gzip"
    modes = (True, False) if allow_range else (False,)
    for use_range in modes:
        if use_range:
            request_headers["range"] = f"bytes=0-{max_bytes - 1}"
        else:
            request_headers.pop("range", None)
        try:
            return _open_read(url, request_headers, settings, limiter, max_bytes)
        except HTTPError as error:
            code = error.code
            delay = retry_after(
                _header(error.headers, "Retry-After"), settings.host_limit.max_retry_after
            )
            error.close()
            if code in {400, 416} and use_range:
                continue
            if code in {429, 503}:
                limiter.defer(error.url, delay)
            status = "restricted" if code in {401, 403, 451} else "http_error"
            retryable = code in {408, 429} or code >= 500
            raise ProbeFailure(status, f"HTTP {code}", retryable, delay) from error
        except TimeoutError as error:
            raise ProbeFailure("timeout", "Request timed out", True) from error
        except URLError as error:
            reason = error.reason
            if isinstance(reason, (socket.timeout, TimeoutError)):
                raise ProbeFailure("timeout", "Request timed out", True) from error
            retryable = not (
                isinstance(reason, ssl.SSLCertVerificationError)
                or (
                    isinstance(reason, socket.gaierror)
                    and reason.errno in _NON_RETRYABLE_GAI_ERRNOS
                )
            )
            raise ProbeFailure("network_error", "Connection or DNS/TLS failure", retryable) from error
        except (OSError, HTTPException) as error:
            raise ProbeFailure("network_error", "Connection interrupted", True) from error
        except ValueError as error:
            raise ProbeFailure("invalid", "Invalid stream URL or request headers") from error
    raise ProbeFailure("http_error", "HTTP 416")


def _manifest_limit(settings: Settings) -> int:
    return max(settings.probe_bytes, settings.manifest_bytes) if settings.manifest_bytes else settings.probe_bytes


def _looks_like_manifest(fetched: _Fetched, url: str) -> bool:
    stripped = fetched.data.lstrip(b"\xef\xbb\xbf \r\n\t")
    if (
        stripped.startswith(b"#EXTM3U")
        or b"<MPD" in stripped[:500]
        or b"<SmoothStreamingMedia" in stripped[:500]
    ):
        return True
    ctype = fetched.content_type.lower().split(";", 1)[0].strip()
    if ctype in _MANIFEST_CONTENT_TYPES:
        return True
    if fetched.compressed:
        path = urlsplit(fetched.final_url or url).path.lower()
        return (
            path.endswith((".m3u8", ".m3u", ".mpd", "/manifest"))
            or ".ism/manifest" in path
            or ".isml/manifest" in path
        )
    return False


def _is_adts_aac(data: bytes) -> bool:
    if len(data) < 7 or data[0] != 0xFF or (data[1] & 0xF6) != 0xF0:
        return False
    frame_len = ((data[3] & 0x03) << 11) | (data[4] << 3) | ((data[5] & 0xE0) >> 5)
    if frame_len < 7:
        return False
    if frame_len + 2 <= len(data):
        return data[frame_len] == 0xFF and (data[frame_len + 1] & 0xF6) == 0xF0
    return len(data) >= 188


def _is_mp3_frame(data: bytes) -> bool:
    if len(data) < 4 or data[0] != 0xFF or (data[1] & 0xE0) != 0xE0:
        return False
    version = (data[1] >> 3) & 0x03
    layer = (data[1] >> 1) & 0x03
    bitrate_idx = (data[2] >> 4) & 0x0F
    rate_idx = (data[2] >> 2) & 0x03
    padding = (data[2] >> 1) & 0x01
    if version not in _MP3_RATES or layer != 1 or bitrate_idx in {0, 15} or rate_idx == 3:
        return False
    kbps = (_MP3_BITRATES_V1 if version == 3 else _MP3_BITRATES_V2)[bitrate_idx]
    rate = _MP3_RATES[version][rate_idx]
    scale = 144000 if version == 3 else 72000
    frame_len = (scale * kbps) // rate + padding
    if frame_len < 24:
        return False
    if frame_len + 2 <= len(data):
        return data[frame_len] == 0xFF and (data[frame_len + 1] & 0xE0) == 0xE0
    return len(data) >= 188


def _binary_protocol(data: bytes, content_type: str, segment: bool = False, icy: bool = False) -> str:
    lower = data.lstrip(b"\xef\xbb\xbf \r\n\t").lower()
    if (
        not data
        or lower.startswith((b"<!doctype", b"<html", b"{", b"["))
        or b"<html" in lower[:100]
    ):
        return ""
    if data[:1] == b"G" and len(data) >= 188:
        return "mpegts"
    if data.startswith(b"ID3"):
        return "audio"
    if data[4:8] in {b"ftyp", b"styp", b"moof", b"sidx"}:
        return "fmp4"
    if data.startswith(b"FLV\x01"):
        return "flv"
    if data.startswith(b"OggS"):
        return "ogg"
    if data.startswith(b"\x1a\x45\xdf\xa3"):
        return "webm"
    if _is_adts_aac(data) or _is_mp3_frame(data):
        return "audio"
    ctype = content_type.lower().split(";", 1)[0].strip()
    if ctype.startswith("video/"):
        return "media"
    if ctype.startswith("audio/"):
        return "audio"
    if icy and ctype != "text/html":
        return "audio"
    if ctype in {"application/octet-stream", "binary/octet-stream"}:
        # Encrypted HLS fragments have no recognizable plaintext magic.
        return "media" if segment or len(data) >= 188 else ""
    return ""


def _invalid_reason(data: bytes, content_type: str, url: str) -> str:
    if not data:
        return "Empty stream response"
    lower = data.lstrip(b"\xef\xbb\xbf \r\n\t").lower()
    ctype = content_type.lower().split(";", 1)[0].strip()
    if lower.startswith((b"<!doctype", b"<html")) or b"<html" in lower[:100] or ctype == "text/html":
        host = (urlsplit(url).hostname or "").casefold()
        if any(host == domain or host.endswith("." + domain) for domain in _WEBPAGE_HOSTS):
            return "Webpage URL, not a direct stream"
        return "HTML response instead of stream"
    if lower.startswith((b"{", b"[")) or ctype in {"application/json", "text/json"}:
        return "JSON response instead of stream"
    return "Unrecognized stream response"


def _bounded_int(value: str | None, maximum: int) -> int:
    if not value:
        return 0
    text = value.strip()
    if not re.fullmatch(r"\d{1,10}", text):
        return 0
    number = int(text)
    return number if 0 < number <= maximum else 0


def _hls_attrs(body: str) -> dict[str, str]:
    parsed = {}
    for match in _HLS_ATTR.finditer(body):
        raw = match[2].strip()
        if len(raw) >= 2 and raw[0] == '"' and raw[-1] == '"':
            raw = raw[1:-1]
        parsed[match[1].upper()] = raw
    return parsed


def _hls_key_is_drm(line: str, base_url: str) -> bool:
    attrs = _hls_attrs(line.split(":", 1)[1])
    method = attrs.get("METHOD", "").upper()
    if method in {"", "NONE"}:
        return False
    uri = attrs.get("URI", "").strip()
    if uri:
        scheme = urlsplit(uri).scheme.lower()
        if scheme and scheme not in {"http", "https", "skd", "data"}:
            raise ProbeFailure("invalid", "Non-HTTP HLS key URL")
        if not scheme and not http_url(urljoin(base_url, uri)):
            raise ProbeFailure("invalid", "Non-HTTP HLS key URL")
    return (
        method in _DRM_METHODS
        or bool(_DRM_KEYFORMAT.search(attrs.get("KEYFORMAT", "")))
        or uri.lower().startswith("skd://")
    )


def _local_tag(element: ET.Element) -> str:
    return element.tag.rsplit("}", 1)[-1]


def _parse_safe_xml(data: bytes, label: str) -> ET.Element:
    try:
        text = data.decode("utf-8-sig")
    except UnicodeError as error:
        raise ProbeFailure("invalid", f"Malformed {label} manifest") from error
    compact = "".join(text.upper().split())
    if "<!DOCTYPE" in compact or "<!ENTITY" in compact:
        raise ProbeFailure("invalid", f"DTD/entity declarations are not allowed in {label} manifest")
    try:
        return ET.fromstring(data)
    except ET.ParseError as error:
        raise ProbeFailure("invalid", f"Malformed {label} manifest") from error


def _inspect_dash(data: bytes) -> ProbeResult:
    root = _parse_safe_xml(data, "DASH")
    if _local_tag(root) != "MPD":
        raise ProbeFailure("invalid", "DASH manifest has no playable representations")
    has_period = False
    heights: list[int] = []
    bandwidths: list[int] = []
    all_bandwidths = True
    rep_count = 0
    drm = False
    for element in root.iter():
        tag = _local_tag(element)
        if tag == "Period":
            has_period = True
        elif tag == "ContentProtection":
            drm = True
        elif tag == "AdaptationSet":
            parent_type = (element.get("contentType") or element.get("mimeType") or "").lower()
            is_audio = parent_type.startswith("audio")
            parent_height = 0 if is_audio else _bounded_int(element.get("height"), 16384)
            for child in element:
                if _local_tag(child) != "Representation":
                    continue
                rep_count += 1
                child_type = (child.get("mimeType") or parent_type).lower()
                if not child_type.startswith("audio"):
                    h = _bounded_int(child.get("height"), 16384) or parent_height
                    if h:
                        heights.append(h)
                bw = _bounded_int(child.get("bandwidth"), 1000000000)
                if bw:
                    bandwidths.append(bw)
                else:
                    all_bandwidths = False
    if not rep_count:
        for element in root.iter():
            if _local_tag(element) == "Representation":
                rep_count += 1
                h = _bounded_int(element.get("height"), 16384)
                if h:
                    heights.append(h)
                bw = _bounded_int(element.get("bandwidth"), 1000000000)
                if bw:
                    bandwidths.append(bw)
                else:
                    all_bandwidths = False
    if not has_period or not rep_count:
        raise ProbeFailure("invalid", "DASH manifest has no playable representations")
    vod = (root.get("type") or "").strip().casefold() == "static"
    bitrate = max(bandwidths) if bandwidths and all_bandwidths else 0
    return ProbeResult(
        "healthy",
        "Valid DASH manifest (segments not sampled)",
        max(heights, default=0),
        bitrate=bitrate,
        bitrate_source="dash_max" if bitrate else "",
        protocol="dash",
        drm=drm,
        vod=vod,
    )


def _inspect_smooth(data: bytes) -> ProbeResult:
    root = _parse_safe_xml(data, "Smooth Streaming")
    if _local_tag(root) != "SmoothStreamingMedia":
        raise ProbeFailure("invalid", "Smooth Streaming manifest has no playable qualities")
    heights: list[int] = []
    bitrates: list[int] = []
    all_bitrates = True
    qualities = 0
    drm = any(_local_tag(el) == "Protection" for el in root.iter())
    for stream in root.iter():
        if _local_tag(stream) != "StreamIndex":
            continue
        is_audio = (stream.get("Type") or "").strip().casefold() == "audio"
        for child in stream:
            if _local_tag(child) != "QualityLevel":
                continue
            qualities += 1
            if not is_audio:
                h = _bounded_int(child.get("MaxHeight") or child.get("Height"), 16384)
                if h:
                    heights.append(h)
            bw = _bounded_int(child.get("Bitrate"), 1000000000)
            if bw:
                bitrates.append(bw)
            else:
                all_bitrates = False
    if not qualities:
        raise ProbeFailure("invalid", "Smooth Streaming manifest has no playable qualities")
    vod = (root.get("IsLive") or "").strip().casefold() == "false"
    bitrate = max(bitrates) if bitrates and all_bitrates else 0
    return ProbeResult(
        "healthy",
        "Valid Smooth Streaming manifest (segments not sampled)",
        max(heights, default=0),
        bitrate=bitrate,
        bitrate_source="smooth_max" if bitrate else "",
        protocol="smooth",
        drm=drm,
        vod=vod,
    )


def child_request_headers(headers: dict, parent: str, child: str) -> dict:
    if (urlsplit(parent).scheme, urlsplit(parent).netloc.casefold()) == (
        urlsplit(child).scheme,
        urlsplit(child).netloc.casefold(),
    ):
        return headers
    return {
        key: value
        for key, value in headers.items()
        if key.casefold() not in {"authorization", "cookie", "proxy-authorization"}
    }


def _inspect(
    url: str,
    headers: dict,
    settings: Settings,
    seen: frozenset[str] = frozenset(),
    segment: bool = False,
    limiter: HostLimiter | None = None,
) -> ProbeResult:
    if url in seen or len(seen) >= 4:
        raise ProbeFailure("invalid", "Cyclic or excessively nested HLS playlist")
    fetched = _fetch(url, headers, settings, limiter)
    limit_name = "probe_bytes"
    if not segment and fetched.truncated:
        m_limit = _manifest_limit(settings)
        if m_limit > settings.probe_bytes and _looks_like_manifest(fetched, url):
            limit_name = "manifest_bytes"
            fetched = _fetch(
                url,
                headers,
                settings,
                limiter,
                limit=m_limit,
                allow_range=False,
                accept_gzip=True,
            )
    data, content_type, final_url, truncated = (
        fetched.data,
        fetched.content_type,
        fetched.final_url,
        fetched.truncated,
    )
    headers = child_request_headers(headers, url, final_url)
    stripped = data.lstrip(b"\xef\xbb\xbf \r\n\t")
    if not segment and stripped.startswith(b"#EXTM3U"):
        if truncated:
            raise ProbeFailure("invalid", f"HLS manifest exceeds {limit_name}")
        lines = [
            line.strip()
            for line in stripped.decode("utf-8", "replace").splitlines()
            if line.strip()
        ]
        variants = []
        height, bandwidth, bandwidth_source = 0, 0, ""
        awaiting_variant = False
        master_drm = False
        for line in lines:
            if line.startswith("#EXT-X-SESSION-KEY:"):
                master_drm = master_drm or _hls_key_is_drm(line, final_url)
            elif line.startswith("#EXT-X-STREAM-INF:"):
                awaiting_variant = True
                match = re.search(
                    r"(?:^|,)RESOLUTION=\d{1,6}x(\d{1,5})(?:,|$)", line.split(":", 1)[1], re.I
                )
                height = int(match[1]) if match and int(match[1]) <= 16384 else 0
                peak = re.search(r"(?:^|,)BANDWIDTH=(\d{1,10})(?:,|$)", line.split(":", 1)[1], re.I)
                average = re.search(
                    r"(?:^|,)AVERAGE-BANDWIDTH=(\d{1,10})(?:,|$)", line.split(":", 1)[1], re.I
                )
                bandwidth = int((peak or average)[1]) if peak or average else 0
                bandwidth = bandwidth if 0 < bandwidth <= 1000000000 else 0
                bandwidth_source = ("hls_peak" if peak else "hls_average") if bandwidth else ""
            elif not line.startswith("#") and awaiting_variant:
                variants.append(
                    MediaVariant(urljoin(final_url, line), height, bandwidth, bandwidth_source)
                )
                awaiting_variant = False
        if variants:
            last_error, verified, child_results = None, [], []
            ordered = sorted(
                variants, key=lambda item: (item.resolution, item.bitrate, item.url), reverse=True
            )
            # Highest, middle and lowest: bounded real child GETs, not merely
            # advertised URLs. A profile can only export a verified child.
            choices = list(dict.fromkeys([ordered[0], ordered[len(ordered) // 2], ordered[-1]]))
            chosen_height = 0
            for variant in choices:
                child_headers = child_request_headers(headers, final_url, variant.url)
                try:
                    result = _inspect(
                        variant.url, child_headers, settings, seen | {url}, limiter=limiter
                    )
                    child_results.append(result)
                    chosen_height = chosen_height or result.resolution or variant.resolution
                    if result.variants:
                        verified.extend(result.variants)
                    else:
                        verified.append(variant)
                except ProbeFailure as error:
                    last_error = error
            if verified:
                known = all(item.bitrate for item in variants)
                sample_child = next((item for item in child_results if item.segment_url), None)
                return ProbeResult(
                    "healthy",
                    "Valid HLS master and sampled media playlists",
                    chosen_height,
                    bitrate=max(item.bitrate for item in variants) if known else 0,
                    bitrate_source="hls_master_max" if known else "",
                    variants=tuple(verified[:9]),
                    protocol="hls",
                    drm=master_drm or any(item.drm for item in child_results),
                    vod=all(item.vod for item in child_results),
                    segment_url=sample_child.segment_url if sample_child else "",
                    segment_origin=sample_child.segment_origin if sample_child else "",
                )
            if last_error:
                raise last_error
        media_drm = master_drm
        vod = False
        has_extinf = False
        part_segments = []
        for line in lines:
            if line.startswith("#EXT-X-KEY:"):
                media_drm = media_drm or _hls_key_is_drm(line, final_url)
            elif line == "#EXT-X-ENDLIST" or line.upper().startswith("#EXT-X-PLAYLIST-TYPE:VOD"):
                vod = True
            elif line.startswith("#EXTINF:"):
                has_extinf = True
            elif line.startswith("#EXT-X-PART:"):
                uri = _hls_attrs(line.split(":", 1)[1]).get("URI", "").strip()
                if uri:
                    part_segments.append(urljoin(final_url, uri))
            elif line.startswith("#EXT-X-MAP:"):
                uri = _hls_attrs(line.split(":", 1)[1]).get("URI", "").strip()
                if uri and not http_url(urljoin(final_url, uri)):
                    raise ProbeFailure("invalid", "Non-HTTP HLS init segment URL")
        segments = [urljoin(final_url, line) for line in lines if not line.startswith("#")]
        playable_segments = segments if has_extinf and segments else part_segments
        if not playable_segments:
            raise ProbeFailure("invalid", "HLS playlist has no playable variants or segments")
        if any(not http_url(child) for child in (*segments, *part_segments)):
            raise ProbeFailure("invalid", "Non-HTTP HLS segment URL")
        if settings.check_segments:
            _inspect(
                playable_segments[0],
                child_request_headers(headers, final_url, playable_segments[0]),
                settings,
                seen | {url},
                segment=True,
                limiter=limiter,
            )
            return ProbeResult(
                "healthy",
                "Valid HLS playlist and sampled segment",
                protocol="hls",
                drm=media_drm,
                vod=vod,
            )
        return ProbeResult(
            "healthy",
            "Valid HLS media playlist (segments not sampled)",
            protocol="hls",
            drm=media_drm,
            vod=vod,
            segment_url=playable_segments[-1],
            segment_origin=final_url,
        )
    if not segment and (b"<MPD" in stripped[:500] or "dash+xml" in content_type.lower()):
        # DASH validation remains structural; no DRM/decoder claim.
        if truncated:
            raise ProbeFailure("invalid", f"DASH manifest exceeds {limit_name}")
        return _inspect_dash(data)
    if not segment and (
        b"<SmoothStreamingMedia" in stripped[:500] or "vnd.ms-sstr+xml" in content_type.lower()
    ):
        if truncated:
            raise ProbeFailure("invalid", f"Smooth Streaming manifest exceeds {limit_name}")
        return _inspect_smooth(data)
    if not segment and fetched.compressed and truncated and _looks_like_manifest(fetched, url):
        raise ProbeFailure("invalid", f"Manifest exceeds {limit_name}")
    protocol = _binary_protocol(data, content_type, segment, fetched.icy)
    if protocol:
        return ProbeResult("healthy", "Non-empty media response", protocol=protocol)
    raise ProbeFailure("invalid", _invalid_reason(data, content_type, final_url))


def probe(channel: Channel, settings: Settings, limiter: HostLimiter | None = None) -> ProbeResult:
    if not settings.check_links:
        return ProbeResult("unchecked", "Link checking disabled")
    limiter = limiter or HostLimiter(settings)
    for attempt in range(settings.link_attempts):
        try:
            return _inspect(channel.request_url, channel.headers, settings, limiter=limiter)
        except ProbeFailure as error:
            if not error.retryable or attempt + 1 == settings.link_attempts:
                return error.result
            budget.pause(max(error.retry_after, settings.retry_delay * (2**attempt)))
    raise AssertionError("link_attempts must be positive")


def _cached_result(old: dict, settings: Settings, now: datetime) -> ProbeResult | None:
    options = settings.health_cache
    if not options.hours or not isinstance(old, dict) or old.get("status") != "healthy":
        return None
    try:
        successes = old.get("consecutive_successes", 0)
        if type(successes) is not int or successes < 0:
            return None
        hours = min(
            options.max_hours, options.hours * 2 ** min(8, successes // options.successes_per_step)
        )
        age = (now - datetime.fromisoformat(old["checked_at"])).total_seconds()
        resolution = old.get("resolution", 0)
        if type(resolution) is not int or resolution < 0 or not isinstance(old.get("reason"), str):
            return None
        if 0 <= age < hours * 3600:
            variants = []
            for item in (
                old.get("variants", [])[:9] if isinstance(old.get("variants"), list) else []
            ):
                if (
                    isinstance(item, dict)
                    and set(item) == {"url", "resolution", "bitrate", "bitrate_source"}
                    and http_url(item.get("url", ""))
                    and all(
                        type(item.get(key)) is int and 0 <= item[key] <= 1000000000
                        for key in ("resolution", "bitrate")
                    )
                    and item["bitrate_source"] in {"", "hls_peak", "hls_average"}
                ):
                    variants.append(MediaVariant(**item))
            bitrate = old.get("bitrate", 0)
            source = old.get("bitrate_source", "")
            protocol = old.get("protocol", "")
            drm = old.get("drm", False)
            vod = old.get("vod", False)
            if (
                type(bitrate) is not int
                or not 0 <= bitrate <= 1000000000
                or source not in _BITRATE_SOURCES
                or not isinstance(protocol, str)
                or protocol not in _KNOWN_PROTOCOLS
                or type(drm) is not bool
                or type(vod) is not bool
            ):
                return None
            return ProbeResult(
                "healthy",
                old["reason"],
                resolution,
                True,
                old["checked_at"],
                bitrate,
                source,
                tuple(variants),
                protocol,
                drm,
                vod,
            )
    except (KeyError, TypeError, ValueError, OverflowError):
        pass
    return None


_BACKOFF_PERMANENT_STATUSES = frozenset({"invalid", "network_error"})
_BACKOFF_HTTP_REASONS = frozenset({"HTTP 404", "HTTP 410"})


def _cached_dead_result(old: dict, settings: Settings, now: datetime) -> ProbeResult | None:
    """Negative-cache backoff for repeatedly failing permanent or geo-restricted links."""
    options = settings.health_cache
    if not isinstance(old, dict):
        return None
    status = old.get("status")
    reason = old.get("reason")
    if not isinstance(status, str) or not isinstance(reason, str):
        return None
    is_restricted = status == "restricted" and options.restricted_hours > 0
    is_dead = options.dead_hours > 0 and (
        status in _BACKOFF_PERMANENT_STATUSES
        or (status == "http_error" and reason in _BACKOFF_HTTP_REASONS)
    )
    if not (is_dead or is_restricted):
        return None
    try:
        failures = old.get("consecutive_failures", 0)
        if type(failures) is not int or failures < options.dead_after_failures:
            return None
        steps = min(4, (failures - options.dead_after_failures) // options.dead_after_failures)
        if is_restricted:
            cap = min(options.dead_max_hours, options.restricted_hours * 2)
            hours = min(cap, options.restricted_hours * (2**steps))
        else:
            hours = min(options.dead_max_hours, options.dead_hours * (2**steps))
        age = (now - datetime.fromisoformat(old["checked_at"])).total_seconds()
        if 0 <= age < hours * 3600:
            return ProbeResult(status, reason, cached=True, checked_at=old["checked_at"])
    except (KeyError, TypeError, ValueError, OverflowError):
        pass
    return None


_FAST_RETRY_FAILURE_THRESHOLD = 3


def _is_repeat_failure(prior: dict, settings: Settings) -> bool:
    """Use a single probe attempt for links already failing repeatedly in cache.

    Never skips probing (so recoveries still succeed on attempt 1) and stays off
    when caching is disabled (e.g. --force-check, full audit, diagnostics).
    """
    cache_enabled = settings.health_cache.hours > 0 or settings.health_cache.dead_hours > 0
    if not cache_enabled or settings.link_attempts <= 1 or not isinstance(prior, dict):
        return False
    status = prior.get("status")
    failures = prior.get("consecutive_failures", 0)
    return (
        isinstance(status, str)
        and status not in {"", "healthy", "unchecked"}
        and type(failures) is int
        and failures >= _FAST_RETRY_FAILURE_THRESHOLD
    )


def check_candidates(
    channels: list[Channel], settings: Settings, previous: dict | None = None
) -> dict[str, ProbeResult]:
    unique = {channel.probe_key: channel for channel in channels}
    if not settings.check_links:
        return {key: ProbeResult("unchecked", "Link checking disabled") for key in unique}
    now = datetime.now(timezone.utc)
    results, pending_channels = {}, {}
    fast_keys: set[str] = set()
    cached_ok = 0
    cached_dead = 0
    for key, channel in unique.items():
        prior = (previous or {}).get(key, {})
        cached = _cached_result(prior, settings, now)
        if cached:
            results[key] = cached
            cached_ok += 1
        else:
            dead_cached = _cached_dead_result(prior, settings, now)
            if dead_cached:
                results[key] = dead_cached
                cached_dead += 1
            else:
                pending_channels[key] = channel
                if _is_repeat_failure(prior, settings):
                    fast_keys.add(key)
    backoff_note = f", {cached_dead} dead backoff" if cached_dead else ""
    fast_note = f", {len(fast_keys)} single-attempt rechecks" if fast_keys else ""
    print(
        f"Checking {len(pending_channels)} distinct requests; {cached_ok} cached successes"
        f"{backoff_note}{fast_note} ({settings.max_workers} workers)..."
    )
    limiter = HostLimiter(settings)
    # Schedule largest hosts first in round-robin so high-count origins start at t=0
    # and overlap with small hosts instead of stalling workers in a long tail.
    hosts: dict[str, list[tuple[str, Channel]]] = {}
    for key, channel in pending_channels.items():
        hosts.setdefault(urlsplit(channel.request_url).netloc.casefold(), []).append((key, channel))
    sorted_hosts = dict(sorted(hosts.items(), key=lambda item: len(item[1]), reverse=True))
    ordered = []
    while sorted_hosts:
        for host in list(sorted_hosts):
            ordered.append(sorted_hosts[host].pop())
            if not sorted_hosts[host]:
                del sorted_hosts[host]
    fast_settings = replace(settings, link_attempts=1) if fast_keys else settings
    with ThreadPoolExecutor(max_workers=settings.max_workers) as pool:
        pending = {
            pool.submit(
                probe, channel, fast_settings if key in fast_keys else settings, limiter
            ): key
            for key, channel in ordered
        }
        healthy = 0
        for checked, future in enumerate(as_completed(pending), start=1):
            result = future.result()
            results[pending[future]] = replace(
                result, checked_at=datetime.now(timezone.utc).isoformat()
            )
            healthy += int(result.healthy)
            if checked % 100 == 0 or checked == len(pending):
                print(
                    f"  {checked}/{len(pending)} checked | healthy: {healthy} | unavailable: {checked - healthy}",
                    flush=True,
                )
    return results


_SEGMENT_FRESH_SECONDS = 15.0


def _extract_hls_latest_segment(data: bytes, final_url: str) -> str:
    stripped = data.lstrip(b"\xef\xbb\xbf \r\n\t")
    if not stripped.startswith(b"#EXTM3U"):
        return ""
    lines = [
        line.strip()
        for line in stripped.decode("utf-8", "replace").splitlines()
        if line.strip()
    ]
    has_extinf = any(line.startswith("#EXTINF:") for line in lines)
    part_segments = []
    for line in lines:
        if line.startswith("#EXT-X-PART:"):
            uri = _hls_attrs(line.split(":", 1)[1]).get("URI", "").strip()
            if uri:
                part_segments.append(urljoin(final_url, uri))
    segments = [urljoin(final_url, line) for line in lines if not line.startswith("#")]
    playable = segments if has_extinf and segments else part_segments
    if not playable:
        return ""
    candidate = playable[-1]
    return candidate if http_url(candidate) else ""


def _probe_segment_bytes(
    url: str, headers: dict, settings: Settings, limiter: HostLimiter
) -> ProbeResult:
    if not http_url(url):
        return ProbeResult("invalid", "Non-HTTP HLS segment URL")
    for attempt in range(settings.link_attempts):
        try:
            fetched = _fetch(
                url, headers, settings, limiter, limit=settings.segment_probe_bytes
            )
            if _binary_protocol(fetched.data, fetched.content_type, segment=True, icy=fetched.icy):
                return ProbeResult("healthy", "Valid HLS segment sample")
            return ProbeResult(
                "invalid", _invalid_reason(fetched.data, fetched.content_type, fetched.final_url)
            )
        except ProbeFailure as error:
            if not error.retryable or attempt + 1 == settings.link_attempts:
                return error.result
            budget.pause(max(error.retry_after, settings.retry_delay * (2**attempt)))
    raise AssertionError("link_attempts must be positive")


def _refresh_segment_url(
    channel: Channel, origin: str, settings: Settings, limiter: HostLimiter
) -> tuple[str, str]:
    origin_headers = child_request_headers(channel.headers, channel.request_url, origin)
    limit = _manifest_limit(settings)
    fetched = _fetch(
        origin,
        origin_headers,
        settings,
        limiter,
        limit=limit,
        allow_range=limit == settings.probe_bytes,
        accept_gzip=True,
    )
    if fetched.truncated:
        raise ProbeFailure("invalid", "Refreshed HLS media playlist exceeded limit")
    latest = _extract_hls_latest_segment(fetched.data, fetched.final_url)
    if not latest:
        raise ProbeFailure("invalid", "Refreshed HLS media playlist has no playable segments")
    return latest, fetched.final_url


def probe_selected_segment(
    channel: Channel,
    result: ProbeResult,
    settings: Settings,
    limiter: HostLimiter | None = None,
    now: datetime | None = None,
) -> ProbeResult:
    """Verify one tiny byte-range of the newest segment for a freshly checked HLS channel.

    Live HLS rolling windows often expire segments within ~20-30s; if the captured
    segment URL is older than _SEGMENT_FRESH_SECONDS (or returns 404/410), refresh
    the media playlist once to fetch the latest live segment before failing.
    """
    if not (result.healthy and not result.cached and result.segment_url) or settings.check_segments:
        return result
    limiter = limiter or HostLimiter(settings)
    now = now or datetime.now(timezone.utc)
    age = float("inf")
    if result.checked_at:
        try:
            age = max(0.0, (now - datetime.fromisoformat(result.checked_at)).total_seconds())
        except ValueError:
            age = float("inf")
    origin = result.segment_origin or channel.request_url
    tried_url = ""
    verdict: ProbeResult | None = None
    if age <= _SEGMENT_FRESH_SECONDS:
        tried_url = result.segment_url
        origin_headers = child_request_headers(channel.headers, channel.request_url, origin)
        seg_headers = child_request_headers(origin_headers, origin, tried_url)
        verdict = _probe_segment_bytes(tried_url, seg_headers, settings, limiter)
        if verdict.healthy:
            return replace(
                result,
                reason="Valid HLS playlist and verified selected segment",
                segment_url="",
                segment_origin="",
            )
    if verdict is None or (verdict.status == "http_error" and verdict.reason in {"HTTP 404", "HTTP 410"}):
        try:
            latest, fresh_origin = _refresh_segment_url(channel, origin, settings, limiter)
        except ProbeFailure as error:
            verdict = verdict or error.result
        else:
            if latest != tried_url:
                origin_headers = child_request_headers(
                    channel.headers, channel.request_url, fresh_origin
                )
                seg_headers = child_request_headers(origin_headers, fresh_origin, latest)
                verdict = _probe_segment_bytes(latest, seg_headers, settings, limiter)
                if verdict.healthy:
                    return replace(
                        result,
                        reason="Valid HLS playlist and verified selected segment",
                        segment_url="",
                        segment_origin="",
                    )
    assert verdict is not None
    return ProbeResult(
        verdict.status,
        f"Segment check failed: {verdict.reason}",
        checked_at=datetime.now(timezone.utc).isoformat(),
    )


def verify_segments(
    selected: list[Channel],
    results: dict[str, ProbeResult],
    settings: Settings,
    verified_keys: set[str] | None = None,
) -> dict[str, ProbeResult]:
    """Verify one small segment slice for each freshly healthy, selected HLS channel."""
    if not (settings.check_links and settings.verify_selected_segments) or settings.check_segments:
        return {}
    already = verified_keys or set()
    pending_channels: dict[str, Channel] = {}
    for channel in selected:
        key = channel.probe_key
        if key in already or key in pending_channels:
            continue
        res = results.get(key)
        if res and res.healthy and not res.cached and res.segment_url:
            pending_channels[key] = channel
    if not pending_channels:
        return {}
    print(
        f"Verifying 1 segment ({settings.segment_probe_bytes} B) for {len(pending_channels)} selected HLS streams..."
    )
    limiter = HostLimiter(settings)
    hosts: dict[str, list[tuple[str, Channel]]] = {}
    for key, channel in pending_channels.items():
        hosts.setdefault(urlsplit(channel.request_url).netloc.casefold(), []).append((key, channel))
    ordered: list[tuple[str, Channel]] = []
    while hosts:
        for host in list(hosts):
            ordered.append(hosts[host].pop())
            if not hosts[host]:
                del hosts[host]
    updated: dict[str, ProbeResult] = {}
    with ThreadPoolExecutor(max_workers=settings.max_workers) as pool:
        futures = {
            pool.submit(probe_selected_segment, ch, results[key], settings, limiter): key
            for key, ch in ordered
        }
        healthy = 0
        for count, future in enumerate(as_completed(futures), start=1):
            key = futures[future]
            res = future.result()
            updated[key] = res
            healthy += int(res.healthy)
            if count % 100 == 0 or count == len(futures):
                print(
                    f"  {count}/{len(futures)} segments verified | healthy: {healthy} | failed: {count - healthy}",
                    flush=True,
                )
    return updated
