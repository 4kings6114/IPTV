"""Snapshot the published main playlist after each build, keeping the newest copies."""

from __future__ import annotations

import argparse
import re
import shutil
import sys
from datetime import datetime, timezone
from pathlib import Path

ARCHIVE_NAME = re.compile(r"playlist-\d{8}-\d{4}\.m3u")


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


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", default="playlist.m3u")
    parser.add_argument("--dir", default="archive")
    parser.add_argument("--keep", type=int, default=30)
    args = parser.parse_args(argv)
    try:
        target = snapshot(Path(args.source), Path(args.dir), keep=args.keep)
    except ValueError as error:
        print(f"::error::{error}", file=sys.stderr)
        return 1
    if target is None:
        print(f"::error::Playlist source not found: {args.source}", file=sys.stderr)
        return 1
    kept = sum(1 for _ in Path(args.dir).glob("playlist-*.m3u"))
    print(f"Archived {target} ({kept} kept).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
