#!/usr/bin/env python3
"""Validate a release bundle; --apply explicitly restores its complete outputs."""

import argparse
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from iptv_builder.publication import restore_release  # noqa: E402

if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("snapshot", type=Path)
    parser.add_argument("--root", type=Path, default=Path("."))
    parser.add_argument("--apply", action="store_true")
    args = parser.parse_args()
    print(restore_release(args.root, args.snapshot, dry_run=not args.apply))
