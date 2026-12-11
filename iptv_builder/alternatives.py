"""An opt-in M3U with adjacent primary/alternate entries for manual switching."""

from collections import defaultdict
from urllib.parse import urlsplit

from .config import Settings
from .health import ProbeResult
from .m3u import Channel
from .personalization import source_rank
from .privacy import public_channel

ALTERNATIVES_FILE = "playlist-alternatives.m3u"


def _host_of(channel: Channel) -> str:
    return (urlsplit(channel.request_url).hostname or "").casefold()


def manual_alternatives(
    channels: list[Channel],
    primary: list[Channel],
    results: dict[str, ProbeResult],
    history: dict,
    settings: Settings,
    select_channels,
) -> tuple[list[Channel], dict]:
    """Keep canonical selection untouched; add at most one healthy, distinct URL.

    Reuse the canonical ranker (source preference, stability, quality), while
    preferring a distinct hostname at equal source preference so one origin
    outage is less likely to break both entries. Never use unchecked, failed or
    grace-retained requests as new alternates. URL pipe headers do not make a
    second endpoint. Primary endpoints are reserved before selecting alternates
    so one network cannot steal another's only entry.
    """
    primary = [
        safe
        for item in primary
        if (safe := public_channel(item)) is not None
    ]
    primary_urls = {item.request_url for item in primary}
    candidates = defaultdict(list)
    for item in channels:
        safe = public_channel(item)
        if (
            safe is not None
            and safe.request_url not in primary_urls
            and results[safe.probe_key].healthy
        ):
            candidates[safe.identity].append(safe)
    entries, used = [], set(primary_urls)
    count = 0
    distinct_host_count = 0
    for item in primary:
        entries.append(item)
        if not results[item.probe_key].healthy:
            continue
        available = [
            candidate
            for candidate in candidates[item.identity]
            if candidate.request_url not in used
        ]
        if not available:
            continue
        primary_host = _host_of(item)

        def tier_of(candidate: Channel) -> tuple[int, bool, bool]:
            res = results[candidate.probe_key]
            return (source_rank(candidate, settings.preferred_sources), res.drm, res.vod)

        best_tier = min(tier_of(c) for c in available)
        top_tier = [c for c in available if tier_of(c) == best_tier]
        different_host = [c for c in top_tier if _host_of(c) and _host_of(c) != primary_host]
        pool = different_host or available
        selection = select_channels(pool, results, history, [], settings)
        if not selection.channels:
            continue
        alternate = selection.channels[0]
        if _host_of(alternate) and _host_of(alternate) != primary_host:
            distinct_host_count += 1
        alternate = alternate.with_group(item.group)
        for key in ("tvg-language", "tvg-country", "tvg-logo"):
            if item.attrs.get(key):
                alternate = alternate.with_attribute(key, item.attrs[key])
        name = f"{alternate.name} [جایگزین]"
        alternate = alternate.renamed(name)
        # Some players display tvg-name instead of EXTINF's display name.
        # Quoted M3U attributes cannot contain literal double quotes.
        alternate = alternate.with_attribute("tvg-name", name.replace('"', "'"))
        entries.append(alternate)
        used.add(alternate.request_url)
        count += 1
    return entries, {
        "file": ALTERNATIVES_FILE,
        "channels_with_alternative": count,
        "channels_with_distinct_host_alternative": distinct_host_count,
        "entries": len(entries),
        "max_links_per_channel": 2,
        "switching": "manual",
    }
