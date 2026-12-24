"""Preflight source reachability, input fingerprints, and a safe build-skip decision.

Fail fast only when every playlist source answers with a client error (the build
is doomed); otherwise decide whether a normal run can be skipped because no
input changed and the previous health checks are still fresh. Every uncertain
outcome proceeds with the build.
"""

from __future__ import annotations

import hashlib
import os
import sys
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import Request

from iptv_builder.config import load_settings
from iptv_builder.network_safety import open_public_url
from iptv_builder.storage import atomic_write, json_text, read_json

FINGERPRINT = Path(".cache/iptv/source-fingerprint.json")
LAST_RUN = Path(".cache/iptv/last_run.json")
LOCAL_INPUTS = (
    "config.json",
    "manual.m3u",
    "exclude.txt",
    "overrides.json",
    "favorites.json",
    "important_channels.json",
    "profiles.json",
    "epg_aliases.json",
    "indian/config.json",
    "indian/channels.m3u",
    "eastasia/config.json",
    "eastasia/channels.m3u",
    "eastasia/exclude.txt",
    "eastasia/overrides.json",
)
PROBE_TIMEOUT = 10
# 4xx answers that only reflect throttling or method limits, not a missing source.
_TRANSIENT_4XX = {408, 425, 429}


def playlist_urls(settings) -> list[str]:
    urls = [source.url for source in settings.sources()]
    seen = set()
    ordered = []
    for url in urls:
        if url not in seen:
            seen.add(url)
            ordered.append(url)
    return ordered


def probe(url: str) -> dict:
    """Classify one source: ok (with validators), dead (HTTP 4xx), or unknown."""
    request = Request(url, headers={"User-Agent": "playlist-bot/5.0"}, method="HEAD")
    try:
        with open_public_url(request, timeout=PROBE_TIMEOUT) as response:
            return {
                "url": url,
                "state": "ok",
                "etag": response.headers.get("ETag"),
                "last_modified": response.headers.get("Last-Modified"),
            }
    except HTTPError as error:
        code = error.code
        error.close()
        if 400 <= code < 500 and code not in _TRANSIENT_4XX:
            return {"url": url, "state": "dead", "http": code}
        return {"url": url, "state": "unknown"}
    except Exception:
        return {"url": url, "state": "unknown"}


def probe_all(urls: list[str], workers: int = 12) -> list[dict]:
    if not urls:
        return []
    with ThreadPoolExecutor(max_workers=min(workers, len(urls))) as pool:
        return list(pool.map(probe, urls))


def local_hashes(root: Path) -> dict[str, str]:
    hashes = {}
    for name in LOCAL_INPUTS:
        path = root / name
        if path.is_file() and path.stat().st_size <= 8 * 1024 * 1024:
            hashes[name] = hashlib.sha256(path.read_bytes()).hexdigest()
    return hashes


def _validator(entry: dict | None) -> str | None:
    if not isinstance(entry, dict):
        return None
    return entry.get("etag") or entry.get("last_modified")


def decide(
    *,
    mode: str,
    force_check: bool,
    probes: list[dict],
    local: dict[str, str],
    previous: dict,
    last_run: dict,
    health_hours: float,
    now: datetime,
) -> tuple[str, str]:
    """Return (action, reason) where action is fail, skip, or proceed."""
    if probes and all(item["state"] == "dead" for item in probes):
        return "fail", f"all {len(probes)} playlist sources answered HTTP 4xx"
    if mode != "normal" or force_check:
        return "proceed", "mode or force check requires fresh work"
    if last_run.get("status") not in {"published", "unchanged"}:
        return "proceed", "previous run did not publish a verified result"
    if last_run.get("mode") not in {"normal", "full"}:
        return "proceed", "previous run did not perform health checks"
    try:
        generated = datetime.fromisoformat(str(last_run.get("generated_at")))
        age_hours = (now - generated).total_seconds() / 3600
    except (TypeError, ValueError):
        return "proceed", "previous run timestamp is unusable"
    if not 0 <= age_hours < health_hours:
        return "proceed", "health checks are due again"
    prev_sources = previous.get("sources") if isinstance(previous.get("sources"), dict) else {}
    prev_local = previous.get("local") if isinstance(previous.get("local"), dict) else {}
    if not prev_sources:
        return "proceed", "no previous fingerprint"
    for item in probes:
        if item["state"] != "ok":
            return "proceed", "a source could not be verified"
        stored = prev_sources.get(item["url"])
        current, prior = _validator(item), _validator(stored)
        if not current or not prior or current != prior:
            return "proceed", "a source changed or lacks validators"
    if local != prev_local:
        return "proceed", "a local input changed"
    return "skip", "sources, local inputs and health checks are all fresh"


def write_fingerprint(root: Path, probes: list[dict], local: dict[str, str]) -> None:
    """Merge current validators in; keep previous entries for sources not verified."""
    path = root / FINGERPRINT
    previous = read_json(path)
    sources = previous.get("sources") if isinstance(previous.get("sources"), dict) else {}
    for item in probes:
        if item["state"] == "ok":
            sources[item["url"]] = {
                "etag": item.get("etag"),
                "last_modified": item.get("last_modified"),
            }
    atomic_write(path, json_text({"sources": sources, "local": local}))


def _emit(skip: bool) -> None:
    target = os.environ.get("GITHUB_OUTPUT")
    if target:
        with open(target, "a", encoding="utf-8") as handle:
            handle.write(f"skip={'true' if skip else 'false'}\n")


def main() -> int:
    root = Path.cwd()
    mode = os.environ.get("BUILD_MODE", "normal") or "normal"
    force = os.environ.get("FORCE_CHECK") == "true"
    try:
        settings = load_settings(root / "config.json")
        urls = playlist_urls(settings)
        health_hours = float(settings.health_cache.hours)
    except (OSError, ValueError) as error:
        print(f"::warning::Pipeline gate skipped ({error}); proceeding with the build.")
        _emit(False)
        return 0
    try:
        probes = probe_all(urls)
        local = local_hashes(root)
        previous = read_json(root / FINGERPRINT)
        last_run = read_json(root / LAST_RUN)
        action, reason = decide(
            mode=mode,
            force_check=force,
            probes=probes,
            local=local,
            previous=previous,
            last_run=last_run,
            health_hours=health_hours,
            now=datetime.now(timezone.utc),
        )
    except Exception as error:  # A gate bug must never block the real build.
        print(f"::warning::Pipeline gate failed ({type(error).__name__}); proceeding.")
        _emit(False)
        return 0
    if action == "fail":
        sample = ", ".join(item["url"] for item in probes[:3])
        print(
            f"::error::Refusing to build: {reason} (for example {sample}). "
            "Source lists appear to have moved or been removed."
        )
        _emit(False)
        return 1
    if action == "skip":
        write_fingerprint(root, probes, local)
        _emit(True)
        print(f"::notice::Skipping the heavy build: {reason}. Fingerprint refreshed.")
        return 0
    write_fingerprint(root, probes, local)
    _emit(False)
    print(f"::notice::Pipeline gate: proceeding ({reason}).")
    return 0


if __name__ == "__main__":
    sys.exit(main())
