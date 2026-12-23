"""Audit configured EPG sources against published build reports.

Read-only helper that turns the per-guide ``status``/``channels``/``covered``
counters already published in ``build_summary.json`` into an actionable table:

    python -m tools.epg_source_audit                       # latest report
    python -m tools.epg_source_audit --history 5           # + git history
    python -m tools.epg_source_audit --report indian/build_summary.json

A source is flagged PRUNE when it failed or returned zero covered channels in
every examined run; flagging never edits configuration — pruning stays a
reviewed change to config.json / iptv_builder/project_epg.py.
"""

import argparse
import json
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent


def load_guides(report_path: Path) -> tuple[str, list[dict]]:
    data = json.loads(report_path.read_text(encoding="utf-8"))
    epg = data.get("epg", {}) if isinstance(data, dict) else {}
    guides = epg.get("guides", []) if isinstance(epg, dict) else []
    generated = data.get("generated_at", "") if isinstance(data, dict) else ""
    return generated, [g for g in guides if isinstance(g, dict)]


def historical_guides(report: str, count: int) -> list[tuple[str, list[dict]]]:
    """Guides from up to `count` previous commits of the same report file."""
    try:
        commits = subprocess.run(
            ["git", "log", "--format=%h", "-n", str(count), "--", report],
            capture_output=True,
            text=True,
            cwd=ROOT,
            check=True,
        ).stdout.split()
    except (OSError, subprocess.CalledProcessError):
        return []
    history = []
    for commit in commits:
        try:
            raw = subprocess.run(
                ["git", "show", f"{commit}:{report}"],
                capture_output=True,
                text=True,
                cwd=ROOT,
                check=True,
            ).stdout
            data = json.loads(raw)
        except (OSError, subprocess.CalledProcessError, ValueError):
            continue
        epg = data.get("epg", {}) if isinstance(data, dict) else {}
        guides = epg.get("guides", []) if isinstance(epg, dict) else []
        history.append((commit, [g for g in guides if isinstance(g, dict)]))
    return history


def guide_verdict(runs: list[dict]) -> str:
    statuses = [run.get("status") for run in runs]
    if all(status == "failed" for status in statuses):
        return "failed"
    if all(not run.get("covered", 0) for run in runs if run.get("status") != "failed"):
        if any(status != "failed" for status in statuses):
            return "zero-covered"
    return "ok"


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Audit EPG guide sources")
    parser.add_argument("--report", default="build_summary.json")
    parser.add_argument(
        "--history",
        type=int,
        default=0,
        help="also examine N previous committed versions of the report",
    )
    args = parser.parse_args(argv)
    report_path = (ROOT / args.report) if not Path(args.report).is_absolute() else Path(args.report)
    if not report_path.exists():
        print(f"Report not found: {report_path}", file=sys.stderr)
        return 1
    generated, guides = load_guides(report_path)
    print(f"# EPG source audit — {args.report} ({generated or 'unknown time'})")
    print(f"{len(guides)} configured guides\n")
    print(f"{'status':>8} {'channels':>9} {'covered':>8}  url")
    by_url: dict[str, dict] = {}
    for guide in sorted(guides, key=lambda g: (g.get("status") == "failed", g.get("covered", 0))):
        print(
            f"{guide.get('status', '?'):>8} {guide.get('channels', 0):>9} "
            f"{guide.get('covered', 0):>8}  {guide.get('url', '')}"
        )
        by_url[guide.get("url", "")] = guide

    history = []
    if args.history > 0:
        history = historical_guides(args.report, args.history)
        print(f"\n# Cross-run evidence ({len(history)} previous reports)")
    flagged = []
    for url, guide in by_url.items():
        runs = [guide] + [
            next((g for g in past if g.get("url") == url), {}) for _commit, past in history
        ]
        runs = [run for run in runs if run]
        verdict = guide_verdict(runs)
        if verdict != "ok":
            flagged.append((verdict, url, len(runs)))
    print()
    if not flagged:
        print("No failing or zero-covered sources in the examined runs.")
    else:
        print("Prune candidates (failed or zero covered channels in every examined run):")
        for verdict, url, seen in flagged:
            print(f"  [{verdict} in {seen} run(s)] {url}")
        print(
            "\nRemove reviewed URLs from config.json epg_urls and "
            "iptv_builder/project_epg.py SOURCES; re-adding a URL later restores it."
        )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
