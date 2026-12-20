"""Append per-build timing and freshness diagnostics to the job step summary."""

from __future__ import annotations

import json
import os
from pathlib import Path

RUNS = {
    "Main playlist": Path(".cache/iptv/last_run.json"),
    "Indian playlist": Path("indian/.cache/iptv/last_run.json"),
}


def render(runs: dict[str, Path]) -> str:
    parts: list[str] = []
    for label, path in runs.items():
        data = json.loads(path.read_text(encoding="utf-8")) if path.exists() else {}
        parts.append(f"## {label} build diagnostics\n")
        parts.append(
            "Status: "
            + str(data.get("status", "unknown"))
            + " | mode: "
            + str(data.get("mode", "unknown"))
            + "\n\n"
        )
        for name, seconds in data.get("stage_seconds", {}).items():
            parts.append(f"- {name}: {seconds}s\n")
        if data.get("health_rechecked") is False:
            parts.append("\nQuick mode: previous health timestamps retained; no network checks.\n")
        parts.append("\n")
    return "".join(parts)


def main() -> int:
    target = os.environ.get("GITHUB_STEP_SUMMARY")
    if not target:
        print("GITHUB_STEP_SUMMARY is not set; skipping build diagnostics summary.")
        return 0
    with open(target, "a", encoding="utf-8") as out:
        out.write(render(RUNS))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
