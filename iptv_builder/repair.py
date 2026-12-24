"""Targeted link repair for watched (important/favorite) and Persian channels.

Selection keeps one endpoint per identity and drops channels whose known
links are all dead. That is correct for the bulk of the catalogue, but a
watched channel (important_channels.json / favorites) or a Persian channel
that vanishes from the published playlist is exactly the disappearance users
notice. This module performs a bounded, evidence-based repair pass instead of
silently losing the channel:

- Targets: watched identities that are missing from the current selection or
  retained there only through the failure grace window, plus Persian
  identities that were published previously but dropped in this build.
- Candidates: same-identity entries anywhere in the prepared pools (main and
  alternative sources) and, for targets with previously published metadata,
  healthy same-name endpoints under a compatible country — never fuzzy slug
  guesses, never private URLs, never a URL already published for another
  channel.
- Adoption keeps the target's identity, name, group and logo from its last
  published entry; only the stream endpoint (and its request headers) change.
  A repaired link must pass the same health gate as every other channel.

Everything here is pure and offline-testable; the builder performs the
network probing between candidate collection and adoption.
"""

from urllib.parse import urlsplit

from .config import Settings
from .health import ProbeResult
from .m3u import Channel
from .personalization import source_rank
from .privacy import public_channel

MAX_REPAIR_TARGETS = 24
MAX_REPAIR_PROBES = 80

_PERSIAN_GROUPS_PREFIX = "فارسی"
_PERSIAN_NEWS_GROUP = "اخبار - فارسی"


def _is_persian(channel: Channel) -> bool:
    group = channel.group or ""
    return group.startswith(_PERSIAN_GROUPS_PREFIX) or group == _PERSIAN_NEWS_GROUP


def repair_targets(
    watched: set[str],
    final: list[Channel],
    previous: list[Channel],
    results: dict[str, ProbeResult],
    max_targets: int = MAX_REPAIR_TARGETS,
) -> list[str]:
    """Identities worth repairing this run, watched first, bounded in count."""
    final_ids = {channel.identity for channel in final}
    targets: list[str] = []
    for identity in sorted(watched):
        if identity not in final_ids:
            targets.append(identity)
            continue
        selected = next(channel for channel in final if channel.identity == identity)
        result = results.get(selected.probe_key)
        if result is not None and not result.healthy and result.status != "unchecked":
            targets.append(identity)
    seen = set(targets)
    for channel in previous:
        identity = channel.identity
        if identity in final_ids or identity in seen or identity in watched:
            continue
        if _is_persian(channel):
            targets.append(identity)
            seen.add(identity)
        if len(targets) >= max_targets:
            break
    return targets[:max_targets]


def _name_key(name: str) -> str:
    from .alternatives import suggestion_name_key

    return suggestion_name_key(name)


def collect_repair_candidates(
    targets: list[str],
    previous: list[Channel],
    pools: list[Channel],
    results: dict[str, ProbeResult],
    final_urls: set[str],
    settings: Settings,
    max_probes: int = MAX_REPAIR_PROBES,
) -> tuple[list[Channel], list[Channel]]:
    """Split repair candidates into (already-checked-healthy, need-probing).

    Same-identity entries are always eligible. Cross-identity same-name
    adoption is only possible when the target has previously published
    metadata to keep, and requires an exact normalized display-name match
    with compatible declared countries — the same conservative rule used by
    manual alternative suggestions.
    """
    previous_by_id: dict[str, Channel] = {}
    for channel in previous:
        previous_by_id.setdefault(channel.identity, channel)
    wanted = set(targets)
    target_name_keys: dict[str, str] = {}
    target_countries: dict[str, str] = {}
    for identity in targets:
        published = previous_by_id.get(identity)
        if published is not None:
            key = _name_key(published.name)
            if key:
                target_name_keys[identity] = key
            target_countries[identity] = str(published.attrs.get("tvg-country", "") or "").casefold()
    healthy: dict[str, Channel] = {}
    pending: dict[str, Channel] = {}
    for candidate in pools:
        safe = public_channel(candidate)
        if safe is None or safe.request_url in final_urls:
            continue
        identity = safe.identity
        matched: str | None = identity if identity in wanted else None
        if matched is None:
            key = _name_key(safe.name)
            if not key:
                continue
            candidate_country = str(safe.attrs.get("tvg-country", "") or "").casefold()
            for target, target_key in target_name_keys.items():
                if key != target_key:
                    continue
                target_country = target_countries.get(target, "")
                # Unknown countries never veto a match; conflicting ones do.
                if target_country and candidate_country and target_country != candidate_country:
                    continue
                matched = target
                break
        if matched is None:
            continue
        checked = results.get(safe.probe_key)
        if checked is not None and checked.healthy:
            healthy.setdefault(safe.probe_key, safe)
        elif checked is None or checked.status == "unchecked":
            if len(pending) < max_probes:
                pending.setdefault(safe.probe_key, safe)
        # Known-dead candidates are never re-probed here: the normal cache
        # policy owns their retry schedule.
    return list(healthy.values()), list(pending.values())


def _candidate_rank(candidate: Channel, same_identity: bool, settings: Settings):
    return (
        not same_identity,
        source_rank(candidate, settings.preferred_sources),
        candidate.url.split("|", 1)[0].startswith("https://") is False,
        candidate.url,
    )


def apply_repairs(
    targets: list[str],
    previous: list[Channel],
    candidates: list[Channel],
    results: dict[str, ProbeResult],
    settings: Settings,
) -> tuple[list[Channel], dict]:
    """Adopt one healthy candidate per target; report every outcome honestly."""
    previous_by_id: dict[str, Channel] = {}
    for channel in previous:
        previous_by_id.setdefault(channel.identity, channel)
    target_name_keys: dict[str, str] = {}
    for identity in targets:
        published = previous_by_id.get(identity)
        if published is not None:
            key = _name_key(published.name)
            if key:
                target_name_keys[identity] = key
    repaired: list[Channel] = []
    repaired_items: list[dict] = []
    still_missing: list[dict] = []
    used_urls: set[str] = set()
    for identity in targets:
        published = previous_by_id.get(identity)
        eligible: list[tuple[Channel, bool]] = []
        for candidate in candidates:
            if candidate.request_url in used_urls:
                continue
            checked = results.get(candidate.probe_key)
            if checked is None or not checked.healthy:
                continue
            same_identity = candidate.identity == identity
            if same_identity:
                eligible.append((candidate, True))
                continue
            if published is None:
                continue
            key = _name_key(candidate.name)
            target_key = target_name_keys.get(identity)
            if not key or not target_key or key != target_key:
                continue
            candidate_country = str(candidate.attrs.get("tvg-country", "") or "").casefold()
            target_country = str(published.attrs.get("tvg-country", "") or "").casefold()
            if target_country and candidate_country and target_country != candidate_country:
                continue
            eligible.append((candidate, False))
        if not eligible:
            still_missing.append(
                {
                    "identity": identity,
                    "name": published.name if published is not None else "",
                }
            )
            continue
        candidate, same_identity = min(
            eligible, key=lambda item: _candidate_rank(item[0], item[1], settings)
        )
        if published is not None:
            # Keep the target's published identity/name/group/logo; adopt only
            # the healthy endpoint and the request headers it requires.
            adopted = Channel(
                (published.ext[0], *candidate.ext[1:]),
                candidate.url,
                candidate.source,
            )
        elif same_identity:
            adopted = candidate
        else:
            still_missing.append({"identity": identity, "name": ""})
            continue
        safe = public_channel(adopted)
        if safe is None or safe.identity != identity:
            still_missing.append(
                {
                    "identity": identity,
                    "name": published.name if published is not None else "",
                }
            )
            continue
        repaired.append(safe)
        used_urls.add(safe.request_url)
        repaired_items.append(
            {
                "identity": identity,
                "name": safe.name,
                "url_host": (urlsplit(safe.request_url).hostname or "")[:120],
                "same_identity": same_identity,
            }
        )
    return repaired, {
        "enabled": True,
        "targets": len(targets),
        "repaired": repaired_items,
        "still_missing": still_missing,
        "repaired_count": len(repaired_items),
        "still_missing_count": len(still_missing),
    }
