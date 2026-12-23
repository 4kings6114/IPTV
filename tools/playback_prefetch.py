"""Background playback sampling for the next build.

Launched by the update workflow right after checkout and cache restore:

    python -m tools.playback_prefetch [--config config.json] [--output-dir .]

It samples the previously published playlist.m3u with the exact rotation
policy of the build and stores the result in the build cache as
``playback-prefetch.json``. The build consumes that file in its playback
phase and skips inline ffmpeg sampling, which overlaps sampling with the
long link-health phase instead of adding it to the run. A ``running`` marker
file lets the build wait briefly for a slow prefetch; every failure here is
diagnostic only and simply leaves the inline fallback in place, so this tool
always exits 0 unless the configuration itself is unusable.
"""

import argparse
import os
import sys
from dataclasses import replace
from datetime import datetime, timezone
from pathlib import Path

from iptv_builder.config import load_settings
from iptv_builder.playback import (
    PREFETCH_RUNNING_FILE,
    prefetch_samples,
)
from iptv_builder.storage import atomic_write, json_text

ROOT = Path(__file__).resolve().parent.parent


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Sample playback from the published playlist into the build cache"
    )
    parser.add_argument("--config", type=Path, default=ROOT / "config.json")
    parser.add_argument("--output-dir", type=Path, default=ROOT)
    args = parser.parse_args(argv)
    try:
        settings = load_settings(args.config)
    except (OSError, ValueError, RuntimeError) as error:
        print(f"Prefetch configuration failed: {error}", file=sys.stderr)
        return 1
    settings = replace(settings, playback=replace(settings.playback, enabled=True))
    output_dir = args.output_dir.resolve()
    cache_dir = output_dir / settings.cache_dir
    cache_dir.mkdir(parents=True, exist_ok=True)
    marker = cache_dir / PREFETCH_RUNNING_FILE
    atomic_write(
        marker,
        json_text({"pid": os.getpid(), "started_at": datetime.now(timezone.utc).isoformat()}),
    )
    try:
        result = prefetch_samples(
            settings,
            args.config.resolve().parent,
            output_dir,
            cache_dir,
        )
        print(
            f"Prefetched {result.get('sampled', 0)} playback samples from "
            f"{result.get('candidates', 0)} published channels."
        )
    except Exception as error:  # Diagnostic helper: never fail the workflow.
        print(f"Playback prefetch failed (inline fallback stays active): {error}", file=sys.stderr)
    finally:
        try:
            marker.unlink()
        except OSError:
            pass
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
