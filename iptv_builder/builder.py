"""Build orchestration: collect -> probe alternatives -> guard -> publish."""

import hashlib
import re
from collections import Counter
from copy import deepcopy
from dataclasses import asdict, replace
from datetime import datetime, timedelta, timezone
from pathlib import Path

from . import budget
from .alerts import load_watch_ids, watched_failures
from .alternatives import ALTERNATIVES_FILE, manual_alternatives
from .catalog import ORDER, SPLIT
from .changes import channel_changes, remember_channels
from .classification import load_excludes, load_overrides, prepare_channels
from .config import Settings, Source
from .dashboard import dashboard_revision, render_dashboard
from .epg import validate_epg
from .health import ProbeResult, check_candidates, verify_segments
from .icons import ensure_logos, is_fallback_logo
from .m3u import Channel, parse, render_m3u, res_of, valid_source, validate_output
from .metadata import load_metadata
from .personalization import (
    channel_language,
    editor_manifest,
    load_personalization,
    personalized_outputs,
)
from .playback import sample_channels, summarize_playback
from .privacy import public_data, public_url
from .reliability import daily_observation, reliability
from .selection import (
    assign_channel_numbers,
    disambiguate_names,
    select_channels,
)
from .selection import (
    _PROTOCOL_COMPAT_RANK as _PROTOCOL_COMPAT_RANK,
)
from .selection import (
    _protocol_rank as _protocol_rank,
)
from .selection import (
    Selection as Selection,
)
from .sources import fetch_sources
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
        history[key] = {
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
    # Current requests first, then bounded recently absent alternatives.
    return dict(
        sorted(
            history.items(),
            key=lambda item: (item[0] in results, str(item[1].get("checked_at", ""))),
            reverse=True,
        )[:25000]
    )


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


def _dead_text(failures: list[dict]) -> str:
    lines = ["# Unavailable links (not necessarily dead)", f"# count: {len(failures)}", ""]
    for item in failures:
        lines.extend(
            (
                item["name"],
                item["url"],
                f"{item['status']}: {item['reason']}",
                f"last_success: {item['last_success'] or 'unknown'}",
                "",
            )
        )
    return "\n".join(lines) + "\n"


def _stable_digest(report: dict) -> str:
    return hashlib.sha256(compact_json_text(_stable_report(report)).encode("utf-8")).hexdigest()


def summary_report(report: dict) -> dict:
    """Compact public summary (~0.6 MB) suitable for Git tracking and local_bot."""
    profiles = {}
    raw_profiles = report.get("personalization", {}).get("profiles", {})
    if isinstance(raw_profiles, dict):
        for name, item in raw_profiles.items():
            if isinstance(item, dict) and isinstance(item.get("file"), str):
                profiles[name] = {"file": item["file"], "channels": item.get("channels", 0)}
    managed = report.get("personalization", {}).get("managed_files", [])
    changes_in = report.get("changes", {})
    changes_out = {}
    full_change_keys = {"added_channels", "removed_channels", "recovered_channels"}
    for key in (
        "added_channels",
        "removed_channels",
        "url_changes",
        "quality_changes",
        "recovered_channels",
    ):
        items = changes_in.get(key, []) if isinstance(changes_in, dict) else []
        selected = items if key in full_change_keys else items[:30]
        changes_out[key] = [
            {"name": row.get("name", "")} for row in selected if isinstance(row, dict)
        ]
    alt = report.get("alternatives", {})
    raw_sources = report.get("sources", [])
    src_list = raw_sources if isinstance(raw_sources, list) else []
    sources_summary = {
        "total": len(src_list),
        "fresh": sum(isinstance(s, dict) and s.get("status") == "fresh" for s in src_list),
        "cached": sum(isinstance(s, dict) and s.get("status") == "cached" for s in src_list),
        "failed": sum(
            isinstance(s, dict) and s.get("status") not in {"fresh", "cached"} for s in src_list
        ),
    }
    raw_epg = report.get("epg", {})
    if isinstance(raw_epg, dict) and raw_epg.get("enabled"):
        raw_guides = raw_epg.get("guides", [])
        guide_list = (
            [g for g in raw_guides if isinstance(g, dict)]
            if isinstance(raw_guides, list)
            else []
        )
        raw_missing = raw_epg.get("missing_channels", [])
        missing_list = (
            [m for m in raw_missing if isinstance(m, dict)]
            if isinstance(raw_missing, list)
            else []
        )
        no_id_count = sum(m.get("status") == "no_id" for m in missing_list)
        missing_id_count = sum(m.get("status") == "missing_id" for m in missing_list)
        suffix_counts: dict[str, int] = {}
        for m in missing_list:
            cid = str(m.get("id", "") or "").split("@", 1)[0]
            if "." in cid:
                sfx = cid.rsplit(".", 1)[-1].casefold()
                suffix_counts[sfx] = suffix_counts.get(sfx, 0) + 1
        top_missing_suffixes = dict(
            sorted(suffix_counts.items(), key=lambda kv: (-kv[1], kv[0]))[:15]
        )
        raw_catalog = report.get("channel_catalog", [])
        group_missing: dict[str, int] = {}
        persian_total = persian_covered = 0
        if isinstance(raw_catalog, list):
            for row in raw_catalog:
                if not isinstance(row, dict):
                    continue
                grp = str(row.get("group", ""))
                st = row.get("epg", "")
                if grp.startswith("فارسی") or grp == "اخبار - فارسی":
                    persian_total += 1
                    if st == "covered":
                        persian_covered += 1
                if st and st != "covered":
                    group_missing[grp] = group_missing.get(grp, 0) + 1
        top_missing_groups = dict(
            sorted(group_missing.items(), key=lambda kv: (-kv[1], kv[0]))[:10]
        )
        epg_summary = {
            "enabled": True,
            "covered": raw_epg.get("covered", 0),
            "missing": raw_epg.get("missing", 0),
            "no_id": no_id_count,
            "missing_id": missing_id_count,
            "persian_covered": persian_covered,
            "persian_total": persian_total,
            "missing_by_country": top_missing_suffixes,
            "missing_by_group": top_missing_groups,
            "rewritten_ids": raw_epg.get("rewritten_ids", 0),
            "guides_total": len(guide_list),
            "guides_fresh": sum(g.get("status") == "fresh" for g in guide_list),
            "guides_cached": sum(g.get("status") == "cached" for g in guide_list),
            "guides_failed": sum(g.get("status") not in {"fresh", "cached"} for g in guide_list),
            "guides": [
                {
                    "url": g.get("url", ""),
                    "status": g.get("status", ""),
                    "channels": g.get("channels", 0),
                    "covered": (
                        g["coverage"].get("covered", 0)
                        if isinstance(g.get("coverage"), dict)
                        else 0
                    ),
                }
                for g in guide_list
            ],
        }
    else:
        epg_summary = {"enabled": False}
    raw_playback = report.get("playback", {})
    if isinstance(raw_playback, dict) and raw_playback.get("enabled"):
        pb_samples = (
            raw_playback.get("samples", [])
            if isinstance(raw_playback.get("samples"), list)
            else []
        )
        pb_summary = (
            raw_playback.get("summary")
            if isinstance(raw_playback.get("summary"), dict)
            else summarize_playback(pb_samples)
        )
        pb_issues = []
        for item in pb_samples:
            if not isinstance(item, dict):
                continue
            st = item.get("status", "")
            anoms = item.get("anomalies") if isinstance(item.get("anomalies"), list) else []
            if st in {"failed", "timeout"} or anoms:
                issue_row = {
                    "identity": str(item.get("identity", "")),
                    "name": str(item.get("name", "")),
                    "status": str(st),
                }
                if anoms:
                    issue_row["anomalies"] = [str(a) for a in anoms[:6]]
                if type(item.get("issue_streak")) is int and item["issue_streak"] > 0:
                    issue_row["issue_streak"] = item["issue_streak"]
                if item.get("repeated_issue"):
                    issue_row["repeated_issue"] = True
                if isinstance(item.get("backup_status"), str) and item["backup_status"]:
                    issue_row["backup_status"] = item["backup_status"]
                pb_issues.append(issue_row)
                if len(pb_issues) >= 30:
                    break
        playback_summary = {
            "enabled": True,
            "sampled": raw_playback.get("sampled", len(pb_samples)),
            "total_channels": raw_playback.get("total_channels", report.get("channels", 0)),
            "summary": pb_summary,
            "issues": pb_issues,
        }
    else:
        playback_summary = {"enabled": False}
    unavail = report.get("unavailable_links", [])
    return {
        "schema_version": 1,
        "generated_at": report.get("generated_at", ""),
        "channels": report.get("channels", 0),
        "added": report.get("added", 0),
        "removed": report.get("removed", 0),
        "changed_urls": report.get("changed_urls", 0),
        "upgraded": report.get("upgraded", 0),
        "downgraded": report.get("downgraded", 0),
        "recovered": report.get("recovered", 0),
        "retained_unverified": report.get("retained_unverified", 0),
        "checked_links": report.get("checked_links", 0),
        "cached_links": report.get("cached_links", 0),
        "cached_dead_links": report.get("cached_dead_links", 0),
        "unavailable_count": len(unavail) if isinstance(unavail, list) else 0,
        "health": report.get("health", {}),
        "sources": sources_summary,
        "epg": epg_summary,
        "playback": playback_summary,
        "groups": report.get("groups", {}),
        "alternatives": {
            "channels_with_alternative": alt.get("channels_with_alternative", 0)
            if isinstance(alt, dict)
            else 0
        },
        "segment_verification": report.get("segment_verification", {"enabled": False}),
        "watched_failures": [
            {
                key: item.get(key, "")
                for key in ("identity", "name", "status", "reason")
            }
            for item in (report.get("watched_failures") or [])[:100]
            if isinstance(item, dict)
        ],
        "personalization": {
            "favorites": report.get("personalization", {}).get("favorites", 0),
            "managed_files": list(managed) if isinstance(managed, list) else [],
            "profiles": profiles,
        },
        "changes": changes_out,
        "channel_catalog": [
            {
                key: row.get(key, "")
                for key in ("name", "group", "identity", "status", "language")
            }
            for row in report.get("channel_catalog", [])
            if isinstance(row, dict)
        ],
    }


def _stats_text(report: dict) -> str:
    lines = [
        f"OK: {report['channels']} channels",
        f"Added: {report['added']} | Removed: {report['removed']} | Unavailable links: {len(report['unavailable_links'])}",
        f"URL changes: {report.get('changed_urls', 0)} | Quality up/down: {report.get('upgraded', 0)}/{report.get('downgraded', 0)} | Recovered: {report.get('recovered', 0)}",
        f"Checked now: {report['checked_links']} | Cached successes: {report.get('cached_links', 0)}"
        + (
            f" | Dead backoff: {report['cached_dead_links']}"
            if report.get("cached_dead_links")
            else ""
        ),
        f"Retained unverified: {report['retained_unverified']}",
        f"Channels with manual alternative: {report.get('alternatives', {}).get('channels_with_alternative', 0)}",
    ]
    epg = report.get("epg", {})
    if isinstance(epg, dict) and epg.get("enabled"):
        total = max(1, report.get("channels", 0))
        covered = epg.get("covered", 0)
        lines.append(
            f"EPG: {covered}/{report.get('channels', 0)} covered ({100.0 * covered / total:.1f}%)"
            f" | Missing: {epg.get('missing', 0)} | Rewritten IDs: {epg.get('rewritten_ids', 0)}"
        )
    pb = report.get("playback", {})
    if isinstance(pb, dict) and pb.get("enabled"):
        pb_sum = pb.get("summary")
        if not isinstance(pb_sum, dict):
            pb_sum = summarize_playback(pb.get("samples", []))
        anom_parts = [
            f"{k}={pb_sum.get(k, 0)}"
            for k in ("black", "frozen", "silent", "no_audio")
            if pb_sum.get(k, 0)
        ]
        anom_str = f" | Anomalies: {', '.join(anom_parts)}" if anom_parts else ""
        lines.append(
            f"Playback (ffmpeg): {pb_sum.get('decoded', 0)}/{pb.get('sampled', 0)} decoded"
            f" | Timeout: {pb_sum.get('timeout', 0)} | Failed: {pb_sum.get('failed', 0)}"
            f"{anom_str}"
        )
    known = [group for group in ORDER if group in report["groups"]]
    extra = sorted(set(report["groups"]) - set(known))
    lines.extend(f"  {group}: {report['groups'][group]}" for group in (*known, *extra))
    lines.append(f"Published: {report['generated_at']}")
    return "\n".join(lines) + "\n"


def _read_text(path: Path) -> str:
    return path.read_text(encoding="utf-8") if path.exists() else ""


def _catalog(channels, results, epg_status, now, history=None):
    return [
        {
            "identity": channel.identity,
            "chno": channel.attrs.get("tvg-chno", ""),
            "name": channel.name,
            "url": channel.url,
            "source": channel.source,
            "group": channel.group,
            "country": channel.attrs.get("tvg-country", ""),
            "language": channel_language(channel),
            "logo": channel.attrs.get("tvg-logo", ""),
            "resolution": results[channel.probe_key].resolution or res_of(channel.name),
            "bitrate": results[channel.probe_key].bitrate,
            "bitrate_source": results[channel.probe_key].bitrate_source,
            "protocol": results[channel.probe_key].protocol,
            "drm": results[channel.probe_key].drm,
            "vod": results[channel.probe_key].vod,
            "reliability": reliability((history or {}).get(channel.probe_key, {}), now),
            "status": results[channel.probe_key].status,
            "reason": results[channel.probe_key].reason,
            "cached": results[channel.probe_key].cached,
            "checked_at": (results[channel.probe_key].checked_at or now)
            if results[channel.probe_key].status != "unchecked"
            else None,
            "epg": epg_status.get(channel.identity, "unchecked"),
        }
        for channel in channels
    ]


def _stable_report(report: dict) -> dict:
    # Publication timestamps, per-run observation times and deltas must not
    # force daily Git commits when the underlying result is identical.
    excluded = {
        "generated_at",
        "added",
        "removed",
        "changed_urls",
        "upgraded",
        "downgraded",
        "recovered",
        "returned_unverified",
        "changes",
        "previous_channels",
        "previous_unique_identities",
        "watched_failures",
        "fresh_healthy_watched",
        "budget",
        "checked_links",
        "cached_links",
        "cached_dead_links",
        "segment_verification",
    }
    stable = deepcopy({key: value for key, value in report.items() if key not in excluded})
    for resources in (
        stable.get("sources", []),
        stable.get("metadata", {}).get("sources", []),
        stable.get("epg", {}).get("guides", []),
    ):
        for resource in resources:
            if resource.get("status") in {"fresh", "cached"}:
                resource["status"] = "available"
    for item in stable.get("unavailable_links", []):
        item.pop("last_success", None)
    stable["channel_catalog"] = [
        {
            key: (
                {k: v for k, v in value.items() if k != "observations"}
                if key == "reliability"
                else value
            )
            for key, value in item.items()
            if key not in {"checked_at", "cached"}
        }
        for item in report.get("channel_catalog", [])
    ]
    if isinstance(report.get("playback"), dict):
        stable["playback"] = {**report["playback"]}
        if "samples" in report["playback"]:
            stable["playback"]["samples"] = [
                {
                    key: value
                    for key, value in item.items()
                    if key not in {"checked_at", "probe_ms", "speed"}
                }
                for item in report["playback"]["samples"]
            ]
    return stable


def _build(
    settings: Settings,
    output_dir: Path,
    input_dir: Path,
    cache_dir: Path,
    dry_run: bool,
    runtime: dict,
) -> dict:
    overrides = load_overrides(input_dir / settings.overrides_file)
    excludes = load_excludes(input_dir / settings.exclude_file)
    favorites, profiles = load_personalization(settings, input_dir)
    watched = favorites | load_watch_ids(input_dir / settings.personalization.important_file)
    old_text = _read_text(output_dir / "playlist.m3u")
    old_channels = parse(old_text)
    old_report = read_json(output_dir / "build_report.json")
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
    sources = fetch_sources(settings, cache_dir)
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

    reference = load_metadata(settings, cache_dir, input_dir)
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
    if not channels:
        raise BuildError("No eligible channel candidates. Previous output preserved.")
    channels, epg_urls, epg_report, epg_status = validate_epg(
        settings, channels, cache_dir, input_dir
    )
    runtime["epg"] = epg_report
    results = check_candidates(channels, settings, previous_history)
    seg_enabled = bool(
        settings.check_links and settings.verify_selected_segments and not settings.check_segments
    )
    verified_keys: set[str] = set()
    seg_checked = seg_healthy = seg_failed = seg_replaced = 0
    history = update_history(results, previous_history, runtime["generated_at"])
    selection = select_channels(channels, results, history, previous, settings)
    if seg_enabled:
        initial_primary = {channel.identity: channel.probe_key for channel in selection.channels}
        for _ in range(3):
            updates = verify_segments(selection.channels, results, settings, verified_keys)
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
    final = selection.channels
    alternative_entries, alternative_report = manual_alternatives(
        channels, final, results, history, settings, select_channels
    )
    if seg_enabled:
        primary_keys = {channel.probe_key for channel in final}
        for _ in range(2):
            alt_only = [
                channel for channel in alternative_entries if channel.probe_key not in primary_keys
            ]
            updates = verify_segments(alt_only, results, settings, verified_keys)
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
                channels, final, results, history, settings, select_channels
            )
            if passed == len(updates):
                break
    final = ensure_logos(final)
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
    report = {
        "alternatives": alternative_report,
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
            result.status != "unchecked" and not result.cached for result in results.values()
        ),
        "cached_links": sum(result.cached and result.healthy for result in results.values()),
        "cached_dead_links": sum(
            result.cached and not result.healthy for result in results.values()
        ),
        "health": dict(sorted(Counter(result.status for result in results.values()).items())),
        "retained_unverified": selection.retained_unverified,
        "sources": runtime["sources"],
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
        "channel_catalog": _catalog(final, results, epg_status, runtime["generated_at"], history),
    }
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
    playback, next_playback_state = sample_channels(
        final,
        settings,
        playback_state,
        priority_ids=watched,
        alternatives=backup_by_id,
    )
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
    personal_outputs, personal_report = personalized_outputs(
        settings,
        channels_with_logos,
        final,
        profile_results,
        history,
        previous,
        favorites,
        profiles,
        epg_urls,
        select_channels,
        playback_fps=playback_fps or None,
    )
    old_personalization = old_report.get("personalization", {})
    old_managed = (
        old_personalization.get("managed_files")
        if isinstance(old_personalization, dict)
        else None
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
        personal_outputs.setdefault(name, render_m3u([], epg_urls))
    report["personalization"] = personal_report
    report["editor"] = editor_manifest(
        channels_with_logos, profile_results, history, epg_urls, favorites, profiles
    )
    report = public_data(report)
    runtime.update(report)
    outputs = {
        "playlist.m3u": render_m3u(final, epg_urls),
        ALTERNATIVES_FILE: render_m3u(alternative_entries, epg_urls),
        **personal_outputs,
    }
    validate_output(outputs[ALTERNATIVES_FILE], len(alternative_entries))
    validate_output(outputs["playlist.m3u"], len(final))
    for filename, groups in SPLIT.items():
        subset = [channel for channel in final if channel.group in groups]
        outputs[filename] = render_m3u(subset, epg_urls)
        validate_output(outputs[filename], len(subset))
    outputs["dead_links.txt"] = _dead_text(report["unavailable_links"])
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
    print(_stats_text(report), end="")
    print(f"Build status: {runtime['status']}")
    return runtime


def run_build(
    settings: Settings, output_dir: Path, input_dir: Path | None = None, dry_run: bool = False
) -> dict:
    output_dir = output_dir.resolve()
    input_dir = (input_dir or output_dir).resolve()
    cache_dir = output_dir / settings.cache_dir
    runtime = {"generated_at": datetime.now(timezone.utc).isoformat(), "status": "running"}
    with build_lock(output_dir), budget.build_budget(settings.budget) as meter:
        try:
            return _build(settings, output_dir, input_dir, cache_dir, dry_run, runtime)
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
