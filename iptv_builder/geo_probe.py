"""Multi-runner re-probe of restricted links to separate geo blocks from deaths.

GitHub-hosted runners sit in different regions, so a link that answers `403`
to one runner but plays from another is region-blocked, not dead. The merged
`geo_report.json` is committed by the workflow and read by the builder to
label `dead_links.txt` entries as `geo_blocked` instead of plain `restricted`.
"""

from __future__ import annotations

import argparse
import json
import sys
from datetime import datetime, timezone
from pathlib import Path

from .config import Settings, load_settings
from .health import check_candidates
from .m3u import Channel
from .storage import compact_json_text

RESTRICTED_STATUSES = frozenset({"restricted"})
DEFAULT_LIMIT = 600


def parse_dead_links(text: str) -> list[dict]:
    """Extract restricted entries from a `dead_links.txt` document."""
    entries: list[dict] = []
    lines = [line.rstrip("\r") for line in text.splitlines()]
    index = 0
    while index < len(lines):
        name = lines[index].strip()
        if not name or name.startswith("#"):
            index += 1
            continue
        if index + 2 >= len(lines):
            break
        url = lines[index + 1].strip()
        status_line = lines[index + 2].strip()
        status, _, reason = status_line.partition(": ")
        if url.startswith(("http://", "https://")) and status in RESTRICTED_STATUSES:
            entries.append({"name": name, "url": url, "reason": reason.strip()})
        index += 4 if index + 3 < len(lines) and not lines[index + 3].strip() else 3
        while index < len(lines) and not lines[index].strip():
            index += 1
    return entries


def _channel_for(entry: dict) -> Channel:
    name = entry.get("name") or "restricted link"
    name = name.replace('"', "'").replace("\n", " ").replace("\r", " ")
    return Channel((f'#EXTINF:-1,{name}',), entry["url"], "geo_probe", True)


def run_probe(
    entries: list[dict], settings: Settings, runner: str, limit: int
) -> dict:
    """Probe up to `limit` restricted URLs and return a runner result file."""
    selected = entries[: max(0, limit)]
    results = check_candidates(
        [_channel_for(entry) for entry in selected], settings, None
    )
    by_url = {}
    for entry in selected:
        channel = _channel_for(entry)
        result = results.get(channel.probe_key)
        if result is None:
            continue
        by_url[entry["url"]] = {"status": result.status, "reason": result.reason}
    return {
        "schema_version": 1,
        "runner": runner,
        "generated_at": datetime.now(timezone.utc).isoformat(),
        "probed": len(by_url),
        "results": by_url,
    }


def merge_results(files: list[dict], generated_at: str | None = None) -> dict:
    """Combine per-runner probe files into the committed geo report.

    Only URLs that are healthy on at least one runner and blocked on another
    are stored in full; boring "blocked everywhere" links stay counts.
    """
    runners = sorted(
        {str(item.get("runner", "")) for item in files if item.get("runner")}
    )
    statuses: dict[str, dict[str, str]] = {}
    for item in files:
        runner = str(item.get("runner", "")) or "unknown"
        results = item.get("results")
        if not isinstance(results, dict):
            continue
        for url, result in results.items():
            if not isinstance(result, dict):
                continue
            statuses.setdefault(str(url), {})[runner] = str(result.get("status", ""))
    urls: dict[str, dict] = {}
    blocked_everywhere = healthy_everywhere = 0
    for url, per_runner in statuses.items():
        healthy_from = sorted(
            runner for runner, status in per_runner.items() if status == "healthy"
        )
        blocked_from = sorted(
            runner for runner, status in per_runner.items() if status != "healthy"
        )
        if healthy_from and blocked_from:
            urls[url] = {"healthy_from": healthy_from, "blocked_from": blocked_from}
        elif healthy_from:
            healthy_everywhere += 1
        elif blocked_from:
            blocked_everywhere += 1
    return {
        "schema_version": 1,
        "generated_at": generated_at or datetime.now(timezone.utc).isoformat(),
        "runners": runners,
        "urls": dict(sorted(urls.items())),
        "summary": {
            "checked": len(statuses),
            "geo_blocked": len(urls),
            "blocked_everywhere": blocked_everywhere,
            "healthy_everywhere": healthy_everywhere,
        },
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        prog="python -m iptv_builder.geo_probe",
        description="Probe restricted links from this runner or merge runner reports.",
    )
    sub = parser.add_subparsers(dest="command", required=True)
    probe_cmd = sub.add_parser("probe", help="probe restricted links on this runner")
    probe_cmd.add_argument("--runner", required=True, help="runner label (os name)")
    probe_cmd.add_argument("--out", required=True, help="output JSON path")
    probe_cmd.add_argument("--limit", type=int, default=DEFAULT_LIMIT)
    probe_cmd.add_argument("--config", default="config.json")
    probe_cmd.add_argument("--dead-links", default="dead_links.txt")
    merge_cmd = sub.add_parser("merge", help="merge per-runner probe files")
    merge_cmd.add_argument("files", nargs="+", help="probe output JSON files")
    merge_cmd.add_argument("--out", required=True, help="output geo_report.json path")
    args = parser.parse_args(argv)

    if args.command == "probe":
        path = Path(args.dead_links)
        if not path.is_file():
            print(f"No {args.dead_links} to probe.", file=sys.stderr)
            return 0
        config = Path(args.config)
        settings = load_settings(config) if config.is_file() else Settings()
        entries = parse_dead_links(path.read_text(encoding="utf-8"))
        payload = run_probe(entries, settings, args.runner, args.limit)
        Path(args.out).write_text(compact_json_text(payload), encoding="utf-8")
        print(
            f"Probed {payload['probed']} restricted links as {args.runner}; "
            f"healthy: {sum(1 for r in payload['results'].values() if r['status'] == 'healthy')}"
        )
        return 0

    loaded = []
    for name in args.files:
        try:
            value = json.loads(Path(name).read_text(encoding="utf-8"))
        except (OSError, ValueError) as error:
            print(f"Cannot read {name}: {error}", file=sys.stderr)
            return 1
        if isinstance(value, dict):
            loaded.append(value)
    if not loaded:
        print("No runner results to merge.", file=sys.stderr)
        return 1
    report = merge_results(loaded)
    Path(args.out).write_text(compact_json_text(report), encoding="utf-8")
    print(f"Merged {report['summary']['checked']} URLs -> {args.out}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
