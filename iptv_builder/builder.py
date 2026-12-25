"""Build orchestration: collect -> probe alternatives -> guard -> publish."""

import re
import time
from collections import Counter
from dataclasses import asdict, replace
from datetime import date, datetime, timedelta, timezone
from pathlib import Path

from . import budget
from .alerts import load_watch_ids, watched_failures
from .alternatives import ALTERNATIVES_FILE, manual_alternatives, suggest_alternatives
from .catalog import ORDER, SPLIT
from .changes import channel_changes, remember_channels
from .classification import load_excludes, load_overrides, prepare_channels
from .config import Settings, Source
from .dashboard import dashboard_revision, render_dashboard
from .epg import validate_epg
from .health import ProbeResult, check_candidates, verify_segments
from .https_upgrade import apply_upgrades, plan_upgrades
from .icons import ensure_logos, is_fallback_logo
from .iptv_org import sync_iptv_org
from .m3u import Channel, name_flags, parse, render_m3u, valid_source, validate_output
from .metadata import load_metadata
from .personalization import (
    channel_language,
    editor_manifest,
    load_personalization,
    personalized_outputs,
)
from .playback import consume_prefetch, read_watch_guard_report, sample_channels
from .privacy import exportable_channel, public_channel, public_data, public_url
from .publication import archive_release, category_changes, verify_files
from .reliability import daily_observation, hourly_observation, uptime
from .repair import apply_repairs, collect_repair_candidates, repair_targets
from .reporting import (
    _catalog as _catalog,
)
from .reporting import (
    _dead_text as _dead_text,
)
from .reporting import (
    _stable_digest as _stable_digest,
)
from .reporting import (
    _stable_report as _stable_report,
)
from .reporting import (
    _stats_text as _stats_text,
)
from .reporting import (
    summary_report as summary_report,
)
from .selection import (
    _PROTOCOL_COMPAT_RANK as _PROTOCOL_COMPAT_RANK,
)
from .selection import (
    Selection as Selection,
)
from .selection import (
    _protocol_rank as _protocol_rank,
)
from .selection import (
    assign_channel_numbers,
    disambiguate_names,
    is_raw_ip_url,
    select_channels,
)
from .source_scoring import score_sources, update_trend_history
from .sources import fetch_alternative_sources, fetch_sources
from .storage import (
    archive_playlist,
    atomic_write,
    build_lock,
    compact_json_text,
    json_text,
    publish_files,
    read_json,
)


class BuildError(RuntimeError):
    """An unsafe build was rejected without replacing published outputs."""


def update_history(results: dict[str, ProbeResult], previous: dict, now: str) -> dict:
    history = {}
    try:
        stamp = datetime.fromisoformat(now)
    except ValueError:
        stamp = None
    for key, old in previous.items():
        if not isinstance(old, dict):
            continue
        try:
            if (
                stamp is not None
                and stamp - timedelta(days=30) <= datetime.fromisoformat(old["checked_at"]) <= stamp
            ):
                history[key] = old
        except (KeyError, TypeError, ValueError):
            pass
    for key, result in results.items():
        old = previous.get(key, {})
        if not isinstance(old, dict):
            old = {}
        if result.status == "unchecked" or result.cached:
            if old:
                history[key] = old
            continue
        failures = old.get("consecutive_failures", 0)
        if type(failures) is not int or failures < 0:
            failures = 0
        successes = old.get("consecutive_successes", 0)
        if type(successes) is not int or successes < 0:
            successes = 0
        checked_at = result.checked_at or now
        entry = {
            "status": result.status,
            "reason": result.reason,
            "checked_at": checked_at,
            "last_success": checked_at if result.healthy else old.get("last_success"),
            "resolution": result.resolution,
            "bitrate": result.bitrate,
            "bitrate_source": result.bitrate_source,
            "variants": [asdict(item) for item in result.variants],
            "protocol": result.protocol,
            "drm": result.drm,
            "vod": result.vod,
            "daily": daily_observation(old, checked_at, result.healthy),
            "consecutive_successes": successes + 1 if result.healthy else 0,
            # Attempts within one build count as one failed observation.
            "consecutive_failures": 0 if result.healthy else failures + 1,
        }
        if not result.healthy:
            # First moment of the current dead streak; kept across failures so
            # the graduated backoff can measure how long the link has been dead.
            old_dead_since = old.get("dead_since")
            entry["dead_since"] = (
                old_dead_since if isinstance(old_dead_since, str) else checked_at
            )
        hourly_buckets, hourly_stamp = hourly_observation(old, checked_at, result.healthy)
        if hourly_buckets:
            entry["hourly"] = hourly_buckets
            if hourly_stamp:
                entry["hourly_at"] = hourly_stamp
        if result.referer:
            # Persisted so a cache hit can re-attach the required Referer.
            entry["referer"] = result.referer
        history[key] = entry
    # Current requests first, then bounded recently absent alternatives.
    return dict(
        sorted(
            history.items(),
            key=lambda item: (item[0] in results, str(item[1].get("checked_at", ""))),
            reverse=True,
        )[:25000]
    )


def load_source_prune_state(cache_dir: Path) -> dict:
    raw = read_json(cache_dir / "source-prune.json")
    state = raw if isinstance(raw, dict) else {}
    streaks = state.get("streaks")
    pruned = state.get("pruned")
    return {
        "streaks": streaks if isinstance(streaks, dict) else {},
        "pruned": pruned if isinstance(pruned, dict) else {},
    }


def prune_skip_urls(state: dict, settings, today: date) -> tuple[frozenset, list]:
    """URLs skipped this run (auto-pruned, not yet due) + restored-for-reprobe rows.

    Re-probe is fail-open: an unreadable date re-enables the source at once.
    """
    if not settings.auto_prune_sources:
        return frozenset(), []
    pruned = state["pruned"]
    skipped: set[str] = set()
    restored: list[dict] = []
    for url in list(pruned):
        row = pruned.get(url)
        if not isinstance(row, dict):
            del pruned[url]
            continue
        try:
            reprobe = date.fromisoformat(str(row.get("reprobe_after", "")))
        except ValueError:
            reprobe = today
        if today >= reprobe:
            restored.append({"url": url, "label": str(row.get("label", url))})
            del pruned[url]
        else:
            skipped.add(url)
    return frozenset(skipped), restored


def apply_source_prune(
    scored: list[dict],
    state: dict,
    settings,
    skipped_urls: frozenset,
    restored: list,
    today: date,
) -> dict:
    """Auto-prune persistently weak sources with a daily streak guard.

    A source is pruned only when it scored `prune-candidate` with
    unique_healthy == 0 for `source_prune_days` consecutive days — the same
    guarantee that pruning never drops the sole healthy stream of a channel.
    At most `source_prune_max_per_run` sources are pruned per run, and every
    pruned source is re-enabled for probing after `source_reprobe_days`.
    """
    if not settings.auto_prune_sources:
        return {"enabled": False, "pruned": [], "candidates": [], "skipped": [], "restored": []}
    streaks = state["streaks"]
    pruned = state["pruned"]
    days_needed = settings.source_prune_days
    today_iso = today.isoformat()
    yesterday_iso = (today - timedelta(days=1)).isoformat()
    candidates: list[dict] = []
    for row in scored:
        url = str(row.get("url", ""))
        if not url or url in pruned or url in skipped_urls:
            continue
        is_candidate = (
            row.get("recommendation") == "prune-candidate" and row.get("unique_healthy", 0) == 0
        )
        if not is_candidate:
            streaks.pop(url, None)
            continue
        streak = streaks.get(url) if isinstance(streaks.get(url), dict) else {}
        last_day = str(streak.get("last_day", ""))
        if last_day == today_iso:
            days = int(streak.get("days", 1))
        elif last_day == yesterday_iso:
            days = int(streak.get("days", 0)) + 1
        else:
            days = 1
        first_day = (
            str(streak.get("first_day", today_iso))
            if last_day in (today_iso, yesterday_iso)
            else today_iso
        )
        streaks[url] = {"first_day": first_day, "last_day": today_iso, "days": days}
        candidates.append(
            {
                "url": url,
                "label": str(row.get("label", url)),
                "days": days,
                "days_needed": days_needed,
            }
        )
    pruned_now: list[dict] = []
    budget_left = settings.source_prune_max_per_run
    for cand in candidates:
        if budget_left <= 0:
            break
        if cand["days"] < days_needed:
            continue
        url = cand["url"]
        fresh = next((r for r in scored if str(r.get("url", "")) == url), None)
        if not fresh or fresh.get("unique_healthy", 0) != 0:
            continue
        pruned[url] = {
            "label": cand["label"],
            "pruned_at": today_iso,
            "reprobe_after": (today + timedelta(days=settings.source_reprobe_days)).isoformat(),
            "days": cand["days"],
        }
        streaks.pop(url, None)
        pruned_now.append(dict(cand))
        budget_left -= 1
    pruned_urls_now = {row["url"] for row in pruned_now}
    scored_urls = {str(r.get("url", "")) for r in scored if isinstance(r, dict)}
    for url in list(streaks):
        # Sources no longer configured (and not skipped/pruned) lose their streak.
        if url not in scored_urls and url not in pruned and url not in skipped_urls:
            del streaks[url]
    return {
        "enabled": True,
        "pruned": pruned_now,
        "candidates": [c for c in candidates if c["url"] not in pruned_urls_now],
        "skipped": [
            {"url": url, "label": str(pruned.get(url, {}).get("label", url))}
            for url in sorted(skipped_urls)
        ],
        "restored": list(restored),
    }


def dead_backoff_summary(history: dict, settings, now: datetime) -> dict:
    """Count dead links currently on the weekly/monthly recheck ladders."""
    options = settings.health_cache
    weekly = monthly = 0
    if options.dead_hours > 0 and isinstance(history, dict):
        for old in history.values():
            if not isinstance(old, dict) or old.get("status") in {"healthy", "unchecked", ""}:
                continue
            dead_since = old.get("dead_since")
            if not isinstance(dead_since, str):
                continue
            try:
                age_days = (now - datetime.fromisoformat(dead_since)).total_seconds() / 86400
            except (TypeError, ValueError):
                continue
            if age_days >= options.dead_monthly_days:
                monthly += 1
            elif age_days >= options.dead_weekly_days:
                weekly += 1
    return {"weekly": weekly, "monthly": monthly}


_CLAIMED_TOKEN_RE = re.compile(r"\b(\d{3,4})\s*p\b", re.I)
_BAND_HEIGHT = {"4K": 2160, "FHD": 1080, "HD": 720, "SD": 576}


def fix_name_quality_claims(channels: list, results: dict, enabled: bool) -> tuple[list, list]:
    """Replace explicit NNNp tokens in names with the manifest-measured truth.

    Fires only when the health probe confidently parsed a manifest RESOLUTION
    (healthy, height > 0) and the name carries an explicit numeric token whose
    quality band disagrees with reality. Never invents a token when the name
    has none, and never touches identity (base_name strips quality tokens).
    """
    if not enabled:
        return channels, []
    fixed: list = []
    rows: list[dict] = []
    for channel in channels:
        result = results.get(channel.probe_key)
        height = getattr(result, "resolution", 0) if result is not None else 0
        if (
            result is None
            or not result.healthy
            or type(height) is not int
            or height <= 0
        ):
            fixed.append(channel)
            continue
        match = _CLAIMED_TOKEN_RE.search(channel.name)
        if not match:
            fixed.append(channel)
            continue
        claimed = int(match[1])
        want = _quality_band(height)
        if _quality_band(claimed) == want:
            fixed.append(channel)
            continue
        want_height = _BAND_HEIGHT[want]
        new_name = _CLAIMED_TOKEN_RE.sub(f"{want_height}p", channel.name, count=1)
        rows.append(
            {
                "identity": channel.identity,
                "name": channel.name[:120],
                "before": f"{claimed}p",
                "after": f"{want_height}p",
                "actual_height": height,
            }
        )
        fixed.append(channel.renamed(new_name))
    return fixed, rows


def apply_new_channel_quarantine(
    channels: list,
    settings,
    cache_dir: Path,
    old_ids: set,
    today: date,
    dry_run: bool = False,
) -> tuple[list, dict, set]:
    """Hold brand-new channels in quarantine until they stayed healthy N days.

    The state file records the first day each identity was seen healthy. A
    channel that is absent for a day loses its young streak (consecutive
    healthy days); established channels keep their history. Fail-open: with no
    usable state file every present channel counts as established, so a lost
    cache can never empty or shrink the playlist. Manual entries are never
    quarantined.
    """
    days = settings.new_channel_quarantine_days
    badge_days = settings.new_channel_badge_days
    if days <= 0:
        # Fully disabled: do not touch any state file (dry-run and
        # quarantine-off builds must stay byte-stable).
        return channels, {
            "enabled": False,
            "days": 0,
            "badge_days": badge_days,
            "pending": [],
            "admitted": [],
            "new": [],
        }, set()
    state_path = cache_dir / "channel-first-seen.json"
    raw = read_json(state_path)
    first_seen = (
        {k: v for k, v in raw.items() if isinstance(k, str) and isinstance(v, str)}
        if isinstance(raw, dict)
        else {}
    )
    have_state = bool(first_seen)
    old_iso = (today - timedelta(days=days + badge_days + 2)).isoformat()
    kept, pending, admitted, new_rows = [], [], [], []
    new_ids = set()
    for channel in channels:
        identity = channel.identity
        if getattr(channel, "manual", False):
            kept.append(channel)
            continue
        seen = first_seen.get(identity)
        if seen is None:
            if identity in old_ids or not have_state:
                # Established channel, or no usable state: fail open.
                seen = old_iso
            else:
                seen = today.isoformat()
            first_seen[identity] = seen
        try:
            age = (today - date.fromisoformat(seen)).days
        except ValueError:
            first_seen[identity] = old_iso
            age = days + badge_days + 2
        if days > 0 and age < days and identity not in old_ids and have_state:
            pending.append(
                {
                    "identity": identity,
                    "name": channel.name,
                    "first_seen": seen,
                    "days_left": days - age,
                }
            )
            continue
        kept.append(channel)
        if identity not in old_ids and have_state:
            if age >= days:
                admitted.append({"identity": identity, "name": channel.name, "first_seen": seen})
            if age < days + badge_days:
                new_ids.add(identity)
                new_rows.append({"identity": identity, "name": channel.name, "first_seen": seen})
    # A young channel that vanished today loses its streak (consecutive days).
    present = {channel.identity for channel in channels}
    for identity in list(first_seen):
        if identity in present or identity in old_ids:
            continue
        try:
            seen_date = date.fromisoformat(first_seen[identity])
        except ValueError:
            del first_seen[identity]
            continue
        if (today - seen_date).days < days + badge_days + 2:
            del first_seen[identity]
    if not dry_run:
        atomic_write(state_path, json_text(first_seen))
    report = {
        "enabled": days > 0,
        "days": days,
        "badge_days": badge_days,
        "pending": pending,
        "admitted": admitted,
        "new": new_rows,
    }
    return kept, report, new_ids


def annotate_flags(channels: list, results: dict) -> list:
    """Publish honest structured hints on each entry: x-drm, x-vod, x-geo, x-not24x7.

    Players ignore unknown attributes; the dashboard and the Windows and
    Android apps read them instead of scraping names or guessing from failures.
    """
    annotated = []
    for channel in channels:
        flags = name_flags(channel.name)
        result = results.get(channel.probe_key)
        if result is not None:
            if getattr(result, "drm", False):
                flags.add("drm")
            if getattr(result, "vod", False):
                flags.add("vod")
        for flag in sorted(flags):
            key = "x-" + ("not24x7" if flag == "not24x7" else flag)
            channel = channel.with_attribute(key, "1")
        annotated.append(channel)
    return annotated


def _attach_probe_referers(channels: list, results: dict) -> list:
    """Publish the Referer a probe needed (restricted-retry fallback) on the entry.

    Results stay keyed by the pre-attach probe_key; the new key is aliased so
    later lookups (profiles, playback, reports) keep resolving to the same
    ProbeResult.
    """
    attached = []
    for channel in channels:
        result = results.get(channel.probe_key)
        referer = result.referer if result else ""
        if not referer or "referer" in channel.headers or any(char in referer for char in "\r\n"):
            attached.append(channel)
            continue
        updated = replace(
            channel,
            ext=(*channel.ext, f"#EXTVLCOPT:http-referrer={referer}"),
        )
        results.setdefault(updated.probe_key, result)
        attached.append(updated)
    return attached


def guard_output(settings: Settings, old_count: int, new_count: int) -> None:
    if new_count < settings.min_channels:
        raise BuildError(
            f"Only {new_count} channels; minimum is {settings.min_channels}. Previous output preserved."
        )
    if old_count and (old_count - new_count) / old_count > settings.max_drop_ratio:
        raise BuildError(
            f"Channel count fell from {old_count} to {new_count}, exceeding the "
            f"{settings.max_drop_ratio:.0%} drop limit. Previous output preserved. "
            "Review the report/configuration before using --allow-large-drop."
        )


def _unavailable(
    channels: list[Channel], results: dict[str, ProbeResult], history: dict
) -> list[dict]:
    distinct = {}
    for channel in sorted(channels, key=lambda item: (item.name.casefold(), item.url)):
        distinct.setdefault(channel.probe_key, channel)
    return [
        {
            "name": channel.name,
            "url": channel.url,
            "status": results[key].status,
            "reason": results[key].reason,
            "last_success": history.get(key, {}).get("last_success"),
        }
        for key, channel in distinct.items()
        if results[key].status not in {"healthy", "unchecked"}
    ]


def _playback_phase(
    final: list[Channel],
    settings: Settings,
    playback_state: dict,
    watched: set[str],
    backup_by_id: dict[str, Channel],
    cache_dir: Path,
) -> tuple[dict, dict]:
    """Fresh background-prefetched samples win; otherwise sample inline.

    The workflow samples the previously published playlist in a background
    process while this build runs its health phase. When those samples are
    present and fresh they replace inline ffmpeg sampling entirely; every
    other case (disabled, missing, stale, broken or still-running prefetch
    after a bounded wait) falls back to the original inline behaviour.
    """
    if settings.playback.enabled:
        try:
            prefetched = consume_prefetch(cache_dir, final, playback_state)
        except (OSError, ValueError):
            prefetched = None
        if prefetched is not None:
            return prefetched
    return sample_channels(
        final,
        settings,
        playback_state,
        priority_ids=watched,
        alternatives=backup_by_id,
    )


def _quality_band(height: int) -> str:
    if height >= 1800:
        return "4K"
    if height >= 1000:
        return "FHD"
    if height >= 700:
        return "HD"
    return "SD"


_KNOWN_QUALITY = frozenset({"SD", "HD", "FHD", "4K"})


def _apply_playback_policy(
    final: list[Channel],
    state: dict,
    settings: Settings,
) -> tuple[list[Channel], list[dict], list[dict]]:
    """Fix claimed quality from decoded samples; quarantine persistently black links.

    A quarantine needs `playback.quarantine_after` consecutive hard decode
    failures (timeouts and anomalies do not count) and is capped per run so a
    bad playback night can never empty the playlist; any later decoded sample
    clears the streak and returns the channel automatically.
    """
    if not isinstance(state, dict) or not state:
        return final, [], []
    fixes: list[dict] = []
    strikes: list[tuple[int, str, dict]] = []
    reviewed: list[Channel] = []
    for channel in final:
        entry = state.get(channel.probe_key)
        entry = entry if isinstance(entry, dict) else {}
        height = entry.get("resolution")
        if entry.get("status") == "decoded" and type(height) is int and height > 0:
            want = _quality_band(height)
            have = str(channel.attrs.get("tvg-quality", "") or "")
            if have:
                if have.upper() in _KNOWN_QUALITY and have.upper() != want:
                    fixes.append(
                        {
                            "identity": channel.identity,
                            "name": channel.name[:120],
                            "before": have,
                            "after": want,
                            "height": height,
                        }
                    )
                    channel = channel.with_attribute("tvg-quality", want)
            else:
                channel = channel.with_attribute("tvg-quality", want)
        streak = entry.get("fail_streak")
        if type(streak) is int and streak >= settings.playback.quarantine_after:
            strikes.append(
                (
                    streak,
                    channel.probe_key,
                    {
                        "identity": channel.identity,
                        "name": channel.name[:120],
                        "fail_streak": streak,
                        "reason": str(entry.get("reason", ""))[:160],
                    },
                )
            )
        reviewed.append(channel)
    if not strikes:
        return reviewed, fixes, []
    strikes.sort(reverse=True)
    drop = {key for _, key, _ in strikes[: max(0, settings.playback.quarantine_max)]}
    kept = [channel for channel in reviewed if channel.probe_key not in drop]
    quarantined = [row for _, key, row in strikes if key in drop]
    return kept, fixes, quarantined


def _at_risk_rows(final: list[Channel], results: dict[str, ProbeResult], history: dict) -> dict:
    """Published links that are failing right now, before the drop threshold."""
    rows = []
    for channel in final:
        result = results.get(channel.probe_key)
        if result is None or result.status in {"healthy", "unchecked"}:
            continue
        prior = history.get(channel.probe_key, {})
        streak = prior.get("consecutive_failures", 0) if isinstance(prior, dict) else 0
        rows.append(
            {
                "name": channel.name[:100],
                "status": result.status,
                "reason": result.reason[:140],
                "consecutive_failures": streak if type(streak) is int else 0,
            }
        )
    if not rows:
        return {}
    rows.sort(key=lambda row: (-row["consecutive_failures"], row["name"].casefold()))
    return {"count": len(rows), "channels": rows[:15]}


def _read_text(path: Path) -> str:
    return path.read_text(encoding="utf-8") if path.exists() else ""


def _build(
    settings: Settings,
    output_dir: Path,
    input_dir: Path,
    cache_dir: Path,
    dry_run: bool,
    runtime: dict,
    split_map: dict[str, set[str]] | None,
) -> dict:
    stage_started = time.monotonic()
    timings = runtime.setdefault("stage_seconds", {})

    def checkpoint(name):
        nonlocal stage_started
        now = time.monotonic()
        timings[name] = round(now - stage_started, 3)
        stage_started = now
        print(f"Stage {name}: {timings[name]:.3f}s", flush=True)

    overrides = load_overrides(input_dir / settings.overrides_file)
    excludes = load_excludes(input_dir / settings.exclude_file)
    favorites, profiles = load_personalization(settings, input_dir)
    important = load_watch_ids(input_dir / settings.personalization.important_file)
    watched = favorites | important
    old_text = _read_text(output_dir / "playlist.m3u")
    old_channels = parse(old_text)
    old_report = read_json(output_dir / "build_report.json")
    old_catalog_ids = {
        row.get("identity")
        for row in (old_report.get("channel_catalog") or [])
        if isinstance(row, dict)
    } - {None, ""}
    old_summary = read_json(output_dir / "build_summary.json")
    report_state = read_json(cache_dir / "report-state.json")
    state = read_json(cache_dir / "link-health.json")
    previous_history = state.get("links", {})
    previous_channels = state.get("channels", {})
    if not isinstance(previous_history, dict):
        previous_history = {}
    if not isinstance(previous_channels, dict):
        previous_channels = {}
    # Seed identities from legacy published M3Us as well as the new cache.
    # Otherwise a channel removed on the very first v2 build would later be
    # mislabeled new when it returned, despite having been published before.
    for channel in old_channels:
        prior_link = previous_history.get(channel.probe_key, {})
        old_status = (
            prior_link.get("status", "unchecked") if isinstance(prior_link, dict) else "unchecked"
        )
        previous_channels[channel.identity] = {
            "last_seen": runtime["generated_at"],
            "status": old_status,
            "probe_key": channel.probe_key,
        }
    prune_state = load_source_prune_state(cache_dir)
    today = date.fromisoformat(str(runtime["generated_at"])[:10])
    skipped_source_urls, restored_sources = prune_skip_urls(prune_state, settings, today)
    sources = budget.stage_call(
        "sources", 600, fetch_sources, settings, cache_dir, skipped_source_urls
    )
    runtime["sources"] = [
        dict(url=item.source.url, status=item.status, error=item.error) for item in sources
    ]
    for item in sources:
        print(
            f"Source [{item.status}]: {public_url(item.source.url)}"
            + (f" ({public_data(item.error)})" if item.error else "")
        )
    available = sum(item.status != "failed" for item in sources)
    if sources and available / len(sources) < settings.min_available_source_ratio:
        raise BuildError(
            f"Only {available}/{len(sources)} sources available (including valid caches). Previous output preserved."
        )

    checkpoint("sources")
    reference = budget.stage_call("metadata", 600, load_metadata, settings, cache_dir, input_dir)
    channels = []
    for item in sources:
        if item.text:
            channels.extend(
                prepare_channels(
                    item.text, item.source, settings, overrides, excludes, reference=reference
                )
            )
    manual_path = input_dir / settings.manual_file
    if manual_path.exists():
        manual = prepare_channels(
            manual_path.read_text(encoding="utf-8-sig"),
            Source(str(manual_path), allow_unknown_country=True),
            settings,
            overrides,
            excludes,
            manual=True,
            reference=reference,
        )
        print(f"Manual: {len(manual)} candidates")
        channels.extend(manual)
    metadata_report = reference.summary(channels)
    runtime["metadata"] = metadata_report
    current_ids = {channel.identity for channel in channels}
    previous = prepare_channels(
        old_text,
        Source("__previous__", allow_unknown_country=True),
        settings,
        overrides,
        excludes,
        reference=reference,
    )
    channels.extend(channel for channel in previous if channel.identity in current_ids)
    raw_ip_dropped = 0
    if settings.drop_raw_ip:
        kept = []
        for channel in channels:
            if not channel.manual and is_raw_ip_url(channel.request_url):
                raw_ip_dropped += 1
                continue
            kept.append(channel)
        channels = kept
        if previous and settings.drop_raw_ip:
            previous = [
                channel
                for channel in previous
                if channel.manual or not is_raw_ip_url(channel.request_url)
            ]
    if not channels:
        raise BuildError("No eligible channel candidates. Previous output preserved.")
    # iptv-org sync: remove channels confirmed closed upstream (never manual,
    # and fail-open if the data would empty the pool) and enrich missing logos.
    iptv_org_report, closed_ids, official_logos = sync_iptv_org(settings, cache_dir)
    if closed_ids and channels:
        kept, removed_closed = [], []
        for channel in channels:
            cid = (channel.channel_id or "").split("@", 1)[0].strip().casefold()
            if cid and cid in closed_ids and not channel.manual:
                removed_closed.append(
                    {
                        "identity": channel.identity,
                        "name": channel.name[:120],
                        "tvg_id": channel.channel_id,
                    }
                )
                continue
            kept.append(channel)
        if kept and removed_closed:
            channels = kept
            iptv_org_report["closed_removed"] = len(removed_closed)
            iptv_org_report["closed_removed_channels"] = removed_closed[:40]
    if official_logos and channels:
        enriched, logos_added = [], 0
        for channel in channels:
            existing = channel.attrs.get("tvg-logo", "")
            cid = (channel.channel_id or "").split("@", 1)[0].strip().casefold()
            logo = official_logos.get(cid) if cid else None
            if logo and (not existing or is_fallback_logo(existing)):
                enriched.append(channel.with_attribute("tvg-logo", logo))
                logos_added += 1
            else:
                enriched.append(channel)
        channels = enriched
        iptv_org_report["logos_added"] = logos_added
    checkpoint("metadata_classification")
    channels, epg_urls, epg_report, epg_status = budget.stage_call(
        "epg", 900, validate_epg, settings, channels, cache_dir, input_dir
    )
    runtime["epg"] = epg_report
    if epg_report.get("enabled"):
        persian_important = {
            channel.identity
            for channel in channels
            if channel.identity in important
            and (channel_language(channel) == "fa" or channel.group.startswith("فارسی"))
        }

        def important_epg_coverage(identities):
            present = identities & set(epg_status)
            covered = sum(epg_status.get(identity) == "covered" for identity in present)
            return {
                "configured": len(identities),
                "present": len(present),
                "covered": covered,
                "missing": len(present) - covered,
                "absent": len(identities) - len(present),
            }

        epg_report["important_coverage"] = important_epg_coverage(important)
        epg_report["important_persian_coverage"] = important_epg_coverage(persian_important)
    guide_header_url = settings.epg.header_url or (
        settings.epg_urls[0] if settings.epg_urls else (epg_urls[0] if epg_urls else "")
    )
    output_epg_urls = (guide_header_url,) if guide_header_url else ()
    checkpoint("epg")
    health_args = (channels, settings, previous_history)
    if watched:
        # Only pass the priority set when non-empty, so external callers and
        # test doubles with the classic 3-argument signature keep working.
        health_args = (*health_args, watched)
    results = budget.stage_call("health", 3600, check_candidates, *health_args)
    seg_enabled = bool(
        settings.check_links and settings.verify_selected_segments and not settings.check_segments
    )
    verified_keys: set[str] = set()
    seg_checked = seg_healthy = seg_failed = seg_replaced = 0
    history = update_history(results, previous_history, runtime["generated_at"])
    checkpoint("health")
    selection = select_channels(channels, results, history, previous, settings)
    if seg_enabled:
        initial_primary = {channel.identity: channel.probe_key for channel in selection.channels}
        for _ in range(3):
            updates = budget.stage_call(
                "segments",
                600,
                verify_segments,
                selection.channels,
                results,
                settings,
                verified_keys,
            )
            if not updates:
                break
            verified_keys.update(updates)
            seg_checked += len(updates)
            passed = sum(item.healthy for item in updates.values())
            seg_healthy += passed
            seg_failed += len(updates) - passed
            results.update(updates)
            history = update_history(results, previous_history, runtime["generated_at"])
            selection = select_channels(channels, results, history, previous, settings)
            if passed == len(updates):
                break
        seg_replaced = sum(
            1
            for channel in selection.channels
            if initial_primary.get(channel.identity)
            and initial_primary[channel.identity] != channel.probe_key
        )
    final = [
        safe for channel in selection.channels if (safe := public_channel(channel)) is not None
    ]
    repair_report: dict = {"enabled": False, "targets": 0}
    alternative_channels = []
    alternative_source_results = []
    suggestion_pool: list[Channel] = []
    alternative_pool = channels
    if settings.alternative_sources and final:
        alternative_source_results = budget.stage_call(
            "alternative_sources", 600, fetch_alternative_sources, settings, cache_dir
        )
        runtime["alternative_sources"] = [
            dict(
                url=public_url(item.source.url),
                status=item.status,
                error=public_data(item.error),
            )
            for item in alternative_source_results
        ]
        target_identities = {channel.identity for channel in final}
        # Prepared once without the identity filter: the filtered view feeds
        # candidate selection, the full view feeds cross-identity suggestions.
        for item in alternative_source_results:
            print(
                f"Alternative source [{item.status}]: {public_url(item.source.url)}"
                + (f" ({public_data(item.error)})" if item.error else "")
            )
            if item.text:
                prepared = prepare_channels(
                    item.text,
                    item.source,
                    settings,
                    overrides,
                    excludes,
                    reference=reference,
                )
                suggestion_pool.extend(prepared)
                alternative_channels.extend(
                    channel for channel in prepared if channel.identity in target_identities
                )
        primary_urls = {channel.request_url for channel in final}
        unique_alternatives = {}
        for channel in alternative_channels:
            if channel.request_url not in primary_urls and exportable_channel(channel):
                unique_alternatives.setdefault(channel.probe_key, channel)
        alternative_channels = list(unique_alternatives.values())
        pending_alternatives = [
            channel for channel in alternative_channels if channel.probe_key not in results
        ]
        if pending_alternatives:
            alternative_results = budget.stage_call(
                "alternative_health",
                1800,
                check_candidates,
                pending_alternatives,
                settings,
                previous_history,
            )
            results.update(alternative_results)
            history = update_history(results, previous_history, runtime["generated_at"])
        alternative_pool = [*channels, *alternative_channels]
    # Bounded repair of watched/Persian channels that selection dropped or kept
    # only through the grace window; adopted links pass the normal health gate.
    # Runs after alternative sources are prepared so fresh candidate URLs from
    # those feeds are part of the search space.
    if settings.repair_watched and settings.check_links:
        repair_target_ids = repair_targets(watched, final, previous, results)
        if repair_target_ids:
            ready_candidates, pending_candidates = collect_repair_candidates(
                repair_target_ids,
                previous,
                [*channels, *suggestion_pool],
                results,
                {channel.request_url for channel in final},
                settings,
            )
            if pending_candidates:
                repair_results = budget.stage_call(
                    "repair_health",
                    900,
                    check_candidates,
                    pending_candidates,
                    settings,
                    previous_history,
                )
                results.update(repair_results)
                history = update_history(results, previous_history, runtime["generated_at"])
            repaired_channels, repair_report = apply_repairs(
                repair_target_ids,
                previous,
                [*ready_candidates, *pending_candidates],
                results,
                settings,
            )
            if repaired_channels:
                repaired_by_identity = {channel.identity: channel for channel in repaired_channels}
                merged_final = []
                for channel in final:
                    replacement = repaired_by_identity.pop(channel.identity, None)
                    merged_final.append(replacement if replacement is not None else channel)
                merged_final.extend(repaired_by_identity.values())
                order = {group: index for index, group in enumerate(ORDER)}
                final = sorted(
                    merged_final,
                    key=lambda channel: (
                        order.get(channel.group, len(order)),
                        channel.name.casefold(),
                        channel.url,
                    ),
                )
        else:
            repair_report = {
                "enabled": True,
                "targets": 0,
                "repaired_count": 0,
                "still_missing_count": 0,
            }
    runtime["watched_repair"] = repair_report
    # Health-gated http -> https upgrade for published channels; failures keep
    # the original URL and are cached like any other observation.
    upgrade_report: dict = {"enabled": False, "upgraded": 0}
    if settings.upgrade_https and settings.check_links:
        planned_upgrades, http_count = plan_upgrades(
            final, results, previous_history, watched
        )
        if planned_upgrades:
            upgrade_results = budget.stage_call(
                "https_upgrade_health",
                900,
                check_candidates,
                planned_upgrades,
                settings,
                previous_history,
            )
            results.update(upgrade_results)
            history = update_history(results, previous_history, runtime["generated_at"])
        final, upgraded_items = apply_upgrades(final, results)
        order = {group: index for index, group in enumerate(ORDER)}
        final = sorted(
            final,
            key=lambda channel: (
                order.get(channel.group, len(order)),
                channel.name.casefold(),
                channel.url,
            ),
        )
        upgrade_report = {
            "enabled": True,
            "http_channels": http_count,
            "probed": len(planned_upgrades),
            "upgraded": len(upgraded_items),
            "upgraded_detail": upgraded_items[:100],
        }
    runtime["https_upgrade"] = upgrade_report
    alternative_entries, alternative_report = manual_alternatives(
        alternative_pool, final, results, history, settings, select_channels
    )
    if seg_enabled:
        primary_keys = {channel.probe_key for channel in final}
        for _ in range(2):
            alt_only = [
                channel for channel in alternative_entries if channel.probe_key not in primary_keys
            ]
            updates = budget.stage_call(
                "alternative_segments",
                600,
                verify_segments,
                alt_only,
                results,
                settings,
                verified_keys,
            )
            if not updates:
                break
            verified_keys.update(updates)
            seg_checked += len(updates)
            passed = sum(item.healthy for item in updates.values())
            seg_healthy += passed
            seg_failed += len(updates) - passed
            results.update(updates)
            history = update_history(results, previous_history, runtime["generated_at"])
            alternative_entries, alternative_report = manual_alternatives(
                alternative_pool, final, results, history, settings, select_channels
            )
            if passed == len(updates):
                break
    alternative_suggestions: dict = {}
    if settings.alternative_sources:
        alternative_report.update(
            {
                "candidate_sources_fetched": len(alternative_source_results),
                "candidate_channels": len(alternative_channels),
                "candidate_links_checked": sum(
                    results[channel.probe_key].status != "unchecked"
                    and not results[channel.probe_key].cached
                    for channel in alternative_channels
                ),
                "candidate_links_healthy": sum(
                    results[channel.probe_key].healthy for channel in alternative_channels
                ),
            }
        )
        if alternative_report.get("missing_no_candidate"):
            alternative_suggestions = suggest_alternatives(
                final,
                results,
                [*channels, *suggestion_pool],
                {channel.request_url for channel in final},
                settings,
            )
    final = _attach_probe_referers(final, results)
    alternative_entries = _attach_probe_referers(alternative_entries, results)
    final = [
        safe for channel in ensure_logos(final) if (safe := public_channel(channel)) is not None
    ]
    final, quarantine_report, new_channel_ids = apply_new_channel_quarantine(
        final,
        settings,
        cache_dir,
        old_catalog_ids,
        today,
        dry_run=dry_run,
    )
    if new_channel_ids:
        final = [
            ch.with_attribute("x-new", "1") if ch.identity in new_channel_ids else ch
            for ch in final
        ]
    final, claimed_quality_fixes = fix_name_quality_claims(
        final, results, settings.fix_claimed_quality
    )
    final = annotate_flags(final, results)
    final = disambiguate_names(final)
    final = assign_channel_numbers(final, set(favorites))
    chno_by_identity = {
        ch.identity: ch.attrs["tvg-chno"] for ch in final if ch.attrs.get("tvg-chno")
    }
    alternative_entries = ensure_logos(
        [
            ch.with_attribute("tvg-chno", chno_by_identity[ch.identity])
            if ch.identity in chno_by_identity
            else ch
            for ch in alternative_entries
        ]
    )
    real_logo_by_id = {
        channel.identity: channel.attrs["tvg-logo"]
        for channel in final
        if channel.attrs.get("tvg-logo")
    }
    channels_with_logos = ensure_logos(
        [
            channel.with_attribute("tvg-logo", real_logo_by_id[channel.identity])
            if (
                not channel.attrs.get("tvg-logo")
                or is_fallback_logo(channel.attrs.get("tvg-logo", ""))
            )
            and channel.identity in real_logo_by_id
            else channel
            for channel in channels
        ]
    )
    segment_report = (
        {
            "enabled": True,
            "segment_probe_bytes": settings.segment_probe_bytes,
            "checked": seg_checked,
            "healthy": seg_healthy,
            "failed": seg_failed,
            "replaced": seg_replaced,
        }
        if seg_enabled
        else {"enabled": False}
    )
    failures = _unavailable(channels, results, history)
    changes = channel_changes(old_channels, final, results, previous_history, previous_channels)
    if epg_report["enabled"]:
        if old_report.get("channel_catalog"):
            old_epg = {
                row.get("identity"): row.get("epg")
                for row in old_report.get("channel_catalog", [])
                if isinstance(row, dict)
            }
        elif isinstance(report_state.get("epg"), dict):
            old_epg = report_state["epg"]
        else:
            old_epg = {}
        changes["epg_gained"] = [
            {"identity": channel.identity, "name": channel.name}
            for channel in final
            if old_epg.get(channel.identity)
            in {"missing_id", "no_id", "no_programmes", "stale", "future"}
            and epg_status.get(channel.identity) == "covered"
        ]
        missing_by_id = {
            item["identity"]: item
            for item in epg_report["missing_channels"]
            if isinstance(item, dict) and "identity" in item
        }
        final_missing = []
        for channel in final:
            st = epg_status.get(channel.identity, "missing_id" if channel.channel_id else "no_id")
            if st == "covered":
                continue
            existing = missing_by_id.get(channel.identity)
            if existing is not None:
                final_missing.append(existing)
            else:
                final_missing.append(
                    {
                        "identity": channel.identity,
                        "name": channel.name,
                        "id": channel.channel_id,
                        "target": "",
                        "status": st,
                    }
                )
        epg_report["missing_channels"] = final_missing
        epg_report["missing"] = len(final_missing)
        epg_report["covered"] = len(final) - len(final_missing)
        epg_report["rewritten_ids"] = sum(
            bool(channel.attrs.get("x-original-tvg-id")) for channel in final
        )
    source_scores = score_sources(channels, results, final, runtime["sources"])
    source_prune_report = apply_source_prune(
        source_scores, prune_state, settings, skipped_source_urls, restored_sources, today
    )
    if settings.auto_prune_sources and not dry_run:
        atomic_write(cache_dir / "source-prune.json", json_text(prune_state))
    catalog_rows = _catalog(final, results, epg_status, runtime["generated_at"], history)
    for row in catalog_rows:
        if row.get("identity") in new_channel_ids:
            row["new"] = True
    persian_total = persian_covered = 0
    for row in catalog_rows:
        grp = str(row.get("group", ""))
        if grp.startswith("فارسی") or grp == "اخبار - فارسی":
            persian_total += 1
            if row.get("epg") == "covered":
                persian_covered += 1
    canonical_result_keys = {channel.probe_key for channel in channels}
    canonical_results = [results[key] for key in canonical_result_keys]
    health_counts = dict(sorted(Counter(result.status for result in canonical_results).items()))
    prev_trend = read_json(cache_dir / "trend-history.json")
    trend_history = update_trend_history(
        prev_trend,
        generated_at=runtime["generated_at"],
        channels=len(final),
        healthy=health_counts.get("healthy", 0),
        unavailable=len(failures),
        epg_covered=epg_report.get("covered", 0) if isinstance(epg_report, dict) else 0,
        persian_covered=persian_covered,
        persian_total=persian_total,
    )
    report = {
        "alternatives": alternative_report,
        "watched_repair": repair_report,
        "watched_removed": [
            item for item in changes["removed_channels"] if item.get("identity") in watched
        ],
        "https_upgrade": upgrade_report,
        "raw_ip": {
            "published": sum(1 for channel in final if is_raw_ip_url(channel.request_url)),
            "published_http": sum(
                1
                for channel in final
                if is_raw_ip_url(channel.request_url)
                and channel.request_url.lower().startswith("http://")
            ),
            "dropped_by_setting": raw_ip_dropped,
        },
        "alternative_suggestions": alternative_suggestions,
        "segment_verification": segment_report,
        "schema_version": 2,
        "dashboard_revision": dashboard_revision() if settings.dashboard else "",
        "generated_at": runtime["generated_at"],
        "channels": len(final),
        "previous_channels": len(old_channels),
        "previous_unique_identities": len({channel.identity for channel in old_channels}),
        "watched_failures": watched_failures(
            channels,
            results,
            history,
            watched,
            None,
            max(2, settings.failure_threshold),
        ),
        "fresh_healthy_watched": sorted(
            {
                channel.identity
                for channel in channels
                if channel.identity in watched
                and results[channel.probe_key].healthy
                and not results[channel.probe_key].cached
            }
        ),
        "groups": dict(Counter(channel.group for channel in final)),
        "checked_links": sum(
            result.status != "unchecked" and not result.cached for result in canonical_results
        ),
        "cached_links": sum(result.cached and result.healthy for result in canonical_results),
        "cached_dead_links": sum(
            result.cached and not result.healthy for result in canonical_results
        ),
        "health": health_counts,
        "retained_unverified": selection.retained_unverified,
        "sources": runtime["sources"],
        "source_scores": source_scores,
        "source_prune": source_prune_report,
        "trend_history": trend_history,
        "unavailable_links": failures,
        "changes": changes,
        "added": len(changes["added_channels"]),
        "removed": len(changes["removed_channels"]),
        "changed_urls": len(changes["url_changes"]),
        "recovered": len(changes["recovered_channels"]),
        "returned_unverified": len(changes["returned_unverified_channels"]),
        "upgraded": sum(item["direction"] == "up" for item in changes["quality_changes"]),
        "downgraded": sum(item["direction"] == "down" for item in changes["quality_changes"]),
        "metadata": metadata_report,
        "epg": epg_report,
        "channel_catalog": catalog_rows,
        "quarantine": quarantine_report,
        "watch_guard": read_watch_guard_report(cache_dir),
        "dead_backoff": dead_backoff_summary(history, settings, datetime.now(timezone.utc)),
        "claimed_quality_fixed": len(claimed_quality_fixes),
        "iptv_org": iptv_org_report,
        "claimed_quality_fixes": claimed_quality_fixes[:60],
    }
    if settings.alternative_sources:
        report["alternative_sources"] = runtime.get("alternative_sources", [])
    report = public_data(report)
    runtime.update(report)
    guard_output(settings, len(old_channels), len(final))
    playback_state = read_json(cache_dir / "playback.json")
    primary_keys = {ch.identity: ch.probe_key for ch in final}
    backup_by_id = {}
    for entry in alternative_entries:
        if entry.identity not in backup_by_id and entry.probe_key != primary_keys.get(
            entry.identity
        ):
            backup_by_id[entry.identity] = entry
    checkpoint("selection_segments")
    playback, next_playback_state = budget.stage_call(
        "playback",
        600,
        _playback_phase,
        final,
        settings,
        playback_state,
        watched,
        backup_by_id,
        cache_dir,
    )
    report["category_changes"] = category_changes(old_channels, final)
    report["playback"] = playback
    profile_results = dict(results)
    playback_fps: dict[str, float] = {}
    if isinstance(next_playback_state, dict) and next_playback_state:
        probe_by_id = {ch.identity: next_playback_state.get(ch.probe_key) for ch in final}
        for row in report.get("channel_catalog", []):
            if not isinstance(row, dict):
                continue
            pb_item = probe_by_id.get(row.get("identity", ""))
            if not isinstance(pb_item, dict):
                continue
            pb_res = pb_item.get("resolution")
            if (not row.get("resolution")) and type(pb_res) is int and pb_res > 0:
                row["resolution"] = pb_res
            pb_br = pb_item.get("bitrate")
            if (not row.get("bitrate")) and type(pb_br) is int and pb_br > 0:
                row["bitrate"] = pb_br
                row["bitrate_source"] = "ffprobe"
        for probe_key, pb_item in next_playback_state.items():
            if not isinstance(pb_item, dict):
                continue
            fps_val = pb_item.get("fps")
            if isinstance(fps_val, (int, float)) and type(fps_val) is not bool and fps_val > 0:
                playback_fps[probe_key] = float(fps_val)
            existing = profile_results.get(probe_key)
            if existing is None or not existing.healthy:
                continue
            new_res = existing.resolution
            pb_res = pb_item.get("resolution")
            if not new_res and type(pb_res) is int and pb_res > 0:
                new_res = pb_res
            new_br = existing.bitrate
            new_src = existing.bitrate_source
            pb_br = pb_item.get("bitrate")
            if not new_br and type(pb_br) is int and pb_br > 0:
                new_br = pb_br
                new_src = "ffprobe"
            if new_res != existing.resolution or new_br != existing.bitrate:
                profile_results[probe_key] = replace(
                    existing,
                    resolution=new_res,
                    bitrate=new_br,
                    bitrate_source=new_src,
                )
    checkpoint("playback")
    # Post-playback policy: quality corrections and quarantine reshape `final`
    # before any output renders, so guard/report/EPG counts are reconciled here.
    final, quality_fixes, quarantined = _apply_playback_policy(final, next_playback_state, settings)
    if quality_fixes:
        report["playback"]["quality_fixes"] = len(quality_fixes)
        report["playback"]["quality_fixes_detail"] = quality_fixes[:40]
    if quarantined:
        guard_output(settings, len(old_channels), len(final))
        report["quarantined"] = len(quarantined)
        report.setdefault("changes", {})["quarantined_channels"] = quarantined
        report["channels"] = len(final)
        report["groups"] = dict(Counter(channel.group for channel in final))
        surviving = {channel.identity for channel in final}
        removed_ids = {row["identity"] for row in quarantined} - surviving
        status_by_identity = {
            row.get("identity"): row.get("epg")
            for row in report.get("channel_catalog", [])
            if isinstance(row, dict) and row.get("identity") in removed_ids
        }
        removed_covered = sum(1 for status in status_by_identity.values() if status == "covered")
        removed_missing = len(status_by_identity) - removed_covered
        report["channel_catalog"] = [
            row
            for row in report.get("channel_catalog", [])
            if not isinstance(row, dict) or row.get("identity") not in removed_ids
        ]
        epg_fix = report.get("epg")
        if isinstance(epg_fix, dict) and epg_fix.get("enabled"):
            epg_fix["covered"] = max(0, int(epg_fix.get("covered", 0)) - removed_covered)
            epg_fix["missing"] = max(0, int(epg_fix.get("missing", 0)) - removed_missing)
            if isinstance(epg_fix.get("missing_channels"), list):
                epg_fix["missing_channels"] = [
                    row
                    for row in epg_fix["missing_channels"]
                    if not isinstance(row, dict) or row.get("identity") not in removed_ids
                ]
        report["category_changes"] = category_changes(old_channels, final)
        persian_total = persian_covered = 0
        for row in report.get("channel_catalog", []):
            if not isinstance(row, dict):
                continue
            grp = str(row.get("group", ""))
            if grp.startswith("فارسی") or grp == "اخبار - فارسی":
                persian_total += 1
                if row.get("epg") == "covered":
                    persian_covered += 1
        trend_history = update_trend_history(
            prev_trend,
            generated_at=runtime["generated_at"],
            channels=len(final),
            healthy=health_counts.get("healthy", 0),
            unavailable=len(failures),
            epg_covered=epg_report.get("covered", 0) if isinstance(epg_report, dict) else 0,
            persian_covered=persian_covered,
            persian_total=persian_total,
        )
        report["trend_history"] = trend_history
    # Uptime aggregate, stable list, and the first-strike early warning.
    uptimes = {
        channel.identity: uptime(history.get(channel.probe_key, {}), runtime["generated_at"])
        for channel in final
    }
    observed = [
        item
        for item in uptimes.values()
        if item.get("percent") is not None and item.get("observed_days", 0) >= 7
    ]
    if observed:
        report["uptime"] = {
            "average": round(sum(item["percent"] for item in observed) / len(observed)),
            "observed_channels": len(observed),
            "days_min": 7,
        }
    stable_channels = [
        channel
        for channel in final
        if (item := uptimes.get(channel.identity, {})).get("percent") is not None
        and item["percent"] >= 90
        and item.get("observed_days", 0) >= 7
        and results[channel.probe_key].healthy
    ]
    report["stable"] = {
        "channels": len(stable_channels),
        "uptime_min": 90,
        "days_min": 7,
    }
    risk = _at_risk_rows(final, results, history)
    if risk:
        report["at_risk"] = risk
    geo_data = read_json(output_dir / "geo_report.json")
    if isinstance(geo_data.get("summary"), dict):
        report["geo_probe"] = geo_data["summary"]
    personal_outputs, personal_report = personalized_outputs(
        settings,
        channels_with_logos,
        final,
        profile_results,
        history,
        previous,
        favorites,
        profiles,
        output_epg_urls,
        select_channels,
        playback_fps=playback_fps or None,
        compatibility_header=True,
    )
    old_personalization = old_report.get("personalization", {})
    old_managed = (
        old_personalization.get("managed_files") if isinstance(old_personalization, dict) else None
    )
    if not isinstance(old_managed, list):
        cached_managed = report_state.get("managed_files")
        summary_managed = (
            old_summary.get("personalization", {}).get("managed_files")
            if isinstance(old_summary.get("personalization"), dict)
            else None
        )
        old_managed = (
            cached_managed
            if isinstance(cached_managed, list)
            else (summary_managed if isinstance(summary_managed, list) else [])
        )
    managed = {
        name
        for name in old_managed
        if isinstance(name, str) and re.fullmatch(r"profile-[a-z0-9][a-z0-9-]{0,39}\.m3u", name)
    }
    managed.update(name for name in personal_outputs if name.startswith("profile-"))
    personal_report["managed_files"] = sorted(managed)
    for name in managed:
        personal_outputs.setdefault(
            name, render_m3u([], output_epg_urls, compatibility_header=True)
        )
    report["personalization"] = personal_report
    report["editor"] = editor_manifest(
        channels_with_logos, profile_results, history, epg_urls, favorites, profiles
    )
    report = public_data(report)
    runtime.update(report)
    outputs = {
        "playlist.m3u": render_m3u(final, output_epg_urls, compatibility_header=True),
        ALTERNATIVES_FILE: render_m3u(
            alternative_entries, output_epg_urls, compatibility_header=True
        ),
        **personal_outputs,
    }
    checkpoint("profiles")
    validate_output(outputs[ALTERNATIVES_FILE], len(alternative_entries))
    validate_output(outputs["playlist.m3u"], len(final))
    outputs["playlist-stable.m3u"] = render_m3u(
        stable_channels, output_epg_urls, compatibility_header=True
    )
    validate_output(outputs["playlist-stable.m3u"], len(stable_channels))
    for filename, groups in (SPLIT if split_map is None else split_map).items():
        subset = [channel for channel in final if channel.group in groups]
        outputs[filename] = render_m3u(subset, output_epg_urls, compatibility_header=True)
        validate_output(outputs[filename], len(subset))
    outputs["dead_links.txt"] = _dead_text(report["unavailable_links"], geo_data)
    content_changed = any(_read_text(output_dir / name) != text for name, text in outputs.items())
    current_digest = _stable_digest(report)
    if old_report:
        report_changed = _stable_report(old_report) != _stable_report(report)
    else:
        prior_digest = report_state.get("stable_sha256", "")
        report_changed = not (isinstance(prior_digest, str) and prior_digest == current_digest)
    meaningful_change = (
        content_changed
        or report_changed
        or not (output_dir / "build_stats.txt").exists()
        or not (output_dir / "build_summary.json").exists()
    )
    report_missing = not (output_dir / "build_report.json").exists()
    dashboard_missing = settings.dashboard and not (output_dir / "index.html").exists()
    if meaningful_change:
        outputs["build_report.json"] = compact_json_text(report)
        outputs["build_summary.json"] = compact_json_text(summary_report(report))
        outputs["build_stats.txt"] = _stats_text(report)
        if settings.dashboard:
            outputs["index.html"] = render_dashboard(report)
    elif report_missing or dashboard_missing:
        # Regenerate untracked local/Pages report files on a fresh checkout
        # without touching committed summary/stats or faking a publication date.
        prior_stamp = (
            old_summary.get("generated_at")
            if isinstance(old_summary.get("generated_at"), str) and old_summary.get("generated_at")
            else report["generated_at"]
        )
        hydrated = {**report, "generated_at": prior_stamp}
        if report_missing:
            outputs["build_report.json"] = compact_json_text(hydrated)
        if dashboard_missing:
            outputs["index.html"] = render_dashboard(hydrated)
    main_changed = outputs["playlist.m3u"] != old_text
    if settings.save_backup and main_changed and valid_source(old_text):
        outputs["playlist-backup.m3u"] = old_text
    verify_files({name: text for name, text in outputs.items() if name != "playlist-backup.m3u"})
    checkpoint("validation_render")
    budget.check()
    if dry_run:
        runtime["status"] = "dry_run"
        runtime["changed_files"] = [
            name for name, text in outputs.items() if _read_text(output_dir / name) != text
        ]
    else:
        if settings.save_backup and main_changed and valid_source(old_text):
            archive_playlist(cache_dir / "backups", old_text, settings.backup_keep)
        changed = publish_files(output_dir, outputs)
        archive_release(output_dir)
        checkpoint("publication")
        runtime["changed_files"] = changed
        runtime["status"] = "published" if (changed and meaningful_change) else "unchanged"
        atomic_write(
            cache_dir / "report-state.json",
            compact_json_text(
                {
                    "schema_version": 1,
                    "stable_sha256": current_digest,
                    "managed_files": personal_report["managed_files"],
                    "epg": {
                        row["identity"]: row["epg"]
                        for row in report.get("channel_catalog", [])
                        if isinstance(row, dict) and "identity" in row and "epg" in row
                    },
                }
            ),
        )
        atomic_write(
            cache_dir / "link-health.json",
            compact_json_text(
                {
                    "schema_version": 3,
                    "links": history,
                    "channels": remember_channels(
                        previous_channels, final, results, runtime["generated_at"]
                    ),
                }
            ),
        )
        if settings.playback.enabled:
            atomic_write(cache_dir / "playback.json", json_text(next_playback_state))
        atomic_write(
            cache_dir / "trend-history.json",
            compact_json_text({"schema_version": 1, "points": trend_history}),
        )
    print(_stats_text(report), end="")
    print(f"Build status: {runtime['status']}")
    return runtime


def run_build(
    settings: Settings,
    output_dir: Path,
    input_dir: Path | None = None,
    dry_run: bool = False,
    *,
    mode: str = "normal",
    split_map: dict[str, set[str]] | None = None,
) -> dict:
    output_dir = output_dir.resolve()
    input_dir = (input_dir or output_dir).resolve()
    cache_dir = output_dir / settings.cache_dir
    runtime = {
        "generated_at": datetime.now(timezone.utc).isoformat(),
        "status": "running",
        "mode": mode,
    }
    with build_lock(output_dir), budget.build_budget(settings.budget) as meter:
        try:
            return _build(settings, output_dir, input_dir, cache_dir, dry_run, runtime, split_map)
        except Exception as error:
            runtime.update(
                status="blocked"
                if isinstance(error, (BuildError, budget.BudgetExceeded))
                else "failed",
                error=str(error),
            )
            if isinstance(error, budget.BudgetExceeded):
                raise BuildError(str(error)) from error
            raise
        finally:
            runtime["budget"] = meter.summary()
            atomic_write(cache_dir / "last_run.json", compact_json_text(public_data(runtime)))
