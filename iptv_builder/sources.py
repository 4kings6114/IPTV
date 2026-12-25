"""Source downloads with validation and expiring last-success caches."""

import hashlib
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass
from datetime import datetime, timezone
from http.client import HTTPException
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.request import Request

from . import budget
from .config import Settings, Source
from .m3u import valid_source
from .network_safety import network_test_mode, open_public_url
from .storage import atomic_write, json_text, read_json


def urlopen(request, timeout):
    """Patchable wrapper used by tests; production requests are public-IP pinned."""
    return open_public_url(request, timeout, follow_redirects=True)


MAX_SOURCE_BYTES = 16 * 1024 * 1024


@dataclass(frozen=True)
class SourceResult:
    source: Source
    text: str
    status: str
    error: str = ""


def cache_path(cache_dir: Path, url: str) -> Path:
    return cache_dir / "sources" / (hashlib.sha256(url.encode()).hexdigest() + ".json")


def fetch_source(source: Source, settings: Settings, cache_dir: Path) -> SourceResult:
    failure_path = cache_path(cache_dir, source.url).with_suffix(".failures.json")
    failure = read_json(failure_path)
    cached = read_json(cache_path(cache_dir, source.url))
    now = datetime.now(timezone.utc)
    try:
        age = (now - datetime.fromisoformat(cached["fetched_at"])).total_seconds()
        wait = min(3600, 60 * 2 ** min(6, int(failure.get("count", 0))))
        failed_age = (now - datetime.fromisoformat(failure["at"])).total_seconds()
        if (failure.get("count", 0) >= 2 and 0 <= failed_age < wait
                and cached.get("url") == source.url
                and 0 <= age <= settings.source_cache_max_age_hours * 3600
                and isinstance(cached.get("text"), str) and valid_source(cached["text"])):
            return SourceResult(source, cached["text"], "cached", "Source cooldown; valid last-known-good retained")
    except (KeyError, TypeError, ValueError, OverflowError):
        pass
    error_text = "Download failed"
    # Conditional requests: a 304 reuses the cached body instead of
    # re-downloading multi-megabyte playlists that did not change.
    validators = {}
    if cached.get("url") == source.url and isinstance(cached.get("text"), str):
        if isinstance(cached.get("etag"), str) and cached["etag"]:
            validators["If-None-Match"] = cached["etag"]
        if isinstance(cached.get("last_modified"), str) and cached["last_modified"]:
            validators["If-Modified-Since"] = cached["last_modified"]
    for attempt in range(settings.source_attempts):
        retryable = True
        try:
            request = Request(
                source.url,
                headers={"User-Agent": "playlist-bot/5.0", "Accept": "*/*", **validators},
            )
            with network_test_mode(settings._test_allow_private_network):
                with urlopen(request, timeout=budget.timeout(settings.source_timeout)) as response:
                    etag = response.headers.get("ETag")
                    last_modified = response.headers.get("Last-Modified")
                    data = budget.read_response(response, MAX_SOURCE_BYTES + 1)
            if len(data) > MAX_SOURCE_BYTES:
                raise ValueError("Source exceeds 16 MiB limit")
            text = data.decode("utf-8-sig", "replace")
            if not valid_source(text):
                raise ValueError("Source is empty or not a valid M3U playlist")
            payload = {
                "url": source.url,
                "fetched_at": datetime.now(timezone.utc).isoformat(),
                "text": text,
            }
            if etag:
                payload["etag"] = etag
            if last_modified:
                payload["last_modified"] = last_modified
            atomic_write(cache_path(cache_dir, source.url), json_text(payload))
            failure_path.unlink(missing_ok=True)
            return SourceResult(source, text, "fresh")
        except HTTPError as error:
            if error.code == 304 and validators:
                error.close()
                text = cached.get("text")
                if cached.get("url") == source.url and isinstance(text, str) and valid_source(text):
                    refreshed = {
                        "url": source.url,
                        "fetched_at": datetime.now(timezone.utc).isoformat(),
                        "text": text,
                    }
                    for key in ("etag", "last_modified"):
                        if isinstance(cached.get(key), str) and cached[key]:
                            refreshed[key] = cached[key]
                    atomic_write(cache_path(cache_dir, source.url), json_text(refreshed))
                    failure_path.unlink(missing_ok=True)
                    return SourceResult(source, text, "cached", "Source not modified (304)")
                error_text = "HTTP 304"
                retryable = False
            else:
                error_text = f"HTTP {error.code}"
                retryable = error.code == 429 or error.code >= 500
                error.close()
        except ValueError as error:
            error_text = str(error)
        except (URLError, OSError, HTTPException):
            error_text = "Connection, timeout or cache I/O failure"
        if not retryable or attempt + 1 == settings.source_attempts:
            break
        budget.pause(settings.retry_delay * (2**attempt))

    count = failure.get("count", 0)
    atomic_write(failure_path, json_text({"at": now.isoformat(),
                 "count": min(100, count + 1) if type(count) is int else 1}))
    cached = read_json(cache_path(cache_dir, source.url))
    try:
        fetched_at = datetime.fromisoformat(cached["fetched_at"])
        age = (datetime.now(timezone.utc) - fetched_at).total_seconds()
        if (
            cached.get("url") == source.url
            and 0 <= age <= settings.source_cache_max_age_hours * 3600
            and isinstance(cached.get("text"), str)
            and valid_source(cached["text"])
        ):
            return SourceResult(source, cached["text"], "cached", error_text)
    except (KeyError, TypeError, ValueError):
        pass
    return SourceResult(source, "", "failed", error_text)


def _fetch_source_list(
    sources: tuple[Source, ...], settings: Settings, cache_dir: Path
) -> list[SourceResult]:
    with ThreadPoolExecutor(max_workers=settings.source_workers) as pool:
        # executor.map preserves configured order, regardless of completion order.
        return list(pool.map(lambda source: fetch_source(source, settings, cache_dir), sources))


def fetch_sources(
    settings: Settings, cache_dir: Path, skip_urls: frozenset = frozenset()
) -> list[SourceResult]:
    """Fetch canonical inputs that are eligible to expand the main channel pool."""
    sources = tuple(s for s in settings.sources() if s.url not in skip_urls)
    return _fetch_source_list(sources, settings, cache_dir)


def fetch_alternative_sources(settings: Settings, cache_dir: Path) -> list[SourceResult]:
    """Fetch opt-in feeds that may add only links for already selected identities.

    Avoid a second download when an alternative feed URL is already included as a
    canonical source; its channels are already available to the usual alternative
    selection path.
    """
    seen = {source.url for source in settings.sources()}
    sources = []
    for source in settings.alternative_sources:
        if source.url not in seen:
            seen.add(source.url)
            sources.append(source)
    return _fetch_source_list(tuple(sources), settings, cache_dir)
