"""Snapshot the published main playlist after each build, keeping the newest copies."""

from __future__ import annotations

import argparse
import json
import os
import re
import shutil
import subprocess
import sys
from datetime import datetime, timezone
from pathlib import Path

ARCHIVE_NAME = re.compile(r"playlist-\d{8}-\d{4}\.m3u")


def _git_head(root: Path) -> str | None:
    try:
        result = subprocess.run(
            ["git", "rev-parse", "HEAD"],
            cwd=root,
            capture_output=True,
            text=True,
            timeout=10,
        )
    except (OSError, subprocess.SubprocessError):
        return None
    if result.returncode != 0:
        return None
    return result.stdout.strip() or None


def snapshot(
    source: Path,
    archive_dir: Path,
    keep: int = 30,
    now: datetime | None = None,
) -> Path | None:
    """Copy ``source`` into ``archive_dir`` as ``playlist-<UTC YYYYMMDD-HHMM>.m3u``.

    Older snapshots beyond ``keep`` are pruned so the archive stays bounded.
    Returns the snapshot path, or None when the source does not exist.
    """
    if keep < 1:
        raise ValueError("keep must be at least 1")
    if not source.is_file():
        return None
    archive_dir.mkdir(parents=True, exist_ok=True)
    stamp = (now or datetime.now(timezone.utc)).strftime("%Y%m%d-%H%M")
    target = archive_dir / f"playlist-{stamp}.m3u"
    shutil.copyfile(source, target)
    existing = sorted(
        path
        for path in archive_dir.glob("playlist-*.m3u")
        if ARCHIVE_NAME.fullmatch(path.name)
    )
    for stale in existing[:-keep]:
        stale.unlink()
    return target


def write_version_file(
    root: Path,
    archive_target: Path,
    source: Path,
    *,
    now: datetime | None = None,
) -> Path:
    """Write ``playlist-version.json`` describing the just-published data version."""
    now = now or datetime.now(timezone.utc)
    revision = None
    publication = root / "publication.json"
    if publication.is_file():
        try:
            revision = json.loads(publication.read_text(encoding="utf-8")).get("revision")
        except (ValueError, OSError):
            revision = None
    channels = None
    summary_path = root / "build_summary.json"
    if summary_path.is_file():
        try:
            channels = json.loads(summary_path.read_text(encoding="utf-8")).get("channels")
        except (ValueError, OSError):
            channels = None
    if channels is None:
        channels = sum(
            1
            for line in source.read_text(encoding="utf-8").splitlines()
            if line.startswith(("http://", "https://"))
        )
    commit = os.environ.get("GITHUB_SHA") or _git_head(root) or "local"
    version = {
        "schema_version": 1,
        "generated_at": now.strftime("%Y-%m-%dT%H:%M:%SZ"),
        "archive": f"archive/{archive_target.name}",
        "revision": revision,
        "commit": commit,
        "channels": channels,
        "playlist": source.name,
    }
    out = root / "playlist-version.json"
    out.write_text(
        json.dumps(version, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
    )
    return out


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", default="playlist.m3u")
    parser.add_argument("--dir", default="archive")
    parser.add_argument("--keep", type=int, default=30)
    args = parser.parse_args(argv)
    try:
        now = datetime.now(timezone.utc)
        target = snapshot(Path(args.source), Path(args.dir), keep=args.keep, now=now)
    except ValueError as error:
        print(f"::error::{error}", file=sys.stderr)
        return 1
    if target is None:
        print(f"::error::Playlist source not found: {args.source}", file=sys.stderr)
        return 1
    version_path = write_version_file(
        Path(args.source).parent, target, Path(args.source), now=now
    )
    kept = sum(1 for _ in Path(args.dir).glob("playlist-*.m3u"))
    print(f"Archived {target} ({kept} kept). Wrote {version_path}.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
