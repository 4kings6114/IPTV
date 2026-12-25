"""Report formatting, compact summary serialization, and deterministic stability digests.

Extracted from `iptv_builder/builder.py` to keep orchestration and report serialization cohesive.
"""

import hashlib
from copy import deepcopy

from .catalog import ORDER
from .m3u import name_flags, res_of
from .personalization import channel_language
from .playback import summarize_playback
from .reliability import best_hours, reliability, uptime
from .source_scoring import summarize_source_scores
from .storage import compact_json_text


def _dead_text(failures: list[dict], geo: dict | None = None) -> str:
    lines = ["# Unavailable links (not necessarily dead)", f"# count: {len(failures)}", ""]
    geo_urls = geo.get("urls") if isinstance(geo, dict) else None
    for item in failures:
        status_line = f"{item['status']}: {item['reason']}"
        entry = geo_urls.get(item["url"]) if isinstance(geo_urls, dict) else None
        healthy_from = entry.get("healthy_from") if isinstance(entry, dict) else None
        if healthy_from and item["status"] in {"restricted", "http_error"}:
            status_line = (
                f"geo_blocked: {item['reason']}"
                f" (healthy from: {', '.join(str(r) for r in healthy_from)})"
            )
        lines.extend(
            (
                item["name"],
                item["url"],
                status_line,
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
            "important_coverage": raw_epg.get("important_coverage", {}),
            "important_persian_coverage": raw_epg.get("important_persian_coverage", {}),
            "missing_by_country": top_missing_suffixes,
            "missing_by_group": top_missing_groups,
            "rewritten_ids": raw_epg.get("rewritten_ids", 0),
            "name_matched": raw_epg.get("name_matched", 0)
            if type(raw_epg.get("name_matched", 0)) is int
            else 0,
            "name_suggestions": len(raw_epg.get("name_suggestions"))
            if isinstance(raw_epg.get("name_suggestions"), list)
            else 0,
            "suggestions": (
                raw_epg.get("name_suggestions")[:40]
                if isinstance(raw_epg.get("name_suggestions"), list)
                else []
            ),
            "aliases": raw_epg.get("aliases")
            if isinstance(raw_epg.get("aliases"), dict)
            else {},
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
    out = {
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
            {key: item.get(key, "") for key in ("identity", "name", "status", "reason")}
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
    raw_scores = report.get("source_scores")
    if isinstance(raw_scores, list) and raw_scores:
        out["source_scores"] = summarize_source_scores(raw_scores)
    return out


def _stats_text(report: dict) -> str:
    lines = [
        f"OK: {report['channels']} channels",
        f"Added: {report['added']} | Removed: {report['removed']}"
        + (
            f" | Quarantined: {report['quarantined']}"
            if report.get("quarantined")
            else ""
        )
        + f" | Unavailable links: {len(report['unavailable_links'])}",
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
    raw_ip = report.get("raw_ip")
    if isinstance(raw_ip, dict) and (raw_ip.get("published") or raw_ip.get("dropped_by_setting")):
        lines.append(
            f"Raw-IP published: {raw_ip.get('published', 0)}"
            + (f" (http: {raw_ip['published_http']})" if raw_ip.get("published_http") else "")
            + (
                f" | dropped by setting: {raw_ip['dropped_by_setting']}"
                if raw_ip.get("dropped_by_setting")
                else ""
            )
        )
    geo = report.get("geo_probe")
    if isinstance(geo, dict) and geo.get("checked"):
        lines.append(
            f"Geo probe: {geo.get('checked', 0)} restricted links rechecked"
            f" | healthy from another region: {geo.get('geo_blocked', 0)}"
            f" | blocked everywhere: {geo.get('blocked_everywhere', 0)}"
        )
    alt = report.get("alternatives", {})
    if isinstance(alt, dict) and "channels_without_alternative" in alt:
        lines.append(
            f"Without alternative: {alt.get('channels_without_alternative', 0)}"
            f" (no candidate: {alt.get('missing_no_candidate', 0)}"
            f" | no healthy candidate: {alt.get('missing_no_healthy_candidate', 0)}"
            f" | candidate taken: {alt.get('missing_no_selectable_candidate', 0)}"
            f" | primary unhealthy: {alt.get('missing_primary_unhealthy', 0)})"
        )
    alt_sug = report.get("alternative_suggestions")
    if isinstance(alt_sug, dict) and alt_sug.get("count"):
        rows = alt_sug.get("suggestions")
        first = rows[0] if isinstance(rows, list) and rows and isinstance(rows[0], dict) else {}
        sample = (
            f" (e.g. {first.get('name', '')} → {first.get('suggested_url', '')})"
            if first
            else ""
        )
        lines.append(
            f"Alternative suggestions: {alt_sug.get('count', 0)} cross-identity"
            f" matches for manual review{sample}"
        )
    risk = report.get("at_risk")
    if isinstance(risk, dict) and risk.get("count"):
        rows = risk.get("channels") if isinstance(risk.get("channels"), list) else []
        names = ", ".join(
            f"{row.get('name', '')} ({row.get('status', '')})"
            for row in rows[:3]
            if isinstance(row, dict)
        )
        lines.append(
            f"At risk: {risk.get('count', 0)} published links failing now"
            + (f" — {names}" if names else "")
        )
    epg = report.get("epg", {})
    if isinstance(epg, dict) and epg.get("enabled"):
        total = max(1, report.get("channels", 0))
        covered = epg.get("covered", 0)
        lines.append(
            f"EPG: {covered}/{report.get('channels', 0)} covered ({100.0 * covered / total:.1f}%)"
            f" | Missing: {epg.get('missing', 0)} | Rewritten IDs: {epg.get('rewritten_ids', 0)}"
        )
        pending = epg.get("name_suggestions")
        if isinstance(pending, list) and pending:
            first = pending[0] if isinstance(pending[0], dict) else {}
            candidates = first.get("candidates")
            target = "|".join(str(c) for c in candidates[:2]) if isinstance(candidates, list) else ""
            lines.append(
                f"EPG suggestions: {len(pending)} pending manual aliases"
                + (f" (e.g. {first.get('name', '')} → {target})" if first else "")
            )
    scores = report.get("source_scores")
    if isinstance(scores, list) and scores:
        prune_n = sum(
            isinstance(s, dict) and s.get("recommendation") == "prune-candidate" for s in scores
        )
        watch_n = sum(isinstance(s, dict) and s.get("recommendation") == "watch" for s in scores)
        lines.append(
            f"Source scores: {len(scores)} evaluated | watch={watch_n} | prune-candidates={prune_n}"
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
            + (
                f" | Quality attrs fixed: {pb.get('quality_fixes', 0)}"
                if pb.get("quality_fixes")
                else ""
            )
        )
    up = report.get("uptime")
    if isinstance(up, dict) and up.get("average") is not None:
        lines.append(
            f"Uptime: avg {up.get('average')}% over {up.get('observed_channels', 0)}"
            f" channels with ≥{up.get('days_min', 7)} observed days"
        )
    stable = report.get("stable")
    if isinstance(stable, dict) and "channels" in stable:
        lines.append(
            f"Stable list: {stable.get('channels', 0)} channels"
            f" (uptime ≥{stable.get('uptime_min', 90)}% over ≥{stable.get('days_min', 7)} days)"
        )
    known = [group for group in ORDER if group in report["groups"]]
    extra = sorted(set(report["groups"]) - set(known))
    lines.extend(f"  {group}: {report['groups'][group]}" for group in (*known, *extra))
    lines.append(f"Published: {report['generated_at']}")
    return "\n".join(lines) + "\n"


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
            "geo_blocked": "geo" in name_flags(channel.name),
            "not_24x7": "not24x7" in name_flags(channel.name),
            "reliability": reliability((history or {}).get(channel.probe_key, {}), now),
            "uptime": uptime((history or {}).get(channel.probe_key, {}), now),
            "best_hours": best_hours((history or {}).get(channel.probe_key, {})),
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
        "trend_history",
    }
    stable = deepcopy({key: value for key, value in report.items() if key not in excluded})
    for resources in (
        stable.get("sources", []),
        stable.get("source_scores", []),
        stable.get("metadata", {}).get("sources", []),
        stable.get("epg", {}).get("guides", []),
    ):
        for resource in resources:
            if isinstance(resource, dict) and resource.get("status") in {"fresh", "cached"}:
                resource["status"] = "available"
    for item in stable.get("unavailable_links", []):
        item.pop("last_success", None)
    stable["channel_catalog"] = [
        {
            key: (
                {k: v for k, v in value.items() if k != "observations"}
                if key in {"reliability", "uptime"}
                else value
            )
            for key, value in item.items()
            if key not in {"checked_at", "cached", "best_hours"}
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
