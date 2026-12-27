"""Live EPG for Iran International and Afghanistan International.

Both broadcasters publish their TV schedules on the same public CMS at::

    https://www.iranintl.com/tvschedule
    https://www.afintl.com/tvschedule

The Next.js pages embed the full day grid as a ``scheduleData`` JSON array in
the RSC streaming payload: every item carries an ISO ``broadcastTime`` in UTC,
a ``duration`` (``HH:MM:SS:ff``) and its ``programme`` with Persian and
English titles. Because the page is generated at request time the schedule is
fresh at build time — the same reason the other live sources exist (a cached
URL guide would only reach the next build, ~13 hours too late).

Iran International was previously covered only by a third-party scrape in
``epg_urls``; Afghanistan International had no source at all. Both now come
straight from the broadcasters' own schedule pages. The fetch set is the
intersection of the published playlists' channel ids with the small verified
id table in :data:`SOURCES`, so requests stay bounded and no id is invented.
"""

from __future__ import annotations

import json
from dataclasses import dataclass
from datetime import datetime, timedelta, timezone
from urllib.request import Request
from xml.etree import ElementTree as ET

from .network_safety import open_public_url

_REQUEST_TIMEOUT = 30
_MAX_BYTES = 4 * 1024 * 1024
_MAX_PROGRAMMES = 5000
_USER_AGENT = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126 Safari/537.36"
)
# The RSC payload escapes quotes as \" inside the streamed script chunk; the
# plain form covers any future server-rendered JSON variant of the page.
_ESCAPED_MARKER = '\\"scheduleData\\":'
_PLAIN_MARKER = '"scheduleData":'


@dataclass(frozen=True)
class LiveSource:
    """One broadcaster whose tvschedule page embeds a scheduleData grid."""

    label: str
    url: str
    ids: tuple[str, ...]
    display_name: str


SOURCES: tuple[LiveSource, ...] = (
    LiveSource(
        label="iranintl://live/iranintl.com/tvschedule",
        url="https://www.iranintl.com/tvschedule",
        # The playlist carries the raw iptv-org id with its quality suffix; the
        # bare id is listed too so a canonical reference also matches.
        ids=("IranInternational.uk", "IranInternational.uk@SD"),
        display_name="ایران اینترنشنال",
    ),
    LiveSource(
        label="afintl://live/afintl.com/tvschedule",
        url="https://www.afintl.com/tvschedule",
        ids=("AfghanistanInternational.uk", "AfghanistanInternational.uk@SD"),
        display_name="افغانستان اینترنشنال",
    ),
)


def _urlopen(request, timeout):
    """Network seam patched by the tests, mirroring the other live sources."""
    return open_public_url(request, timeout)


def _fetch_page(source: LiveSource) -> str:
    request = Request(
        source.url,
        headers={
            "User-Agent": _USER_AGENT,
            "Accept": "text/html,application/xhtml+xml",
        },
    )
    with _urlopen(request, timeout=_REQUEST_TIMEOUT) as response:
        raw = response.read(_MAX_BYTES)
        if (
            response.headers.get("Content-Encoding", "").lower() == "gzip"
            or raw[:2] == b"\x1f\x8b"
        ):
            import gzip

            raw = gzip.decompress(raw)
    return raw.decode("utf-8", "replace")


def _extract_schedule_data(page: str) -> list:
    """Return the embedded ``scheduleData`` day list, or [] when absent/broken."""
    for marker in (_ESCAPED_MARKER, _PLAIN_MARKER):
        index = page.find(marker)
        if index < 0:
            continue
        tail = page[index: index + 3_000_000].replace('\\"', '"')
        bracket = tail.find("[")
        if bracket < 0:
            continue
        try:
            value, _end = json.JSONDecoder().raw_decode(tail[bracket:])
        except ValueError:
            continue
        return value if isinstance(value, list) else []
    return []


def _duration_seconds(raw: object) -> float | None:
    """Parse an RSC duration (``HH:MM:SS:ff`` or ``HH:MM:SS``) into seconds.

    Verified against the rendered day grid: ``00:45:00:00`` is the 45-minute
    news bulletin shown as «00:45h», and ``01:00:00:00`` a one-hour programme.
    """
    if not isinstance(raw, str):
        return None
    parts = raw.strip().split(":")
    try:
        numbers = [float(part) for part in parts]
    except ValueError:
        return None
    if len(numbers) == 4:
        hours, minutes, seconds, fraction = numbers
    elif len(numbers) == 3:
        hours, minutes, seconds = numbers
        fraction = 0.0
    else:
        return None
    total = (hours * 60 + minutes) * 60 + seconds + fraction / 100
    return total if total > 0 else None


def _parse_schedule(days: list) -> list[tuple[str, datetime, datetime]]:
    """Parse scheduleData days into (title, start, stop) rows in UTC."""
    rows: list[tuple[str, datetime, datetime]] = []
    for day in days:
        if not isinstance(day, dict):
            continue
        items = day.get("items")
        if not isinstance(items, list):
            continue
        for item in items:
            if not isinstance(item, dict):
                continue
            programme = item.get("programme")
            if not isinstance(programme, dict):
                continue
            title = str(programme.get("title") or "").strip()
            if not title:
                title = str(programme.get("englishTitle") or "").strip()
            if not title:
                continue
            raw_start = item.get("broadcastTime")
            if not isinstance(raw_start, str) or not raw_start.strip():
                continue
            try:
                start = datetime.fromisoformat(raw_start.strip().replace("Z", "+00:00"))
            except ValueError:
                continue
            if start.tzinfo is None:
                start = start.replace(tzinfo=timezone.utc)
            seconds = _duration_seconds(item.get("duration"))
            if seconds is None:
                continue
            rows.append((title, start.astimezone(timezone.utc), start + timedelta(seconds=seconds)))
    return rows


def xmltv_for(source: LiveSource, canonical_ids: set[str], now: datetime) -> bytes:
    """Build XMLTV for one broadcaster's requested ids from its schedule page."""
    del now  # the page always carries the current day grid; nothing dated here
    emit_ids = [i for i in source.ids if i in canonical_ids]
    if not emit_ids:
        raise ValueError(f"No requested {source.label} channels")
    try:
        rows = _parse_schedule(_extract_schedule_data(_fetch_page(source)))
    except Exception:  # a dead page becomes the same ValueError as an empty one
        rows = []
    if not rows:
        raise ValueError(f"{source.label} returned no usable schedules")
    root = ET.Element("tv")
    # Channel declarations must precede programmes in document order.
    for emit_id in emit_ids:
        channel = ET.SubElement(root, "channel", {"id": emit_id})
        ET.SubElement(channel, "display-name").text = source.display_name
    programmes = 0
    seen: set[tuple[str, str]] = set()
    for title, start, stop in rows:
        for emit_id in emit_ids:
            key = (emit_id, start.isoformat() + title)
            if key in seen:
                continue
            seen.add(key)
            if programmes >= _MAX_PROGRAMMES:
                break
            programmes += 1
            programme = ET.SubElement(
                root,
                "programme",
                {
                    "start": start.strftime("%Y%m%d%H%M%S +0000"),
                    "stop": stop.strftime("%Y%m%d%H%M%S +0000"),
                    "channel": emit_id,
                },
            )
            ET.SubElement(programme, "title", {"lang": "fa"}).text = title
    if programmes == 0:
        raise ValueError(f"{source.label} returned no usable schedules")
    return ET.tostring(root, encoding="utf-8", xml_declaration=True)


def iranintl_xmltv(canonical_ids: set[str], now: datetime, aliases: dict[str, str]) -> bytes:
    """XMLTV for Iran International (the shared live-source builder contract)."""
    del aliases  # name-based sources do not need the telewebion slug table
    return xmltv_for(SOURCES[0], canonical_ids, now)


def afintl_xmltv(canonical_ids: set[str], now: datetime, aliases: dict[str, str]) -> bytes:
    """XMLTV for Afghanistan International (the shared builder contract)."""
    del aliases
    return xmltv_for(SOURCES[1], canonical_ids, now)
