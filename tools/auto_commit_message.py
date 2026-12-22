"""Build a short, human-readable stats body for the auto-update commit."""

from __future__ import annotations

import json
import os
from pathlib import Path


def _main_stats(root: Path) -> str:
    try:
        report = json.loads((root / "build_report.json").read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return "main: stats unavailable"
    return (
        f"main: {report.get('channels', '?')} channels "
        f"(+{report.get('added', 0)}/-{report.get('removed', 0)}, "
        f"url changes {report.get('changed_urls', 0)}, "
        f"unavailable {len(report.get('unavailable_links', []) or [])})"
    )


def _indian_stats(root: Path) -> str | None:
    if os.environ.get("INDIAN_BUILD_OUTCOME") != "success":
        return None
    try:
        report = json.loads((root / "indian/build_report.json").read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return "indian: stats unavailable"
    return (
        f"indian: {report.get('channels', '?')} channels "
        f"(+{report.get('added', 0)}/-{report.get('removed', 0)})"
    )


def build_message(root: Path) -> str:
    lines = [_main_stats(root)]
    indian = _indian_stats(root)
    if indian:
        lines.append(indian)
    return "\n".join(lines)


def main() -> int:
    try:
        print(build_message(Path.cwd()))
    except Exception:
        print("stats unavailable")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
