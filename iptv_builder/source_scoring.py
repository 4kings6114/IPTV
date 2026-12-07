"""Deterministic per-source health/uniqueness scoring and bounded build trend history."""

from collections import defaultdict
from urllib.parse import urlsplit


def _short_label(url: str) -> str:
    if not url:
        return "unknown"
    parsed = urlsplit(url)
    host = parsed.netloc or ""
    path = parsed.path.strip("/")
    if not host:
        return url[:48]
    tail = "/".join(path.split("/")[-2:]) if path else ""
    return f"{host}/{tail}" if tail else host


def score_sources(
    channels: list,
    results: dict,
    selected: list,
    source_rows: list[dict],
) -> list[dict]:
    """Score each configured source by link health ratio, primary wins, and unique healthy channels.

    `unique_healthy` counts channel identities whose *only* healthy stream across the
    entire candidate pool came from this source — ensuring pruning never silently drops
    sole-source live channels.
    """
    status_by_url: dict[str, str] = {}
    order: list[str] = []
    for row in source_rows or []:
        if not isinstance(row, dict):
            continue
        url = str(row.get("url", "") or "")
        if not url:
            continue
        status_by_url[url] = str(row.get("status", "unknown"))
        if url not in order:
            order.append(url)

    parsed_count: dict[str, int] = defaultdict(int)
    healthy_count: dict[str, int] = defaultdict(int)
    failed_count: dict[str, int] = defaultdict(int)
    unchecked_count: dict[str, int] = defaultdict(int)
    healthy_sources_by_identity: dict[str, set[str]] = defaultdict(set)

    for ch in channels:
        src = str(getattr(ch, "source", "") or "")
        if not src or src.startswith("__"):
            continue
        if src not in status_by_url:
            status_by_url[src] = "local"
            order.append(src)
        parsed_count[src] += 1
        res = results.get(ch.probe_key)
        if res is None or res.status == "unchecked":
            unchecked_count[src] += 1
        elif res.healthy:
            healthy_count[src] += 1
            healthy_sources_by_identity[ch.identity].add(src)
        else:
            failed_count[src] += 1

    unique_healthy: dict[str, int] = defaultdict(int)
    for srcs in healthy_sources_by_identity.values():
        if len(srcs) == 1:
            sole = next(iter(srcs))
            unique_healthy[sole] += 1

    primary_selected: dict[str, int] = defaultdict(int)
    for ch in selected:
        src = str(getattr(ch, "source", "") or "")
        if src and not src.startswith("__"):
            primary_selected[src] += 1

    scored: list[dict] = []
    for url in order:
        status = status_by_url.get(url, "unknown")
        parsed = parsed_count.get(url, 0)
        healthy = healthy_count.get(url, 0)
        failed = failed_count.get(url, 0)
        checked = healthy + failed
        uniq = unique_healthy.get(url, 0)
        primary = primary_selected.get(url, 0)
        ratio = round(healthy / checked, 4) if checked > 0 else (1.0 if status == "local" else 0.0)

        if status not in {"fresh", "cached", "local"} and parsed == 0:
            score = 0
            rec = "prune-candidate"
        elif checked == 0:
            score = 50 if parsed > 0 else 0
            rec = "keep" if parsed > 0 else "watch"
        else:
            # 60 pts health ratio + 25 pts unique contribution + 15 pts primary selection ratio.
            uniq_bonus = min(1.0, uniq / max(1, min(parsed, 20)))
            primary_ratio = min(1.0, primary / max(1, parsed))
            score = round(60.0 * ratio + 25.0 * uniq_bonus + 15.0 * primary_ratio)
            if uniq == 0 and healthy == 0 and checked >= 5:
                rec = "prune-candidate"
            elif uniq == 0 and ratio < 0.25 and checked >= 10:
                rec = "prune-candidate"
            elif ratio < 0.50 and uniq < 3 and checked >= 5:
                rec = "watch"
            else:
                rec = "keep"

        scored.append(
            {
                "url": url,
                "label": _short_label(url),
                "status": status,
                "parsed": parsed,
                "healthy": healthy,
                "failed": failed,
                "unchecked": unchecked_count.get(url, 0),
                "primary": primary,
                "unique_healthy": uniq,
                "health_ratio": ratio,
                "score": int(max(0, min(100, score))),
                "recommendation": rec,
            }
        )

    scored.sort(key=lambda item: (-item["score"], -item["unique_healthy"], item["url"]))
    return scored


def summarize_source_scores(scored: list[dict], *, limit: int = 60) -> dict:
    """Compact source score summary safe for `build_summary.json` and dashboard."""
    items = [row for row in (scored or []) if isinstance(row, dict)][:limit]
    prune = [row for row in items if row.get("recommendation") == "prune-candidate"]
    watch = [row for row in items if row.get("recommendation") == "watch"]
    return {
        "total": len(items),
        "keep": len(items) - len(prune) - len(watch),
        "watch": len(watch),
        "prune_candidates": len(prune),
        "items": [
            {
                "label": row.get("label", ""),
                "url": row.get("url", ""),
                "status": row.get("status", ""),
                "parsed": row.get("parsed", 0),
                "healthy": row.get("healthy", 0),
                "failed": row.get("failed", 0),
                "primary": row.get("primary", 0),
                "unique_healthy": row.get("unique_healthy", 0),
                "score": row.get("score", 0),
                "recommendation": row.get("recommendation", "keep"),
            }
            for row in items
        ],
    }


def update_trend_history(
    previous: list | dict | None,
    *,
    generated_at: str,
    channels: int,
    healthy: int,
    unavailable: int,
    epg_covered: int,
    persian_covered: int = 0,
    persian_total: int = 0,
    max_entries: int = 30,
) -> list[dict]:
    """Append or replace today's UTC snapshot and bound the trend series to `max_entries`."""
    entries: list[dict] = []
    raw_list = previous.get("points", []) if isinstance(previous, dict) else (previous or [])
    if isinstance(raw_list, list):
        for item in raw_list:
            if not isinstance(item, dict) or not isinstance(item.get("date"), str):
                continue
            entries.append(
                {
                    "date": item["date"][:10],
                    "channels": int(item.get("channels", 0) or 0),
                    "healthy": int(item.get("healthy", 0) or 0),
                    "unavailable": int(item.get("unavailable", 0) or 0),
                    "epg_covered": int(item.get("epg_covered", 0) or 0),
                    "persian_covered": int(item.get("persian_covered", 0) or 0),
                    "persian_total": int(item.get("persian_total", 0) or 0),
                }
            )
    day = (generated_at or "")[:10]
    if len(day) == 10 and day[4] == "-" and day[7] == "-":
        point = {
            "date": day,
            "channels": int(channels),
            "healthy": int(healthy),
            "unavailable": int(unavailable),
            "epg_covered": int(epg_covered),
            "persian_covered": int(persian_covered),
            "persian_total": int(persian_total),
        }
        by_day = {item["date"]: item for item in entries}
        by_day[day] = point
        entries = [by_day[key] for key in sorted(by_day)]
    return entries[-max(1, int(max_entries)) :]
