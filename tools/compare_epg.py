"""Read-only A/B guide comparison; both builds use identical downloads and clock."""

import argparse
import hashlib
import shutil
import tempfile
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
from pathlib import Path

from iptv_builder.project_epg import SOURCES, create, download
from iptv_builder.storage import atomic_write, json_text

# Exact set that was published in PR 22, in its original priority order.
BASELINE_SOURCES = SOURCES[:7]


def compare(
    paths, output, baseline=BASELINE_SOURCES, candidates=SOURCES[7:], fetch=download, now=None
):
    output.mkdir(parents=True, exist_ok=True)
    now = now or datetime.now(timezone.utc)
    with tempfile.TemporaryDirectory(prefix="epg-compare-", dir=output) as temp:
        scratch = Path(temp)
        successes, failures = {}, set()

        def prefetch(url):
            cached = scratch / hashlib.sha256(url.encode()).hexdigest()
            try:
                fetch(url, cached)
                return url, cached
            except (OSError, ValueError):
                cached.unlink(missing_ok=True)
                return url, None

        if fetch is download:
            unique_urls = list(dict.fromkeys((*baseline, *candidates)))
            with ThreadPoolExecutor(max_workers=8) as pool:
                for url, cached in pool.map(prefetch, unique_urls):
                    if cached is None:
                        failures.add(url)
                    else:
                        successes[url] = cached

        def cached_fetch(url, destination):
            if url in failures:
                raise OSError("Source failed in comparison")
            if url not in successes:
                cached = scratch / hashlib.sha256(url.encode()).hexdigest()
                try:
                    fetch(url, cached)
                except (OSError, ValueError):
                    failures.add(url)
                    cached.unlink(missing_ok=True)
                    raise
                successes[url] = cached
            shutil.copyfile(successes[url], destination)

        before = create(paths, scratch / "before", baseline, now, cached_fetch)
        after = create(paths, scratch / "after", (*baseline, *candidates), now, cached_fetch)
        comparisons = {}
        for label in paths:
            old, new = before["playlists"][label], after["playlists"][label]
            if not set(new["missing_ids"]).issubset(old["missing_ids"]):
                raise ValueError("Adding lower-priority sources unexpectedly lost matched IDs")
            comparisons[label] = {
                "entries": new["entries"],
                "without_id": new["without_id"],
                "channels_with_id": new["channels_with_id"],
                "before": old["covered"],
                "after": new["covered"],
                "added": new["covered"] - old["covered"],
            }
        result = {
            "generated_at": now.isoformat(),
            "playlists": comparisons,
            "candidates": after["sources"][len(baseline) :],
        }
        atomic_write(output / "comparison.json", json_text(result))
        atomic_write(output / "coverage.json", json_text(after))
        return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--main", type=Path, default=Path("playlist.m3u"))
    parser.add_argument("--indian", type=Path, default=Path("indian/playlist.m3u"))
    parser.add_argument("--output", type=Path, default=Path(".cache/epg-comparison"))
    parser.add_argument("--baseline-count", type=int, default=len(BASELINE_SOURCES))
    args = parser.parse_args()
    split = max(0, min(args.baseline_count, len(SOURCES)))
    result = compare(
        {"main": args.main, "indian": args.indian},
        args.output,
        baseline=SOURCES[:split],
        candidates=SOURCES[split:],
    )
    print(json_text(result))


if __name__ == "__main__":
    main()
