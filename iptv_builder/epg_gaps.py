"""List unmatched XMLTV IDs for manual research, never infer or write aliases."""

import argparse
import json
from collections import Counter
from pathlib import Path

from .m3u import parse
from .storage import read_json


def gaps(playlist: Path, coverage_path: Path, label: str) -> dict:
    coverage = read_json(coverage_path)
    section = coverage.get("playlists", {}).get(label)
    if not isinstance(section, dict) or not isinstance(section.get("missing_ids"), list):
        raise ValueError("No matching playlist coverage section")
    missing = set(section["missing_ids"])
    channels = parse(playlist.read_text(encoding="utf-8-sig"))
    if not channels:
        raise ValueError("Empty or invalid playlist")
    unmatched = [
        {"id": c.attrs.get("tvg-id", ""), "name": c.name, "group": c.group}
        for c in channels
        if c.attrs.get("tvg-id", "") in missing
    ]
    without_id = sum(not c.attrs.get("tvg-id", "") for c in channels)
    return {
        "playlist": label,
        "coverage_generated_at": coverage.get("generated_at"),
        "missing": len(unmatched),
        "without_id": without_id,
        "groups": dict(sorted(Counter(c["group"] for c in unmatched).items())),
        "channels": unmatched,
        "note": "Comparison uses the supplied report snapshot; verify identity and schedules before adding aliases.",
    }


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("playlist", type=Path)
    parser.add_argument("coverage", type=Path)
    parser.add_argument("--label", choices=("main", "indian"), required=True)
    args = parser.parse_args(argv)
    try:
        print(
            json.dumps(gaps(args.playlist, args.coverage, args.label), ensure_ascii=False, indent=2)
        )
        return 0
    except (OSError, UnicodeError, ValueError, TypeError) as error:
        print(f"EPG gap report failed: {type(error).__name__}: {error}")
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
