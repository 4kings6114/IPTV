"""Network-free category migration; never claims fresh health checks."""

import re
from datetime import datetime, timezone
from pathlib import Path

from .catalog import LEGACY_GROUPS, SPLIT, normalize_group
from .m3u import parse, render_m3u, valid_source
from .publication import archive_release, category_changes, verify_files
from .storage import build_lock, compact_json_text, publish_files, read_json


def refresh(root: Path, dry_run: bool = False) -> dict:
    with build_lock(root):
        original = (root / "playlist.m3u").read_text()
        if not valid_source(original):
            raise ValueError("Quick mode requires a valid last-known-good playlist")
        previous = parse(original)
        outputs = {}
        for path in root.glob("*.m3u"):
            if path.name in {"manual.m3u", "playlist-backup.m3u"}:
                continue
            outputs[path.name] = re.sub(
                r'group-title="([^"]*)"',
                lambda match: f'group-title="{normalize_group(match[1])}"',
                path.read_text(),
            )
        channels = parse(outputs["playlist.m3u"])
        # Keep the exact existing EPG header; no network or health-history mutation.
        header = original.splitlines()[0]
        for name, groups in SPLIT.items():
            text = render_m3u([channel for channel in channels if channel.group in groups])
            outputs[name] = header + "\n" + text.partition("\n")[2]

        def migrate(value):
            if isinstance(value, str):
                return LEGACY_GROUPS.get(value, value)
            if isinstance(value, list):
                return [migrate(item) for item in value]
            if isinstance(value, dict):
                result = {}
                for key, item in value.items():
                    key = normalize_group(key)
                    item = migrate(item)
                    if key in result and isinstance(item, int) and isinstance(result[key], int):
                        result[key] += item
                    else:
                        result[key] = item
                return result
            return value

        report = migrate(read_json(root / "build_summary.json"))
        if not report:
            raise ValueError("Quick mode requires the previous build summary")
        report.setdefault("personalization", {}).setdefault("managed_files", [])
        # Health timestamp stays unchanged: category refresh is not a health check.
        outputs["build_summary.json"] = compact_json_text(report)
        outputs["build_report.json"] = compact_json_text(report)
        verify_files(outputs)
        runtime = {
            "mode": "quick",
            "health_rechecked": False,
            "generated_at": datetime.now(timezone.utc).isoformat(),
            "category_changes": category_changes(previous, channels),
            "channels": len(channels),
            "status": "dry_run" if dry_run else "published",
        }
        if not dry_run:
            runtime["changed_files"] = publish_files(root, outputs)
            archive_release(root)
            publish_files(root / ".cache/iptv", {"last_run.json": compact_json_text(runtime)})
        return runtime
