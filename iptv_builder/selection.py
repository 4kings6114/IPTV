"""Channel selection, duplicate-name disambiguation, and stable tvg-chno numbering."""

import ipaddress
import re
from collections import Counter, defaultdict
from dataclasses import dataclass
from datetime import datetime, timezone
from urllib.parse import urlsplit

from . import catalog as g
from .config import Settings, country_code
from .health import ProbeResult
from .icons import is_fallback_logo
from .m3u import Channel, base_name, res_of
from .personalization import source_rank
from .reliability import hourly_sort_key, stability_rank


@dataclass(frozen=True)
class Selection:
    channels: list[Channel]
    retained_unverified: int


_PROTOCOL_COMPAT_RANK = {
    "hls": 0,
    "mpegts": 1,
    "fmp4": 1,
    "flv": 1,
    "ogg": 1,
    "webm": 1,
    "audio": 1,
    "media": 1,
    "": 1,
    "dash": 2,
    "smooth": 3,
}

_GENERIC_FEED_TOKENS = frozenset(
    {"sd", "hd", "fhd", "uhd", "4k", "2160p", "1080p", "720p", "576p", "540p", "480p", "360p", "240p"}
)
_RES_SUFFIX_RE = re.compile(r"(\s*\((?:2160p|1080p|720p|576p|540p|480p|360p|240p|4k|hd|sd)\))$", re.I)
_URL_RES_PATH_RE = re.compile(
    r"(?:^|[/_.-])(2160|1440|1080|720|576|540|480|360|240)(?:50|60)?p(?:$|[/_.-])", re.I
)
_HEVC_HINT_RE = re.compile(r"(?:^|[/_.-])(?:hevc|h\.?265)(?:$|[/_.-])", re.I)

# Deterministic, non-colliding channel number block starts per group.
_GROUP_CHNO_START: dict[str, int] = {
    g.FA_TV: 100,
    g.FA_PROV: 40,
    g.FA_MOV: 250,
    g.FA_MUS: 320,
    g.FA_NEWS: 380,
    g.EN_NEWS: 450,
    g.SPORT: 900,
    g.GAMING: 1120,
    g.MOV_EN: 1200,
    g.MOV_ACT: 1320,
    g.MOV_HOR: 1380,
    g.MUS_ROCK: 2160,
    g.MUS_EN: 2360,
    g.KIDS_EN: 3100,
    g.DOC: 3700,
    g.ANIMALS: 3950,
    g.LIFE: 4050,
    g.ENT_EN: 4200,
    g.OTHER: 7500,
    # Separate Indian playlist groups
    "فیلم هندی و بالیوود": 101,
    "موزیک هندی": 201,
}


def _protocol_rank(protocol: str) -> int:
    return _PROTOCOL_COMPAT_RANK.get(protocol.lower(), 1)


def _compat_penalty(url: str, protocol: str) -> int:
    """Demote HEVC DASH and Smooth Streaming behind H.264/ABR HLS and MPEG-TS.

    Smooth Streaming shares tier 1 so DASH still outranks Smooth via _protocol_rank.
    """
    proto = protocol.casefold()
    if proto == "smooth":
        return 1
    parsed = urlsplit(url)
    path_lower = parsed.path.casefold()
    if proto == "dash" or path_lower.endswith(".mpd"):
        if _HEVC_HINT_RE.search(path_lower) or _HEVC_HINT_RE.search(parsed.query.casefold()):
            return 1
    return 0


def _url_resolution_hint(url: str) -> int:
    """Extract explicit single-variant height token (e.g. /1080p/, /576p/, /240p/) from URL path."""
    path = urlsplit(url).path
    if not path:
        return 0
    matches = _URL_RES_PATH_RE.findall(path)
    return max((int(m) for m in matches), default=0)


def is_raw_ip_url(url: str) -> bool:
    """Return True when the URL host is a literal IPv4 or IPv6 address."""
    host = (urlsplit(url).hostname or "").strip("[]")
    if not host:
        return False
    try:
        ipaddress.ip_address(host)
        return True
    except ValueError:
        return False


def is_not_24_7(name: str) -> bool:
    return "not 24/7" in name.casefold()


def normalized_name_key(name: str) -> str:
    return "".join(ch for ch in base_name(name).casefold() if ch.isalnum())


def _human_feed_tag(channel: Channel) -> str:
    cid = channel.attrs.get("x-original-tvg-id") or channel.channel_id
    if "@" in cid:
        raw_feed = cid.split("@", 1)[1].strip()
        if raw_feed and raw_feed.casefold() not in _GENERIC_FEED_TOKENS:
            # Split CamelCase politely (e.g. NorthAmerica -> North America), preserve callsigns (WTVT).
            if raw_feed.isupper() or raw_feed.isdigit():
                label = raw_feed
            else:
                label = re.sub(r"(?<=[a-z])(?=[A-Z0-9])", " ", raw_feed)
                label = re.sub(r"(?<=[A-Z])(?=[A-Z][a-z])", " ", label)
            label = re.sub(r"\s+", " ", label).strip()[:24]
            if label and label.casefold() not in channel.name.casefold():
                return label
    cc = country_code(channel.attrs.get("tvg-country", ""))
    if not cc and "." in cid:
        tld = cid.split("@", 1)[0].rsplit(".", 1)[-1]
        if len(tld) == 2 and tld.isalpha():
            cc = country_code(tld)
    if cc and f"[{cc.upper()}]" not in channel.name and f"({cc.upper()})" not in channel.name:
        return cc.upper()
    return ""


def _insert_tag(name: str, tag: str) -> str:
    if not tag or f"[{tag}]".casefold() in name.casefold():
        return name
    match = _RES_SUFFIX_RE.search(name)
    if match:
        head = name[: match.start()].rstrip()
        return f"{head} [{tag}]{match.group(1)}"
    return f"{name} [{tag}]"


def disambiguate_names(channels: list[Channel]) -> list[Channel]:
    """Add compact [Feed] or [CC] tags ONLY when >=2 channels share the same base name."""
    buckets: dict[str, list[int]] = defaultdict(list)
    for idx, ch in enumerate(channels):
        key = normalized_name_key(ch.name)
        if key:
            buckets[key].append(idx)
    updated = list(channels)
    for indices in buckets.values():
        if len(indices) < 2:
            continue
        tags = [_human_feed_tag(channels[i]) for i in indices]
        # Skip adding an identical tag to every entry if it doesn't distinguish anything.
        non_empty = [t for t in tags if t]
        if len(set(non_empty)) < 2 and len(non_empty) == len(indices):
            continue
        counts = Counter(t.casefold() for t in tags if t)
        for idx, tag in zip(indices, tags):
            if not tag:
                continue
            ch = channels[idx]
            if counts[tag.casefold()] == 1 or len(set(non_empty)) >= 2:
                updated[idx] = ch.renamed(_insert_tag(ch.name, tag))
    return updated


def dedupe_by_name(channels: list[Channel]) -> list[Channel]:
    """Collapse channels with identical normalized base_name, preserving the first (best-ranked)."""
    seen: set[str] = set()
    kept: list[Channel] = []
    for ch in channels:
        key = normalized_name_key(ch.name)
        if not key:
            kept.append(ch)
            continue
        if key in seen:
            continue
        seen.add(key)
        kept.append(ch)
    return kept


def assign_channel_numbers(
    channels: list[Channel], favorites: set[str] | None = None
) -> list[Channel]:
    """Assign deterministic, non-colliding tvg-chno values by logical group block."""
    if not channels:
        return []
    favs = favorites or set()
    used: set[int] = set()
    next_for_group: dict[str, int] = dict(_GROUP_CHNO_START)
    overflow = 8000
    fav_cursor = 1
    out: list[Channel] = []
    # Reserve 1..99 strictly for explicit favorites when present (keeping playlist order intact).
    fav_numbers: dict[str, int] = {}
    if favs:
        for ch in channels:
            if ch.identity in favs and ch.identity not in fav_numbers and fav_cursor < 100:
                fav_numbers[ch.identity] = fav_cursor
                used.add(fav_cursor)
                fav_cursor += 1
    for ch in channels:
        if ch.identity in fav_numbers:
            num = fav_numbers[ch.identity]
        else:
            start = next_for_group.get(ch.group)
            if start is None:
                while overflow in used:
                    overflow += 1
                num = overflow
                overflow += 1
            else:
                num = start
                while num in used:
                    num += 1
                next_for_group[ch.group] = num + 1
            used.add(num)
        out.append(ch.with_attribute("tvg-chno", str(num)))
    return out


def select_channels(
    channels: list[Channel],
    results: dict[str, ProbeResult],
    history: dict,
    previous: list[Channel],
    settings: Settings,
    now_hour: int | None = None,
) -> Selection:
    if now_hour is None:
        now_hour = datetime.now(timezone.utc).hour
    groups = defaultdict(list)
    for channel in channels:
        groups[channel.identity].append(channel)
    old_keys = {channel.probe_key for channel in previous}
    selected, seen_urls = [], set()
    retained = 0

    def rank(channel: Channel):
        result = results[channel.probe_key]
        resolution = result.resolution or res_of(channel.name) or _url_resolution_hint(
            channel.request_url
        )
        scheme = urlsplit(channel.request_url).scheme.casefold()
        return (
            source_rank(channel, settings.preferred_sources),
            result.drm,
            result.vod,
            _compat_penalty(channel.request_url, result.protocol),
            0 < resolution <= 240,
            -stability_rank(history.get(channel.probe_key, {})),
            -resolution,
            _protocol_rank(result.protocol),
            scheme != "https",
            # A bare-IP origin is the least stable host class; at equal health
            # and quality a domain-named endpoint always wins (raw-IP policy).
            is_raw_ip_url(channel.request_url),
            not channel.manual,
            channel.source == "__previous__",
            # «بهترین آینه بر اساس ساعت روز»: among equally-ranked CURRENT
            # mirrors, the one proven healthy at the current UTC hour wins;
            # unknown sorts last. Deliberately below the __previous__ rule so
            # freshly published URLs always replace stale retained ones.
            hourly_sort_key(history.get(channel.probe_key, {}), now_hour),
            channel.url,
        )

    for identity in sorted(groups):
        candidates = sorted(groups[identity], key=rank)
        healthy = [channel for channel in candidates if results[channel.probe_key].healthy]
        unchecked = [
            channel for channel in candidates if results[channel.probe_key].status == "unchecked"
        ]
        eligible = healthy or unchecked
        unverified = False
        if not eligible and not settings.drop_dead:
            eligible = candidates
            unverified = True
        if not eligible:
            eligible = [
                channel
                for channel in candidates
                if channel.probe_key in old_keys
                and history[channel.probe_key]["consecutive_failures"] < settings.failure_threshold
            ]
            unverified = bool(eligible)
        if not eligible:
            continue
        # A URL shared by different IDs is emitted once. Try another healthy
        # alternative before dropping a channel because of such a collision.
        chosen = next((channel for channel in eligible if channel.url not in seen_urls), None)
        if chosen is None:
            continue
        metadata = min(
            candidates,
            key=lambda channel: (
                channel.source == "__previous__",
                -channel.metadata_priority,
                not channel.manual,
                channel.url,
            ),
        )
        chosen = chosen.with_group(metadata.group)
        for key in ("tvg-language", "tvg-country", "tvg-logo"):
            value = metadata.attrs.get(key, "")
            if value and not (key == "tvg-logo" and is_fallback_logo(value)):
                chosen = chosen.with_attribute(key, value)
        current_logo = chosen.attrs.get("tvg-logo", "")
        if not current_logo or is_fallback_logo(current_logo):
            real_logos = [
                item.attrs.get("tvg-logo", "")
                for item in candidates
                if item.attrs.get("tvg-logo", "")
                and not is_fallback_logo(item.attrs.get("tvg-logo", ""))
            ]
            if real_logos:
                real_logos.sort(key=lambda u: (not u.lower().startswith("https://"), u))
                chosen = chosen.with_attribute("tvg-logo", real_logos[0])
        selected.append(chosen)
        seen_urls.add(chosen.url)
        retained += int(unverified)
    order = {group: index for index, group in enumerate(g.ORDER)}
    selected.sort(
        key=lambda channel: (
            order.get(channel.group, len(order)),
            channel.name.casefold(),
            channel.url,
        )
    )
    return Selection(selected, retained)
