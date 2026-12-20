"""Append per-run metrics, detect regressions, and send the weekly digest."""

from __future__ import annotations

import json
import os
import statistics
import sys
from datetime import datetime, timedelta, timezone
from pathlib import Path

from iptv_builder.telegram import send_message

HISTORY = Path(".cache/iptv/metrics-history.jsonl")
ALERT = Path(".cache/iptv/metrics-alert.txt")
LAST_RUN = Path(".cache/iptv/last_run.json")
MAX_ENTRIES = 120
DURATION_FACTOR = 1.3
EPG_DROP_POINTS = 10.0


def load_history(path: Path) -> list[dict]:
    entries = []
    if not path.is_file():
        return entries
    for line in path.read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if not line:
            continue
        try:
            value = json.loads(line)
        except ValueError:
            continue
        if isinstance(value, dict):
            entries.append(value)
    return entries[-MAX_ENTRIES:]


def entry_from_run(run: dict) -> dict | None:
    if run.get("status") not in {"published", "unchanged"}:
        return None
    epg = run.get("epg") if isinstance(run.get("epg"), dict) else {}
    total = run.get("channels") or 0
    covered = epg.get("covered") or 0
    stages = run.get("stage_seconds") if isinstance(run.get("stage_seconds"), dict) else {}
    return {
        "generated_at": run.get("generated_at"),
        "status": run.get("status"),
        "mode": run.get("mode"),
        "channels": total,
        "epg_pct": round(100.0 * covered / total, 1) if total and epg.get("enabled") else None,
        "unavailable": len(run.get("unavailable_links", []) or []),
        "duration": round(sum(float(v) for v in stages.values()), 1) if stages else None,
    }


def regressions(new: dict, history: list[dict]) -> list[str]:
    warnings = []
    same_mode = [
        item
        for item in history
        if item.get("mode") == new.get("mode")
        and isinstance(item.get("duration"), (int, float))
        and item["duration"] > 0
    ][-10:]
    duration = new.get("duration")
    if isinstance(duration, (int, float)) and same_mode:
        median = statistics.median(item["duration"] for item in same_mode)
        if median >= 60 and duration > DURATION_FACTOR * median:
            warnings.append(
                f"مدت build نسبت به میانگین {median:.0f}s به {duration:.0f}s رسید "
                f"({duration / median:.1f}×)."
            )
    previous_epg = [
        item for item in reversed(history) if isinstance(item.get("epg_pct"), (int, float))
    ]
    current_epg = new.get("epg_pct")
    if previous_epg and isinstance(current_epg, (int, float)):
        drop = previous_epg[0]["epg_pct"] - current_epg
        if drop >= EPG_DROP_POINTS:
            warnings.append(
                f"پوشش EPG از {previous_epg[0]['epg_pct']}٪ به {current_epg}٪ کاهش یافت."
            )
    return warnings


def record(root: Path) -> list[str]:
    run = {}
    path = root / LAST_RUN
    if path.is_file():
        try:
            run = json.loads(path.read_text(encoding="utf-8"))
        except ValueError:
            run = {}
    new = entry_from_run(run)
    history = load_history(root / HISTORY)
    alert_path = root / ALERT
    if not new or (history and history[-1].get("generated_at") == new.get("generated_at")):
        alert_path.unlink(missing_ok=True)
        return []
    warnings = regressions(new, history)
    if warnings:
        alert_path.write_text("\n".join(warnings) + "\n", encoding="utf-8")
        for warning in warnings:
            print(f"::warning::{warning}")
    else:
        alert_path.unlink(missing_ok=True)
    history.append(new)
    lines = [json.dumps(item, ensure_ascii=False, sort_keys=True) for item in history[-MAX_ENTRIES:]]
    history_path = root / HISTORY
    history_path.parent.mkdir(parents=True, exist_ok=True)
    history_path.write_text("\n".join(lines) + "\n", encoding="utf-8")
    return warnings


def _window(entries: list[dict], start: datetime, end: datetime) -> list[dict]:
    picked = []
    for item in entries:
        try:
            stamp = datetime.fromisoformat(str(item.get("generated_at")))
        except (TypeError, ValueError):
            continue
        if start <= stamp < end:
            picked.append(item)
    return picked


def _averages(entries: list[dict]) -> dict:
    usable = [item for item in entries if item.get("status") in {"published", "unchanged"}]
    def mean(key):
        values = [item[key] for item in usable if isinstance(item.get(key), (int, float))]
        return round(sum(values) / len(values), 1) if values else None

    return {
        "runs": len(entries),
        "failed": sum(1 for item in entries if item.get("status") not in {"published", "unchanged"}),
        "channels": mean("channels"),
        "unavailable": mean("unavailable"),
        "epg_pct": mean("epg_pct"),
        "duration": mean("duration"),
    }


def digest_text(history: list[dict], now: datetime, repository: str, run_id: str) -> str:
    current_start = now - timedelta(days=7)
    previous_start = now - timedelta(days=14)
    current = _averages(_window(history, current_start, now))
    previous = _averages(_window(history, previous_start, current_start))

    def trend(key):
        cur, prev = current.get(key), previous.get(key)
        if not isinstance(cur, (int, float)) or not isinstance(prev, (int, float)) or prev == 0:
            return "—"
        delta = (cur - prev) / prev * 100
        arrow = "↑" if delta > 1 else "↓" if delta < -1 else "→"
        return f"{arrow} {delta:+.1f}٪"

    lines = [
        "🗓️ دیجست هفتگی IPTV (۷ روز اخیر در مقایسه با ۷ روز قبل)",
        f"اجراها: {current['runs']} (ناموفق: {current['failed']})",
        f"میانگین کانال‌ها: {current['channels']} | روند: {trend('channels')}",
        f"میانگین لینک ناموفق: {current['unavailable']} | روند: {trend('unavailable')}",
        f"میانگین پوشش EPG: {current['epg_pct']}٪ | روند: {trend('epg_pct')}",
        f"میانگین مدت build: {current['duration']}s | روند: {trend('duration')}",
        f"https://github.com/{repository}/actions/runs/{run_id}",
    ]
    return "\n".join(lines)


def main(argv: list[str] | None = None) -> int:
    argv = list(sys.argv[1:] if argv is None else argv)
    root = Path.cwd()
    if argv[:1] == ["record"]:
        record(root)
        return 0
    if argv[:1] == ["digest"]:
        token, chat = os.environ.get("TG_TOKEN"), os.environ.get("TG_CHAT")
        if not token or not chat:
            print("::warning::Telegram secrets are not configured; digest not sent.")
            return 0
        history = load_history(root / HISTORY)
        repository = os.environ.get("GITHUB_REPOSITORY", "")
        run_id = os.environ.get("GITHUB_RUN_ID", "")
        send_message(token, chat, digest_text(history, datetime.now(timezone.utc), repository, run_id))
        print("Weekly digest accepted by the Telegram API.")
        return 0
    print("usage: metrics_history {record|digest}", file=sys.stderr)
    return 2


if __name__ == "__main__":
    raise SystemExit(main())
