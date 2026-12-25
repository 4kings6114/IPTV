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
from urllib.request import Request

from . import budget
from .config import Settings, http_url
from .hls_probe import (
    _DRM_KEYFORMAT as _DRM_KEYFORMAT,
)
from .hls_probe import (
    _DRM_METHODS as _DRM_METHODS,
)
from .hls_probe import (
    _HLS_ATTR as _HLS_ATTR,
)
from .hls_probe import (
    _MP3_BITRATES_V1 as _MP3_BITRATES_V1,
)
from .hls_probe import (
    _MP3_BITRATES_V2 as _MP3_BITRATES_V2,
)
from .hls_probe import (
    _MP3_RATES as _MP3_RATES,
)
from .hls_probe import (
    _WEBPAGE_HOSTS as _WEBPAGE_HOSTS,
)
from .hls_probe import (
    _binary_protocol,
    _extract_hls_latest_segment,
    _hls_attrs,
    _invalid_reason,
    is_webpage_video_url,
)
from .hls_probe import (
    _hls_key_is_drm as _hls_key_is_drm_impl,
)
from .hls_probe import (
    _is_adts_aac as _is_adts_aac,
)
from .hls_probe import (
    _is_mp3_frame as _is_mp3_frame,
)
from .hls_probe import (
    _parse_safe_xml as _parse_safe_xml_impl,
)
from .m3u import Channel
from .manifest_inspect import inspect_dash as _inspect_dash_impl
from .manifest_inspect import inspect_smooth as _inspect_smooth_impl
from .network_safety import (
    NetworkPolicyError,
    network_test_mode,
    open_pooled_url,
    resolve_public_target,
)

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
_CONTENT_RANGE = re.compile(r"^bytes\s+(\d{1,15})-(\d{1,15})/(\d{1,15}|\*)$", re.I)
_HLS_VARIABLE = re.compile(r"\$\{([A-Za-z0-9._-]+)\}")
_ICY_HEADERS = frozenset({"icy-name", "icy-br", "icy-metaint", "icy-genre"})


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
    # Same-origin Referer that was required to reach this result; publishable
    # channels must carry it or the stream rejects players without the header.
    referer: str = field(default="", repr=False, compare=False)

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
    def __init__(
        self,
        status: str,
        reason: str,
        retryable: bool = False,
        retry_after: float = 0,
        origin: str = "",
    ):
        super().__init__(reason)
        self.result = ProbeResult(status, reason)
        self.retryable = retryable
        self.retry_after = retry_after
        # Origin of the endpoint that rejected the request (post-redirect), so
        # a Referer fallback targets the host that actually demanded it.
        self.origin = origin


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


def urlopen(request, timeout):
    # Follow redirects ourselves so destinations share host limits and are
    # individually checked/pinned rather than delegated to urllib. Connections
    # come from a keep-alive pool of previously validated, DNS-pinned sockets;
    # redirect and error semantics are identical to follow_redirects=False.
    return open_pooled_url(request, timeout)


def _open_url(request, timeout, settings):
    with network_test_mode(settings._test_allow_private_network):
        return urlopen(request, timeout)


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
                with _open_url(request, budget.timeout(settings.timeout), settings) as response:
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


def _origin_of(url: str) -> str:
    """Scheme://host[:port]/ for a public HTTP(S) URL, else an empty string."""
    try:
        parts = urlsplit(url)
    except ValueError:
        return ""
    if parts.scheme.casefold() not in {"http", "https"} or not parts.netloc:
        return ""
    return f"{parts.scheme.casefold()}://{parts.netloc}/"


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
        "user-agent": settings.probe_user_agent,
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
            raise ProbeFailure(
                status, f"HTTP {code}", retryable, delay, origin=_origin_of(error.url or url)
            ) from error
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
            raise ProbeFailure(
                "network_error", "Connection or DNS/TLS failure", retryable
            ) from error
        except (OSError, HTTPException) as error:
            raise ProbeFailure("network_error", "Connection interrupted", True) from error
        except ValueError as error:
            raise ProbeFailure("invalid", "Invalid stream URL or request headers") from error
    raise ProbeFailure("http_error", "HTTP 416")


def _require_public_target(url: str, settings: Settings, context: str) -> None:
    try:
        resolve_public_target(url, allow_private_for_tests=settings._test_allow_private_network)
    except NetworkPolicyError as error:
        raise ProbeFailure("invalid", f"Non-public network target in {context}") from error


def _validate_manifest_targets(data: bytes, base_url: str, settings: Settings, label: str) -> None:
    """Reject private network destinations declared by DASH/Smooth XML manifests."""
    root = _parse_safe_xml(data, label)
    url_attributes = {"href", "src", "media", "initialization", "sourceurl", "index", "url", "base"}
    for element in root.iter():
        tag = element.tag.rsplit("}", 1)[-1].casefold()
        candidates = []
        if tag in {"baseurl", "location"} and element.text and element.text.strip():
            candidates.append(element.text.strip())
        candidates.extend(
            value.strip()
            for key, value in element.attrib.items()
            if key.rsplit("}", 1)[-1].casefold() in url_attributes and value.strip()
        )
        for candidate in candidates:
            resolved = urljoin(base_url, candidate)
            _require_public_target(resolved, settings, label)


def _manifest_limit(settings: Settings) -> int:
    return (
        max(settings.probe_bytes, settings.manifest_bytes)
        if settings.manifest_bytes
        else settings.probe_bytes
    )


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


def _hls_key_is_drm(line: str, base_url: str) -> bool:
    return _hls_key_is_drm_impl(line, base_url, ProbeFailure)


def _parse_safe_xml(data: bytes, label: str) -> ET.Element:
    return _parse_safe_xml_impl(data, label, ProbeFailure)


def _inspect_dash(data: bytes) -> ProbeResult:
    return _inspect_dash_impl(data, ProbeResult, ProbeFailure)


def _inspect_smooth(data: bytes) -> ProbeResult:
    return _inspect_smooth_impl(data, ProbeResult, ProbeFailure)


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


def _hls_variant(base_url: str, uri: str, attrs_text: str) -> MediaVariant:
    """Build a MediaVariant from an HLS attribute line (STREAM-INF style)."""
    match = re.search(r"(?:^|,)RESOLUTION=\d{1,6}x(\d{1,5})(?:,|$)", attrs_text, re.I)
    height = int(match[1]) if match and int(match[1]) <= 16384 else 0
    peak = re.search(r"(?:^|,)BANDWIDTH=(\d{1,10})(?:,|$)", attrs_text, re.I)
    average = re.search(r"(?:^|,)AVERAGE-BANDWIDTH=(\d{1,10})(?:,|$)", attrs_text, re.I)
    bandwidth = int((peak or average)[1]) if peak or average else 0
    bandwidth = bandwidth if 0 < bandwidth <= 1000000000 else 0
    source = ("hls_peak" if peak else "hls_average") if bandwidth else ""
    return MediaVariant(urljoin(base_url, uri), height, bandwidth, source)


def _expand_hls_variables(line: str, defines: dict) -> str:
    """Substitute EXT-X-DEFINE ${NAME} references; unknown names stay literal."""
    if not defines or "${" not in line:
        return line
    return _HLS_VARIABLE.sub(lambda match: defines.get(match.group(1), match.group(0)), line)


def _inspect(
    url: str,
    headers: dict,
    settings: Settings,
    seen: frozenset[str] = frozenset(),
    segment: bool = False,
    limiter: HostLimiter | None = None,
    variables: dict | None = None,
) -> ProbeResult:
    if url in seen or len(seen) >= 4:
        raise ProbeFailure("invalid", "Cyclic or excessively nested HLS playlist")
    _require_public_target(url, settings, "stream URL")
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
        raw_lines = [
            line.strip()
            for line in stripped.decode("utf-8", "replace").splitlines()
            if line.strip()
        ]
        # EXT-X-DEFINE may appear anywhere in the playlist and expands ${name}
        # inside URIs; media children inherit the master's definitions.
        defines = dict(variables or {})
        for line in raw_lines:
            if line.startswith("#EXT-X-DEFINE:"):
                attrs = _hls_attrs(line.split(":", 1)[1])
                name = attrs.get("NAME", "").strip()
                value = attrs.get("VALUE", "").strip()
                if name and value:
                    defines[name] = value
        lines = [_expand_hls_variables(line, defines) for line in raw_lines]
        variants = []
        iframe_variants = []
        height, bandwidth, bandwidth_source = 0, 0, ""
        awaiting_variant = False
        master_drm = False
        validated_hls_origins = set()

        def require_hls_target(target: str, context: str) -> None:
            if not http_url(target):
                raise ProbeFailure("invalid", f"Non-HTTP target in {context}")
            parsed_target = urlsplit(target)
            try:
                port = parsed_target.port or (
                    443 if parsed_target.scheme.casefold() == "https" else 80
                )
            except ValueError as error:
                raise ProbeFailure("invalid", f"Invalid target in {context}") from error
            origin = (
                parsed_target.scheme.casefold(),
                (parsed_target.hostname or "").casefold().rstrip("."),
                port,
            )
            if origin not in validated_hls_origins:
                _require_public_target(target, settings, context)
                validated_hls_origins.add(origin)

        for line in lines:
            if line.startswith("#EXT-X-") and ":" in line:
                for key, uri in _hls_attrs(line.split(":", 1)[1]).items():
                    if key.casefold() == "uri" and uri:
                        target = urljoin(final_url, uri)
                        if http_url(target):
                            require_hls_target(target, "HLS URI")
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
            elif line.startswith("#EXT-X-I-FRAME-STREAM-INF:"):
                iframe_attrs = line.split(":", 1)[1]
                iframe_uri = _hls_attrs(iframe_attrs).get("URI", "").strip()
                if iframe_uri:
                    require_hls_target(urljoin(final_url, iframe_uri), "HLS I-frame variant")
                    iframe_variants.append(_hls_variant(final_url, iframe_uri, iframe_attrs))
            elif not line.startswith("#") and awaiting_variant:
                variant_url = urljoin(final_url, line)
                require_hls_target(variant_url, "HLS variant")
                variants.append(MediaVariant(variant_url, height, bandwidth, bandwidth_source))
                awaiting_variant = False
        if not variants and iframe_variants:
            # I-frame-only masters are valid HLS (rare live layouts) and must
            # not be misclassified as segment-less playlists.
            variants = iframe_variants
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
                        variant.url,
                        child_headers,
                        settings,
                        seen | {url},
                        limiter=limiter,
                        variables=defines,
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
        for child in (*segments, *part_segments):
            require_hls_target(child, "HLS segment")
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
        _validate_manifest_targets(data, final_url, settings, "DASH")
        return _inspect_dash(data)
    if not segment and (
        b"<SmoothStreamingMedia" in stripped[:500] or "vnd.ms-sstr+xml" in content_type.lower()
    ):
        if truncated:
            raise ProbeFailure("invalid", f"Smooth Streaming manifest exceeds {limit_name}")
        _validate_manifest_targets(data, final_url, settings, "Smooth Streaming")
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
    if is_webpage_video_url(channel.request_url):
        return ProbeResult("invalid", "Webpage URL, not a direct stream")
    limiter = limiter or HostLimiter(settings)
    base_headers = dict(channel.headers)
    strategies = [base_headers]
    strategy_index = 0
    while strategy_index < len(strategies):
        headers = strategies[strategy_index]
        for attempt in range(settings.link_attempts):
            try:
                result = _inspect(channel.request_url, headers, settings, limiter=limiter)
                referer = headers.get("referer", "")
                if referer and "referer" not in base_headers:
                    # Success depended on the fallback Referer; publish it with
                    # the channel or players will be rejected the same way.
                    return replace(result, referer=referer)
                return result
            except ProbeFailure as error:
                if error.result.status == "restricted":
                    referer = error.origin or _origin_of(channel.request_url)
                    if (
                        strategy_index == 0
                        and len(strategies) == 1
                        and referer
                        and not any(key.casefold() == "referer" for key in base_headers)
                    ):
                        # Anti-hotlink endpoints accept the stream's own origin
                        # as Referer; retry once with it before giving up.
                        strategies.append({**base_headers, "referer": referer})
                        break
                    return error.result
                if not error.retryable or attempt + 1 == settings.link_attempts:
                    return error.result
                budget.pause(max(error.retry_after, settings.retry_delay * (2**attempt)))
        strategy_index += 1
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
            referer = old.get("referer", "")
            if not isinstance(referer, str) or (
                referer and (not http_url(referer) or any(char in referer for char in "\r\n"))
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
                referer=referer,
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
            # Graduated ladder on top of the failure backoff: the longer a link
            # has been dead, the rarer it is probed (weekly, then monthly).
            dead_since = old.get("dead_since")
            if isinstance(dead_since, str):
                try:
                    dead_age_days = (
                        now - datetime.fromisoformat(dead_since)
                    ).total_seconds() / 86400
                except (TypeError, ValueError):
                    dead_age_days = 0.0
                if dead_age_days >= options.dead_monthly_days:
                    hours = max(hours, options.dead_monthly_hours)
                elif dead_age_days >= options.dead_weekly_days:
                    hours = max(hours, options.dead_weekly_hours)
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
    channels: list[Channel],
    settings: Settings,
    previous: dict | None = None,
    priority_ids: set | None = None,
) -> dict[str, ProbeResult]:
    unique = {channel.probe_key: channel for channel in channels}
    priority = priority_ids or set()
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
            # Watched channels bypass the dead-link backoff: they are few and
            # precious, so they get a real probe on every build.
            dead_cached = (
                None if channel.identity in priority else _cached_dead_result(prior, settings, now)
            )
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
    if priority:
        # Smart queue: watched (favorites + important) channels probe first.
        ordered = [item for item in ordered if item[1].identity in priority] + [
            item for item in ordered if item[1].identity not in priority
        ]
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


def _probe_segment_bytes(
    url: str, headers: dict, settings: Settings, limiter: HostLimiter
) -> ProbeResult:
    if not http_url(url):
        return ProbeResult("invalid", "Non-HTTP HLS segment URL")
    for attempt in range(settings.link_attempts):
        try:
            fetched = _fetch(url, headers, settings, limiter, limit=settings.segment_probe_bytes)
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
    if verdict is None or (
        verdict.status == "http_error" and verdict.reason in {"HTTP 404", "HTTP 410"}
    ):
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
