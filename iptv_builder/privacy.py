"""Public diagnostics must not disclose request credentials or signed URLs."""

import re
from urllib.parse import parse_qsl, urlsplit, urlunsplit

_SECRET = re.compile(
    r"token|auth|signature|(?:^|[-_])sig(?:$|[-_])|password|secret|session|credential|api[-_]?key|^key$|hdnea|hdnts|hmac|jwt|policy|expires|x-amz-|license",
    re.I,
)


def sensitive_query_parameter(key: str, value: str) -> bool:
    """Identify credential-like keys while leaving short ordinary IDs such as `sid` alone."""
    folded = key.casefold()
    return bool(
        _SECRET.search(key)
        or (folded in {"sec", "sid"} and len(value) >= 32)
    )


def sensitive_url(value: str) -> bool:
    try:
        parsed = urlsplit(value.split("|", 1)[0])
        query_pairs = parse_qsl(parsed.query)
        fragment_pairs = parse_qsl(parsed.fragment)
        return bool(
            parsed.username is not None
            or parsed.password is not None
            or any(sensitive_query_parameter(key, item) for key, item in query_pairs)
            or any(sensitive_query_parameter(key, item) for key, item in fragment_pairs)
            or _SECRET.search(parsed.path)
            or _SECRET.search(parsed.fragment)
            or len(parsed.fragment) >= 64
            or any(len(part) >= 64 for part in parsed.path.split("/"))
        )
    except ValueError:
        return True


def public_url(value: str) -> str:
    try:
        raw = value.split("|", 1)[0]
        parsed = urlsplit(raw)
        host = parsed.hostname or ""
        if ":" in host:
            host = f"[{host}]"
        if parsed.port is not None:
            host += f":{parsed.port}"
        path = (
            "/[redacted]"
            if _SECRET.search(parsed.path)
            or any(len(part) >= 64 for part in parsed.path.split("/"))
            else parsed.path
        )
        return urlunsplit((parsed.scheme, host, path, "[redacted]" if parsed.query else "", ""))
    except ValueError:
        return "[invalid URL]"


_M3U_ATTRIBUTE = re.compile(
    r'''(?i)([A-Za-z][\w-]*)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s,]+))'''
)


def _attribute_pairs(line: str):
    from .m3u import display_separator

    separator = display_separator(line)
    header = line if separator < 0 else line[:separator]
    for match in _M3U_ATTRIBUTE.finditer(header):
        value = next((part for part in match.groups()[1:] if part is not None), "")
        yield match.group(1).casefold(), value


def exportable_channel(channel) -> bool:
    """Whether a channel's stream, request headers and directives are safe to publish."""
    if sensitive_url(channel.url) or any(
        key not in {"user-agent", "referer", "origin"} for key in channel.headers
    ):
        return False
    if any(_SECRET.search(key) for key, _value in _attribute_pairs(channel.ext[0])):
        return False
    for line in channel.ext[1:]:
        if _SECRET.search(line.partition("=")[0]):
            return False
        for url in _URL_TEXT.findall(line):
            if sensitive_url(url.rstrip(".,);]}>")):
                return False
    return not any(
        sensitive_url(value)
        for value in channel.headers.values()
        if re.match(r"https?://", value, re.I)
    )


def public_channel(channel):
    """Return a publishable channel after dropping sensitive URL-valued metadata.

    Sensitive stream URLs/headers make the whole entry ineligible. A signed logo or
    other URL-valued attribute is not needed for playback, so remove only that
    attribute rather than discarding an otherwise public stream.
    """
    from dataclasses import replace

    if not exportable_channel(channel):
        return None
    line = channel.ext[0]
    private_attributes = set()
    for key, value in _attribute_pairs(line):
        urls = [url.rstrip(".,);]}>") for url in _URL_TEXT.findall(value)]
        if any(sensitive_url(url) for url in urls):
            private_attributes.add(key)
    for key in private_attributes:
        pattern = re.compile(
            rf"\s+{re.escape(key)}\s*=\s*(?:\"[^\"]*\"|'[^']*'|[^\s,]+)",
            re.I,
        )
        line = pattern.sub("", line)
    if line == channel.ext[0]:
        return channel
    return replace(channel, ext=(line, *channel.ext[1:]))


_URL_TEXT = re.compile(r"https?://[^\s<>\"']+", re.I)

_HEADER_GUIDES = re.compile(
    r'''(?i)\b(?:url-tvg|x-tvg-url)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s]+))'''
)


def guide_urls(header: str) -> tuple[str, ...]:
    urls = []
    for match in _HEADER_GUIDES.finditer(header):
        value = next((part for part in match.groups() if part is not None), "")
        urls.extend(candidate.strip() for candidate in value.split(",") if candidate.strip())
    return tuple(urls)


def sanitize_playlist(text: str) -> str:
    """Remove credential-like channel URLs/metadata and unsafe guide URLs."""
    from .m3u import http_url, parse, render_m3u

    header = next((line for line in text.lstrip("\ufeff").splitlines() if line.strip()), "")
    guides = []
    for url in guide_urls(header):
        if url and "|" not in url and http_url(url) and not sensitive_url(url) and url not in guides:
            guides.append(url)
    channels = []
    for channel in parse(text):
        safe = public_channel(channel)
        if safe is not None:
            channels.append(safe)
    return render_m3u(channels, tuple(guides))


def public_data(value):
    if isinstance(value, dict):
        # 'm3u' is generated only from exportable_channel-approved entries;
        # preserving exact directives is necessary for a working local export.
        return {key: item if key == "m3u" else public_data(item) for key, item in value.items()}
    if isinstance(value, (list, tuple)):
        return [public_data(item) for item in value]
    if isinstance(value, str):
        if "://" not in value:
            return value
        return _URL_TEXT.sub(lambda match: public_url(match[0]), value)
    return value
