"""An opt-in M3U with adjacent primary/alternate entries for manual switching."""

import re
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
    so one network cannot steal another's only entry. Every primary without an
    alternate is attributed to one reason (unhealthy primary, absent from the
    pool, no healthy candidate, no selectable second URL) so coverage gaps in
    the report are auditable instead of silent.
    """
    primary = [
        safe
        for item in primary
        if (safe := public_channel(item)) is not None
    ]
    primary_urls = {item.request_url for item in primary}
    candidates = defaultdict(list)
    # Identities that carry at least one endpoint distinct from every primary
    # URL somewhere in the pool; primaries are always in the pool themselves,
    # so an identity missing here simply has no second endpoint anywhere.
    distinct_pool_identities: set[str] = set()
    for item in channels:
        safe = public_channel(item)
        if safe is None or safe.request_url in primary_urls:
            continue
        distinct_pool_identities.add(safe.identity)
        checked = results.get(safe.probe_key)
        if checked is not None and checked.healthy:
            candidates[safe.identity].append(safe)
    entries, used = [], set(primary_urls)
    count = 0
    distinct_host_count = 0
    missing = {
        "primary_unhealthy": 0,
        "no_candidate": 0,
        "no_healthy_candidate": 0,
        "no_selectable_candidate": 0,
    }
    for item in primary:
        entries.append(item)
        if not results[item.probe_key].healthy:
            missing["primary_unhealthy"] += 1
            continue
        available = [
            candidate
            for candidate in candidates.get(item.identity, [])
            if candidate.request_url not in used
        ]
        if not available:
            if item.identity not in distinct_pool_identities:
                missing["no_candidate"] += 1
            elif item.identity not in candidates:
                missing["no_healthy_candidate"] += 1
            else:
                missing["no_selectable_candidate"] += 1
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
            missing["no_selectable_candidate"] += 1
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
        "channels_without_alternative": len(primary) - count,
        "missing_primary_unhealthy": missing["primary_unhealthy"],
        "missing_no_candidate": missing["no_candidate"],
        "missing_no_healthy_candidate": missing["no_healthy_candidate"],
        "missing_no_selectable_candidate": missing["no_selectable_candidate"],
        "entries": len(entries),
        "max_links_per_channel": 2,
        "switching": "manual",
    }


def suggestion_name_key(name) -> str:
    """Conservative display-name normalization for cross-identity matching."""
    value = str(name or "").casefold()
    value = re.sub(r"\s*\([^)]*\)", " ", value)
    value = re.sub(r"\s*\[[^\]]*\]", " ", value)
    value = re.sub(r"\b\d{3,4}\s*p\b", " ", value)
    value = re.sub(r"[^\w]+", " ", value, flags=re.UNICODE)
    return " ".join(value.split())


def suggest_alternatives(
    primary: list[Channel],
    results: dict[str, ProbeResult],
    pool: list[Channel],
    primary_urls: set[str],
    settings: Settings,
    limit: int = 40,
) -> dict:
    """Same-name endpoints under a different identity, for manual review.

    Targets only healthy primaries whose identity has no distinct endpoint
    anywhere in the pool (the `no_candidate` gap). Matches require an equal
    normalized display name and compatible declared countries; nothing is
    published automatically — the suggestions feed manual alternatives or the
    dashboard. Unknown countries never veto a match; conflicting ones do.
    """
    distinct_identities: set[str] = set()
    by_name: dict[str, list[Channel]] = {}
    for item in pool:
        safe = public_channel(item)
        if safe is None or safe.request_url in primary_urls:
            continue
        distinct_identities.add(safe.identity)
        key = suggestion_name_key(safe.name)
        if key:
            by_name.setdefault(key, []).append(safe)
    suggestions: list[dict] = []
    seen_identities: set[str] = set()
    for item in sorted(primary, key=lambda ch: (ch.name.casefold(), ch.identity)):
        if item.identity in seen_identities or item.identity in distinct_identities:
            continue
        result = results.get(item.probe_key)
        if result is None or not result.healthy:
            continue
        key = suggestion_name_key(item.name)
        matches = by_name.get(key) if key else None
        if not matches:
            continue
        country = str(item.attrs.get("tvg-country", "") or "").casefold()

        def compatible(candidate: Channel) -> bool:
            other = str(candidate.attrs.get("tvg-country", "") or "").casefold()
            return not (country and other and country != other)

        options = [candidate for candidate in matches if compatible(candidate)]
        if not options:
            continue

        def tier(candidate: Channel) -> tuple[bool, int, str]:
            checked = results.get(candidate.probe_key)
            healthy = not (checked is not None and not checked.healthy)
            return (
                not healthy,
                source_rank(candidate, settings.preferred_sources),
                candidate.request_url,
            )

        best = min(options, key=tier)
        seen_identities.add(item.identity)
        checked = results.get(best.probe_key)
        suggestions.append(
            {
                "identity": item.identity,
                "name": item.name[:120],
                "group": item.group,
                "suggested_name": best.name[:120],
                "suggested_identity": best.identity,
                "suggested_url": best.request_url,
                "suggested_source": best.source,
                "suggested_checked": checked is not None,
                "suggested_healthy": bool(checked is not None and checked.healthy),
            }
        )
        if len(suggestions) >= limit:
            break
    return {"count": len(suggestions), "suggestions": suggestions}
