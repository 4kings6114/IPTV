"""Live EPG for BBC Persian TV (BBC World Service Partners GraphQL).

BBC World Service publishes partner schedules through the public ``wspartners``
GraphQL endpoint used by https://wspartners.bbc.com/schedules/bbc_persian_tv::

    POST https://wspartners.bbc.com/graphql
    query($channel: String!, $date: String!) {
        dayBroadcasts(channel: $channel, date: $date) {
            lastModified
            broadcasts { brand start end title text offAir }
        }
    }

``bbc_persian_tv`` returns the full day's schedule in UTC with Persian and
English programme names — no login and no id invention: the emitted channel ids
are exactly the playlist's own ``BBCPersian.uk`` ids, and the fetch only runs
when the playlist actually carries one of them. Like the other live sources,
this exists because cached URL guides reach the build ~13 hours too late for
same-day windows.
"""

from __future__ import annotations

import json
from datetime import datetime, timedelta, timezone
from urllib.request import Request
from xml.etree import ElementTree as ET

from .network_safety import open_public_url

GQL_URL = "https://wspartners.bbc.com/graphql"
BBC_CHANNEL = "bbc_persian_tv"
SOURCE_LABEL = "bbc://live/wspartners.bbc.com/graphql/bbc_persian_tv"
# The playlist carries the iptv-org id with its quality suffix; the bare id is
# listed too so a canonical reference also matches.
IDS = ("BBCPersian.uk", "BBCPersian.uk@SD")
DISPLAY_NAME = "BBC Persian"
_REQUEST_TIMEOUT = 30
_MAX_BYTES = 2 * 1024 * 1024
_DAYS_AHEAD = 1  # today + tomorrow in the schedule's own UTC days
_MAX_PROGRAMMES = 5000
_USER_AGENT = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
    "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126 Safari/537.36"
)
_DAY_BROADCASTS_QUERY = """query($channel: String!, $date: String!) {
    dayBroadcasts(channel: $channel, date: $date) {
        lastModified
        broadcasts {
            brand
            start
            end
            title
            text
            offAir
        }
    }
}"""


def source_ids(label: str) -> tuple[str, ...]:
    """Playlist ids served under this live-source label (empty for others)."""
    return IDS if label == SOURCE_LABEL else ()


def _urlopen(request, timeout):
    """Network seam patched by the tests, mirroring the other live sources."""
    return open_public_url(request, timeout)


def _fetch_day(day) -> list[dict]:
    """One day's broadcast rows from the public GraphQL endpoint."""
    payload = json.dumps(
        {
            "query": _DAY_BROADCASTS_QUERY,
            "variables": {"channel": BBC_CHANNEL, "date": day.isoformat()},
        }
    ).encode("utf-8")
    request = Request(
        GQL_URL,
        data=payload,
        headers={"Content-Type": "application/json", "User-Agent": _USER_AGENT},
    )
    with _urlopen(request, timeout=_REQUEST_TIMEOUT) as response:
        raw = response.read(_MAX_BYTES)
    document = json.loads(raw.decode("utf-8", "replace"))
    rows = (
        document.get("data", {})
        .get("dayBroadcasts", {})
        .get("broadcasts", [])
    )
    return [row for row in rows if isinstance(row, dict)]


def _parse_rows(rows: list[dict]) -> list[tuple[str, str, datetime, datetime]]:
    """Keep usable on-air windows as (title, description, start, stop) in UTC."""
    parsed: list[tuple[str, str, datetime, datetime]] = []
    for row in rows:
        if row.get("offAir"):
            continue
        brand = str(row.get("brand") or "").strip()
        if not brand:
            continue
        try:
            # Python 3.10's fromisoformat does not accept a trailing "Z".
            start = datetime.fromisoformat(str(row.get("start")).replace("Z", "+00:00"))
            stop = datetime.fromisoformat(str(row.get("end")).replace("Z", "+00:00"))
        except (TypeError, ValueError):
            continue
        if start.tzinfo is None:
            start = start.replace(tzinfo=timezone.utc)
        if stop.tzinfo is None:
            stop = stop.replace(tzinfo=timezone.utc)
        if stop <= start:
            continue
        text = str(row.get("text") or "").strip()
        title = brand
        # The episode title is often just the original airing stamp; only keep
        # it when it adds information beyond the programme brand.
        extra = str(row.get("title") or "").strip()
        if extra and extra not in brand and "GMT" not in extra:
            title = f"{brand} - {extra}"
        parsed.append((title, text, start.astimezone(timezone.utc), stop.astimezone(timezone.utc)))
    return parsed


def xmltv(canonical_ids: set[str], now: datetime, aliases: dict[str, str]) -> bytes:
    """XMLTV for BBC Persian TV (the shared live-source builder contract)."""
    del aliases  # name-based sources do not need the telewebion slug table
    emit_ids = [i for i in IDS if i in canonical_ids]
    if not emit_ids:
        raise ValueError("No requested BBC Persian channels")
    utc_now = now.astimezone(timezone.utc)
    days = [(utc_now + timedelta(days=offset)).date() for offset in range(_DAYS_AHEAD + 1)]
    rows: list[tuple[str, str, datetime, datetime]] = []
    for day in days:
        try:
            rows.extend(_parse_rows(_fetch_day(day)))
        except Exception:  # one dead request must not lose the other day
            continue
    if not rows:
        raise ValueError("BBC Persian returned no usable schedules")
    root = ET.Element("tv")
    # Channel declarations must precede programmes in document order.
    for emit_id in emit_ids:
        channel = ET.SubElement(root, "channel", {"id": emit_id})
        ET.SubElement(channel, "display-name").text = DISPLAY_NAME
    programmes = 0
    seen: set[tuple[str, str, str]] = set()
    for title, text, start, stop in rows:
        for emit_id in emit_ids:
            key = (emit_id, start.isoformat(), title)
            if key in seen:  # identical programme on both day pages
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
            if text:
                ET.SubElement(programme, "desc", {"lang": "fa"}).text = text[:500]
    if programmes == 0:
        raise ValueError("BBC Persian returned no usable schedules")
    return ET.tostring(root, encoding="utf-8", xml_declaration=True)
