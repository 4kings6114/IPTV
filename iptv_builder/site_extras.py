"""Optional, bounded dashboard data from already published outputs only."""

import zlib
from datetime import datetime, timedelta, timezone
from pathlib import Path
from xml.etree.ElementTree import ParseError

from .m3u import attributes, parse, render_m3u, validate_output
from .privacy import exportable_channel, sensitive_url
from .project_epg import file_digest, programme_time, xml_events
from .storage import atomic_write, read_json


def stage_indian(root: Path, destination: Path) -> list[dict]:
    """Copy separately; never treat the Indian list as main editor data."""
    directory = root / "indian"
    if directory.is_symlink() or not directory.is_dir():
        return []
    items = []
    for name in (
        "playlist.m3u",
        "playlist-alternatives.m3u",
        "movies.m3u",
        "music.m3u",
        "favorites.m3u",
    ):
        path = directory / name
        if path.is_symlink() or not path.is_file():
            continue
        try:
            text = path.read_text(encoding="utf-8")
            parsed = parse(text)
            if not parsed:
                continue
            validate_output(text, len(parsed))
            channels = [channel for channel in parsed if exportable_channel(channel)]
            header = next(iter(text.splitlines()), "")
            guides = tuple(
                url
                for url in attributes(header).get("url-tvg", "").split(",")
                if url and not sensitive_url(url)
            )
            output = render_m3u(channels, guides)
            validate_output(output, len(channels))
            atomic_write(destination / "indian" / name, output)
            if name == "playlist.m3u":
                items = [
                    {
                        "name": c.name,
                        "identity": c.identity,
                        "group": c.group,
                        "country": c.attrs.get("tvg-country", ""),
                        "language": c.attrs.get("tvg-language", ""),
                        "tvg_id": c.attrs.get("tvg-id", ""),
                    }
                    for c in channels
                ]
        except (OSError, UnicodeError, ValueError):
            # An invalid independent list must not block the main Pages release.
            continue
    return items



def stage_eastasia(root: Path, destination: Path) -> list[dict]:
    """Copy the independent East Asia list separately; never merge into main data."""
    directory = root / "eastasia"
    if directory.is_symlink() or not directory.is_dir():
        return []
    items = []
    for name in (
        "playlist.m3u",
        "playlist-alternatives.m3u",
        "playlist-backup.m3u",
        "playlist-stable.m3u",
        "favorites.m3u",
    ):
        path = directory / name
        if path.is_symlink() or not path.is_file():
            continue
        try:
            text = path.read_text(encoding="utf-8")
            parsed = parse(text)
            if not parsed:
                continue
            validate_output(text, len(parsed))
            channels = [channel for channel in parsed if exportable_channel(channel)]
            header = next(iter(text.splitlines()), "")
            guides = tuple(
                url
                for url in attributes(header).get("url-tvg", "").split(",")
                if url and not sensitive_url(url)
            )
            output = render_m3u(channels, guides)
            validate_output(output, len(channels))
            atomic_write(destination / "eastasia" / name, output)
            if name == "playlist.m3u":
                items = [
                    {
                        "name": c.name,
                        "identity": c.identity,
                        "group": c.group,
                        "country": c.attrs.get("tvg-country", ""),
                        "language": c.attrs.get("tvg-language", ""),
                        "tvg_id": c.attrs.get("tvg-id", ""),
                    }
                    for c in channels
                ]
        except (OSError, UnicodeError, ValueError):
            # An invalid independent list must not block the main Pages release.
            continue
    return items


def guide_programmes(directory: Path, ids: set[str], now=None) -> dict:
    """Read the digest-verified local project guide, retaining at most 8 shows per ID.

    Never infer channel identity from names, and never fetch during staging.
    Malformed, missing or mismatched guides are omitted without blocking Pages.
    """
    now = now or datetime.now(timezone.utc)
    path = directory / "guide.xml.gz"
    try:
        coverage = read_json(directory / "coverage.json")
        if path.is_symlink() or not path.is_file() or coverage.get("sha256") != file_digest(path):
            return {}
        result = {}
        seen = 0
        for element in xml_events(path):
            if element.tag != "programme":
                continue
            seen += 1
            if seen > 2000000:
                return {}
            identifier = element.get("channel", "")
            if identifier not in ids:
                continue
            window = programme_time(element, now)
            if not window or window[1] <= now or window[0] > now + timedelta(hours=24):
                continue
            title = " ".join(element.findtext("title", "").split())[:200]
            if title:
                entries = result.setdefault(identifier, [])
                entries.append(
                    {"start": window[0].isoformat(), "stop": window[1].isoformat(), "title": title}
                )
                entries.sort(key=lambda v: (v["start"], v["stop"], v["title"]))
                del entries[8:]
        return {
            key: sorted(value, key=lambda v: (v["start"], v["stop"], v["title"]))[:8]
            for key, value in result.items()
        }
    except (OSError, ValueError, TypeError, ParseError, EOFError, zlib.error):
        return {}
