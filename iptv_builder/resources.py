"""Bounded optional-resource downloads, including gzip, with expiring caches."""

import gzip
import hashlib
import io
import tempfile
from collections.abc import Callable
from dataclasses import dataclass
from datetime import datetime, timezone
from http.client import HTTPException
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.request import Request

from . import budget
from .config import Settings, http_url
from .network_safety import network_test_mode, open_public_url
from .storage import atomic_write, json_text, read_json


def urlopen(request, timeout):
    """Patchable wrapper; follows only redirects to public, DNS-pinned targets."""
    return open_public_url(request, timeout, follow_redirects=True)


def _open_url(request, timeout, settings):
    with network_test_mode(settings._test_allow_private_network):
        return urlopen(request, timeout)


class ResourceValidationError(ValueError):
    """A controlled validation reason safe for reports, never response bodies."""


@dataclass(frozen=True)
class Resource:
    url: str
    value: dict | None
    status: str
    error: str = ""


def resource_path(cache_dir: Path, namespace: str, url: str) -> Path:
    return cache_dir / "resources" / namespace / f"{hashlib.sha256(url.encode()).hexdigest()}.json"


def _cached(path: Path, url: str, hours: float) -> tuple[dict | None, float, dict]:
    data = read_json(path)
    try:
        age = (
            datetime.now(timezone.utc) - datetime.fromisoformat(data["fetched_at"])
        ).total_seconds()
        value = data["value"]
        if (
            data.get("url") == url
            and isinstance(value, dict)
            and value.get("schema_version") == 1
            and 0 <= age <= hours * 3600
        ):
            validators = {}
            etag = data.get("etag")
            if isinstance(etag, str) and etag:
                validators["If-None-Match"] = etag
            modified = data.get("last_modified")
            if isinstance(modified, str) and modified:
                validators["If-Modified-Since"] = modified
            return value, age, validators
    except (KeyError, TypeError, ValueError):
        pass
    return None, float("inf"), {}


def fetch_resource(
    url: str,
    namespace: str,
    settings: Settings,
    cache_dir: Path,
    parser: Callable[[bytes], dict],
    max_bytes: int,
    cache_hours: float,
    refresh_hours: float = 0,
    stream_parser: Callable | None = None,
) -> Resource:
    if not http_url(url):
        return Resource(url, None, "failed", "Non-HTTP resource URL")
    path = resource_path(cache_dir, namespace, url)
    cached, age, validators = _cached(path, url, cache_hours)
    if cached is not None and refresh_hours and age < refresh_hours * 3600:
        return Resource(url, cached, "cached")
    error_text = "Resource download failed"
    for attempt in range(settings.source_attempts):
        retryable = True
        try:
            request_headers = {"User-Agent": "playlist-bot/6.0", "Accept-Encoding": "gzip"}
            # Conditional revalidation: a still-valid cache entry is refreshed
            # with If-None-Match/If-Modified-Since so unchanged guides answer
            # 304 instead of re-downloading and re-parsing megabytes of XML.
            if cached is not None:
                request_headers.update(validators)
            request = Request(url, headers=request_headers)
            etag = last_modified = ""
            if stream_parser is not None:
                # Disk-backed compressed spool, at most 1 MiB in memory. The
                # streaming XML parser enforces its own expanded-byte limit.
                with tempfile.SpooledTemporaryFile(max_size=1048576) as spool:
                    with _open_url(
                        request, budget.timeout(settings.source_timeout), settings
                    ) as response:
                        etag = response.headers.get("ETag", "") or ""
                        last_modified = response.headers.get("Last-Modified", "") or ""
                        total = 0
                        while chunk := budget.read_chunk(
                            response, min(65536, max_bytes - total + 1)
                        ):
                            total += len(chunk)
                            if total > max_bytes:
                                raise ResourceValidationError("Resource exceeds byte limit")
                            spool.write(chunk)
                        encoding = response.headers.get("Content-Encoding", "").lower()
                    spool.seek(0)
                    compressed = spool.read(2) == b"\x1f\x8b" or encoding == "gzip"
                    spool.seek(0)
                    if compressed:
                        with gzip.GzipFile(fileobj=spool, mode="rb") as expanded:
                            value = stream_parser(expanded)
                    else:
                        value = stream_parser(spool)
            else:
                with _open_url(
                    request, budget.timeout(settings.source_timeout), settings
                ) as response:
                    etag = response.headers.get("ETag", "") or ""
                    last_modified = response.headers.get("Last-Modified", "") or ""
                    body = budget.read_response(response, max_bytes + 1)
                    encoding = response.headers.get("Content-Encoding", "").lower()
                if len(body) > max_bytes:
                    raise ResourceValidationError("Resource exceeds byte limit")
                if body.startswith(b"\x1f\x8b") or encoding == "gzip":
                    with gzip.GzipFile(fileobj=io.BytesIO(body)) as compressed:
                        body = compressed.read(max_bytes + 1)
                    if len(body) > max_bytes:
                        raise ResourceValidationError("Expanded resource exceeds byte limit")
                value = parser(body)
            if not isinstance(value, dict) or value.get("schema_version") != 1:
                raise ResourceValidationError("Invalid parsed resource")
            stored = {
                "url": url,
                "value": value,
                "fetched_at": datetime.now(timezone.utc).isoformat(),
            }
            if isinstance(etag, str) and etag:
                stored["etag"] = etag
            if isinstance(last_modified, str) and last_modified:
                stored["last_modified"] = last_modified
            atomic_write(path, json_text(stored))
            return Resource(url, value, "fresh")
        except HTTPError as error:
            if error.code == 304 and cached is not None:
                # Not modified: the cached value is confirmed current, so
                # renew its timestamp and skip parsing and cache rewrite of
                # the payload. Reports keep the established "cached" status.
                error.close()
                stored = read_json(path)
                if isinstance(stored, dict) and stored.get("url") == url:
                    stored["fetched_at"] = datetime.now(timezone.utc).isoformat()
                    atomic_write(path, json_text(stored))
                return Resource(url, cached, "cached")
            error_text = f"HTTP {error.code}"
            retryable = error.code == 429 or error.code >= 500
            error.close()
        except ResourceValidationError as error:
            error_text = str(error)
            retryable = False
        except (ValueError, EOFError):
            error_text = "Malformed, empty or oversized resource"
            retryable = False
        except (OSError, URLError, HTTPException):
            error_text = "Resource connection, timeout or decoding failure"
        if not retryable or attempt + 1 == settings.source_attempts:
            break
        budget.pause(settings.retry_delay * (2**attempt))
    if cached is not None:
        return Resource(url, cached, "cached", error_text)
    return Resource(url, None, "failed", error_text)
