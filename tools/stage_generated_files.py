"""Stage only allowlisted generated outputs for the auto-update playlist commit."""

from __future__ import annotations

import json
import os
import re
import subprocess
import sys
from pathlib import Path

ROOT_NAMES = (
    "playlist.m3u",
    "playlist-alternatives.m3u",
    "playlist-stable.m3u",
    "playlist-backup.m3u",
    "build_stats.txt",
    "build_summary.json",
    "persian.m3u",
    "news.m3u",
    "music.m3u",
    "sports.m3u",
    "gaming.m3u",
    "movies.m3u",
    "kids.m3u",
    "dead_links.txt",
    "favorites.m3u",
    "publication.json",
    "playlist-version.json",
)
INDIAN_NAMES = (
    "playlist.m3u",
    "playlist-alternatives.m3u",
    "playlist-stable.m3u",
    "playlist-backup.m3u",
    "movies.m3u",
    "music.m3u",
    "favorites.m3u",
    "build_summary.json",
    "build_stats.txt",
    "dead_links.txt",
    "publication.json",
)
EASTASIA_NAMES = (
    "playlist.m3u",
    "playlist-alternatives.m3u",
    "playlist-stable.m3u",
    "playlist-backup.m3u",
    "favorites.m3u",
    "build_summary.json",
    "build_stats.txt",
    "dead_links.txt",
    "publication.json",
)
PROFILE_NAME = re.compile(r"profile-[a-z0-9][a-z0-9-]{0,39}\.m3u")
ARCHIVE_NAME = re.compile(r"playlist-\d{8}-\d{4}\.m3u")


def build_names(
    root: Path, indian_outcome: str | None, eastasia_outcome: str | None = None
) -> list[str]:
    """Return the exact allowlist of generated files that may be committed."""
    names = list(ROOT_NAMES)
    report = json.loads((root / "build_report.json").read_text(encoding="utf-8"))
    for name in report["personalization"]["managed_files"]:
        if not PROFILE_NAME.fullmatch(name):
            raise ValueError("Unsafe generated profile filename")
        names.append(name)
    archive_dir = root / "archive"
    if archive_dir.is_dir():
        for path in sorted(archive_dir.iterdir()):
            if path.is_file() and ARCHIVE_NAME.fullmatch(path.name):
                names.append(f"archive/{path.name}")
    if indian_outcome == "success":
        names.extend(f"indian/{name}" for name in INDIAN_NAMES)
    if eastasia_outcome == "success":
        names.extend(f"eastasia/{name}" for name in EASTASIA_NAMES)
    return names


def main(argv: list[str] | None = None) -> int:
    root = Path.cwd()
    if not (root / "build_report.json").is_file():
        # The pipeline gate may skip every build when nothing changed; then the
        # checkout has no fresh report and there is simply nothing to stage.
        print("No build report present; nothing to stage.")
        return 0
    try:
        names = build_names(
            root,
            os.environ.get("INDIAN_BUILD_OUTCOME"),
            os.environ.get("EASTASIA_BUILD_OUTCOME"),
        )
        existing = [name for name in names if Path(name).is_file()]
        if not existing:
            print("No generated files present to stage.")
            return 0
        # Never stage by directory: an explicit allowlist keeps inputs untouched.
        subprocess.run(["git", "add", "--", *existing], check=True, cwd=root)
    except (OSError, ValueError, KeyError, subprocess.SubprocessError) as error:
        print(f"::error::Cannot stage generated files: {error}", file=sys.stderr)
        return 1
    print(f"Staged {len(existing)} generated files.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
