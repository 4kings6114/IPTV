"""Low-level binary media sniffing, HLS attribute/segment parsing, and webpage URL rejection."""

import re
import xml.etree.ElementTree as ET
from urllib.parse import urljoin, urlsplit

from .config import http_url

_WEBPAGE_HOSTS = (
    "youtube.com",
    "youtu.be",
    "twitch.tv",
    "dailymotion.com",
    "vimeo.com",
    "facebook.com",
)
_DIRECT_STREAM_EXTS = (".m3u8", ".m3u", ".mpd", ".ts", ".m4s", ".mp4", ".flv", ".aac", ".mp3", ".ogg")
_DRM_METHODS = frozenset({"SAMPLE-AES", "SAMPLE-AES-CTR", "SAMPLE-AES-CENC"})
_DRM_KEYFORMAT = re.compile(
    r"streamingkeydelivery|widevine|edef8ba9-79d6-4ace-a3c8-27dcd51d21ed"
    r"|playready|9a04f079-9840-4286-ab92-e65be0885f95"
    r"|clearkey|e2719d58-a985-b3c9-781a-b030af78d30e",
    re.I,
)
_HLS_ATTR = re.compile(r'([A-Z0-9-]+)=("(?:[^"\\]|\\.)*"|[^,]*)', re.I)
_MP3_BITRATES_V1 = (0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0)
_MP3_BITRATES_V2 = (0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0)
_MP3_RATES = {
    3: (44100, 48000, 32000),  # MPEG 1
    2: (22050, 24000, 16000),  # MPEG 2
    0: (11025, 12000, 8000),  # MPEG 2.5
}


def is_webpage_video_url(url: str) -> bool:
    """Detect known HTML video-portal URLs before spending network probe budget."""
    parsed = urlsplit(url)
    host = (parsed.hostname or "").casefold()
    if not host or not any(host == domain or host.endswith("." + domain) for domain in _WEBPAGE_HOSTS):
        return False
    path = (parsed.path or "").casefold()
    if path.endswith(_DIRECT_STREAM_EXTS):
        return False
    return True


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


def _binary_protocol(
    data: bytes, content_type: str, segment: bool = False, icy: bool = False
) -> str:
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


def _hls_key_is_drm(line: str, base_url: str, failure_cls) -> bool:
    attrs = _hls_attrs(line.split(":", 1)[1])
    method = attrs.get("METHOD", "").upper()
    if method in {"", "NONE"}:
        return False
    uri = attrs.get("URI", "").strip()
    if uri:
        scheme = urlsplit(uri).scheme.lower()
        if scheme and scheme not in {"http", "https", "skd", "data"}:
            raise failure_cls("invalid", "Non-HTTP HLS key URL")
        if not scheme and not http_url(urljoin(base_url, uri)):
            raise failure_cls("invalid", "Non-HTTP HLS key URL")
    return (
        method in _DRM_METHODS
        or bool(_DRM_KEYFORMAT.search(attrs.get("KEYFORMAT", "")))
        or uri.lower().startswith("skd://")
    )


def _local_tag(element: ET.Element) -> str:
    return element.tag.rsplit("}", 1)[-1]


def _parse_safe_xml(data: bytes, label: str, failure_cls) -> ET.Element:
    try:
        text = data.decode("utf-8-sig")
    except UnicodeError as error:
        raise failure_cls("invalid", f"Malformed {label} manifest") from error
    compact = "".join(text.upper().split())
    if "<!DOCTYPE" in compact or "<!ENTITY" in compact:
        raise failure_cls("invalid", f"DTD/entity declarations are not allowed in {label} manifest")
    try:
        return ET.fromstring(data)
    except ET.ParseError as error:
        raise failure_cls("invalid", f"Malformed {label} manifest") from error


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
