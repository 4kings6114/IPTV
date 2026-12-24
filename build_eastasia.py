#!/usr/bin/env python3
"""Build the separately scoped East Asia playlist using the standard IPTV engine.

Covers South Korea, Taiwan, Thailand, Hong Kong, China, Japan and Mongolia.
The main playlist deliberately excludes these countries (catalog policy);
this independent build publishes them under eastasia/ without touching the
Persian/English main playlist.
"""

import argparse
import sys
from dataclasses import replace
from pathlib import Path

from iptv_builder.builder import run_build
from iptv_builder.config import load_settings

ROOT = Path(__file__).resolve().parent
EASTASIA_COUNTRIES = ("cn", "hk", "jp", "kr", "mn", "th", "tw")
# Country groups replace the topic classification, so the main SPLIT map does
# not apply; no extra per-group files are produced for this regional build.
EASTASIA_SPLIT: dict[str, set[str]] = {}


def build(
    config_path: Path,
    output_dir: Path,
    *,
    dry_run=False,
    force_check=False,
    mode="normal",
    playback_checks=False,
    allow_large_drop=False,
):
    config_path = config_path.resolve()
    settings = load_settings(config_path)
    if tuple(sorted(settings.allowed_countries)) != EASTASIA_COUNTRIES:
        raise ValueError("East Asia build expects exactly the seven configured countries")
    if settings.blocked_countries:
        raise ValueError("East Asia build must not block any of its own countries")
    if not settings.stream_template and not settings.extra_sources:
        raise ValueError("East Asia build needs playlist sources for its countries")
    if mode not in {"quick", "normal", "full"}:
        raise ValueError("East Asia build mode must be quick, normal or full")
    if mode == "quick":
        if force_check or playback_checks:
            raise ValueError("Quick mode cannot perform forced or playback network checks")
        from iptv_builder.quick_refresh import refresh

        return refresh(
            output_dir,
            dry_run=dry_run,
            split_map=EASTASIA_SPLIT,
            protected_inputs=(settings.manual_file,),
            ensure_outputs=("favorites.m3u",),
        )
    if force_check or mode == "full":
        settings = replace(
            settings,
            health_cache=replace(settings.health_cache, hours=0, dead_hours=0, restricted_hours=0),
        )
    if playback_checks:
        settings = replace(settings, playback=replace(settings.playback, enabled=True))
    if allow_large_drop:
        print("WARNING: percentage-drop guard disabled for this East Asia run.", file=sys.stderr)
        settings = replace(settings, max_drop_ratio=1)
    return run_build(
        settings,
        output_dir,
        config_path.parent,
        dry_run=dry_run,
        mode=mode,
        split_map=EASTASIA_SPLIT,
    )


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--config", type=Path, default=ROOT / "eastasia/config.json")
    parser.add_argument("--output-dir", type=Path, default=ROOT / "eastasia")
    parser.add_argument("--dry-run", action="store_true")
    parser.add_argument("--force-check", action="store_true")
    parser.add_argument("--allow-large-drop", action="store_true")
    parser.add_argument("--playback-checks", action="store_true")
    parser.add_argument("--mode", choices=("quick", "normal", "full"), default="normal")
    args = parser.parse_args(argv)
    try:
        build(
            args.config,
            args.output_dir,
            dry_run=args.dry_run,
            force_check=args.force_check,
            mode=args.mode,
            playback_checks=args.playback_checks,
            allow_large_drop=args.allow_large_drop,
        )
    except (OSError, ValueError, RuntimeError) as error:
        print(f"East Asia build failed: {error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
