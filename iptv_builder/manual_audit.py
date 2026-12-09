"""Read-only maintenance audit for manual.m3u.

Never modifies manual.m3u or deletes links automatically. Separates likely dead
streams (HTTP 404/410, invalid payload) from restricted responses (HTTP 401/403/451)
that may simply be geo-blocked or header-sensitive from CI runners.
"""

from __future__ import annotations

import argparse
import json
import sys
from collections import Counter
from pathlib import Path

from .m3u import Channel, parse
from .storage import read_json

_RESTRICTED_REASONS = frozenset({"HTTP 401", "HTTP 403", "HTTP 451"})
_LIKELY_DEAD_REASONS = frozenset({"HTTP 404", "HTTP 410"})


def _parse_dead_links(path: Path) -> dict[str, tuple[str, str]]:
    """Parse dead_links.txt 4-line blocks (name, url, 'status: reason', last_success)."""
    entries: dict[str, tuple[str, str]] = {}
    if not path.is_file() or path.is_symlink():
        return entries
    lines = path.read_text("utf-8", errors="replace").splitlines()
    idx = 0
    while idx < len(lines):
        line = lines[idx].strip()
        if line.startswith(("http://", "https://")) and idx + 1 < len(lines):
            status_line = lines[idx + 1].strip()
            if ": " in status_line and not status_line.startswith("last_success:"):
                status, _, reason = status_line.partition(": ")
                request_url = line.split("|", 1)[0].strip()
                entries[request_url] = (status.strip(), reason.strip())
                idx += 2
                continue
        idx += 1
    return entries


def _classify_failure(status: str, reason: str) -> str:
    if status == "restricted" or reason in _RESTRICTED_REASONS:
        return "restricted"
    if status == "invalid":
        return "likely_dead"
    if status == "http_error" and (
        reason in _LIKELY_DEAD_REASONS or reason.endswith(("HTTP 404", "HTTP 410"))
    ):
        return "likely_dead"
    return "transient"


def _load_channels(path: Path) -> list[Channel]:
    if not path.is_file() or path.is_symlink():
        return []
    return parse(path.read_text("utf-8", errors="replace"), source=str(path), manual=True)


def audit_manual(
    manual_path: Path,
    playlist_path: Path | None = None,
    alternatives_path: Path | None = None,
    history_path: Path | None = None,
    dead_path: Path | None = None,
    min_failures: int = 3,
) -> dict:
    """Return a read-only JSON-serializable audit summary for manual_path."""
    entries = _load_channels(manual_path)
    primary_urls = {c.request_url for c in _load_channels(playlist_path)} if playlist_path else set()
    alt_urls = (
        {c.request_url for c in _load_channels(alternatives_path)} - primary_urls
        if alternatives_path
        else set()
    )
    history = read_json(history_path, {}) if history_path and history_path.is_file() else {}
    if not isinstance(history, dict):
        history = {}
    dead_map = _parse_dead_links(dead_path) if dead_path else {}

    seen_urls: Counter[str] = Counter()
    duplicates: list[dict] = []
    missing_tvg_id: list[dict] = []
    buckets: dict[str, list[dict]] = {
        "likely_dead": [],
        "restricted": [],
        "transient": [],
    }
    active_primary = 0
    active_alternative = 0
    standby = 0

    for index, item in enumerate(entries, start=1):
        url = item.request_url
        seen_urls[url] += 1
        record = {
            "index": index,
            "name": item.name,
            "tvg_id": item.attrs.get("tvg-id", ""),
            "group": item.group,
            "url": url,
        }
        if seen_urls[url] > 1:
            duplicates.append(record)
        if not record["tvg_id"]:
            missing_tvg_id.append(record)
        if url in primary_urls:
            active_primary += 1
            continue
        if url in alt_urls:
            active_alternative += 1
            continue

        hist = history.get(item.probe_key)
        status = ""
        reason = ""
        failures = 0
        if isinstance(hist, dict) and hist.get("status") not in {None, "", "healthy", "unchecked"}:
            status = str(hist.get("status", ""))
            reason = str(hist.get("reason", ""))
            raw_fail = hist.get("consecutive_failures", 0)
            failures = raw_fail if type(raw_fail) is int and raw_fail >= 0 else 0
        elif url in dead_map:
            status, reason = dead_map[url]
            failures = 1

        if status:
            category = _classify_failure(status, reason)
            buckets[category].append(
                {
                    **record,
                    "status": status,
                    "reason": reason,
                    "consecutive_failures": failures,
                    "meets_min_failures": failures >= min_failures,
                }
            )
        else:
            standby += 1

    reason_counts = Counter(
        row["reason"] or row["status"]
        for rows in buckets.values()
        for row in rows
    )
    return {
        "manual_file": str(manual_path),
        "total_entries": len(entries),
        "unique_urls": len(seen_urls),
        "active_primary": active_primary,
        "active_alternative": active_alternative,
        "standby": standby,
        "duplicate_count": len(duplicates),
        "missing_tvg_id_count": len(missing_tvg_id),
        "min_failures": min_failures,
        "failing_counts": {key: len(rows) for key, rows in buckets.items()},
        "top_failure_reasons": dict(reason_counts.most_common(12)),
        "likely_dead": buckets["likely_dead"],
        "restricted": buckets["restricted"],
        "transient": buckets["transient"],
        "duplicates": duplicates,
        "missing_tvg_id": missing_tvg_id,
    }


def format_report(audit: dict, limit: int = 25) -> str:
    """Format a concise human-readable audit summary."""
    counts = audit["failing_counts"]
    lines = [
        f"Manual audit (read-only): {audit['manual_file']}",
        (
            f"Total: {audit['total_entries']} | Unique URLs: {audit['unique_urls']} | "
            f"Active primary: {audit['active_primary']} | Active alt: {audit['active_alternative']} | "
            f"Standby: {audit['standby']}"
        ),
        (
            f"Duplicates: {audit['duplicate_count']} | Missing tvg-id: {audit['missing_tvg_id_count']}"
        ),
        (
            f"Failing -> likely dead (404/410/invalid): {counts['likely_dead']} | "
            f"restricted/geo (401/403/451, do NOT auto-delete): {counts['restricted']} | "
            f"transient (timeout/network/5xx): {counts['transient']}"
        ),
    ]
    if audit["top_failure_reasons"]:
        top = ", ".join(f"{reason}={count}" for reason, count in audit["top_failure_reasons"].items())
        lines.append(f"Top reasons: {top}")
    if audit["likely_dead"]:
        lines.append("")
        lines.append(f"Review candidates (likely dead, showing up to {limit}):")
        for row in audit["likely_dead"][:limit]:
            fail_note = f" (x{row['consecutive_failures']})" if row["consecutive_failures"] > 1 else ""
            lines.append(f"  #{row['index']:>4} [{row['reason'] or row['status']}]{fail_note} {row['name']} | {row['url']}")
    return "\n".join(lines) + "\n"


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Read-only maintenance audit for manual.m3u")
    parser.add_argument("--manual", type=Path, default=Path("manual.m3u"))
    parser.add_argument("--playlist", type=Path, default=Path("playlist.m3u"))
    parser.add_argument("--alternatives", type=Path, default=Path("playlist-alternatives.m3u"))
    parser.add_argument("--history", type=Path, default=Path(".cache/iptv/link-health.json"))
    parser.add_argument("--dead", type=Path, default=Path("dead_links.txt"))
    parser.add_argument("--min-failures", type=int, default=3)
    parser.add_argument("--limit", type=int, default=25)
    parser.add_argument("--json", action="store_true", help="Emit full JSON audit report")
    args = parser.parse_args(argv)
    if not args.manual.is_file():
        print(f"Manual playlist not found: {args.manual}", file=sys.stderr)
        return 1
    result = audit_manual(
        manual_path=args.manual,
        playlist_path=args.playlist,
        alternatives_path=args.alternatives,
        history_path=args.history,
        dead_path=args.dead,
        min_failures=max(1, args.min_failures),
    )
    if args.json:
        print(json.dumps(result, ensure_ascii=False, indent=2))
    else:
        sys.stdout.write(format_report(result, limit=max(1, args.limit)))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
