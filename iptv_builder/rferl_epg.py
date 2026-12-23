"""Live EPG for Persian-language international broadcasters (RFE/RL Pangea CMS).

VOA Persian TV (``ir.voanews.com``) and Radio Farda TV (``radiofarda.com``) both
publish their satellite TV schedules on plain, public HTML pages served by the
same RFE/RL Pangea CMS::

    https://<site>/schedule/tv/<channel>/<year>/<month>/<day>

Every schedule item carries a Tehran-time window written with Persian digits
("۲۳:۰۰ - ۰۱:۰۰", the page states «ساعت به وقت ایران» for VOA and shows the
clock as «تهران» for Radio Farda) and the programme title inside
``h4.schedule__item-title``.  Because the pages are built at request time they
are fresh at build time — the same reason the live IRIB sources exist (a cached
URL guide would only reach the next build, ~13 hours too late).

The fetch set is the intersection of the published playlists' channel ids with
the small verified id table in :data:`SOURCES`, so the request count is bounded
(two sources x two days) and no id is ever invented.  Each source is fetched
independently: one dead site must not lose the other.
"""

from __future__ import annotations

import html as html_lib
import re
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass
from datetime import datetime, timedelta, timezone
from urllib.request import Request
from xml.etree import ElementTree as ET

from .network_safety import open_public_url

_TEHRAN = timezone(timedelta(hours=3, minutes=30))
_REQUEST_TIMEOUT = 20
_MAX_BYTES = 2 * 1024 * 1024
_DAYS_AHEAD = 1  # today + tomorrow in Tehran wall clock
_MAX_PROGRAMMES = 5000

_FA_DIGITS = str.maketrans("۰۱۲۳۴۵۶۷۸۹٠١٢٣٤٥٦٧٨٩", "01234567890123456789")
# The markup is ``<span class="date schedule__time pos-rel" >۲۳:۰۰ - ۰۱:۰۰</span>``
# (note the space before ``>``) followed later by the title heading.
_TIME_SPLIT = 'class="date schedule__time'
_TIME_VALUE = re.compile(r"^[^>]*>\s*([^<]+?)\s*<")
_TITLE = re.compile(r'<h4 class="schedule__item-title"[^>]*>(.*?)</h4>', re.S)
_TAG = re.compile(r"<[^>]+>")
_WINDOW = re.compile(r"^(\d{1,2}):(\d{2})\s*-\s*(\d{1,2}):(\d{2})$")


@dataclass(frozen=True)
class LiveSource:
    """One broadcaster whose schedule pages follow the Pangea pattern."""

    label: str
    base_url: str
    ids: tuple[str, ...]
    display_name: str


SOURCES: tuple[LiveSource, ...] = (
    LiveSource(
        label="voa://live/ir.voanews.com/schedule/tv/86",
        base_url="https://ir.voanews.com/schedule/tv/86",
        # The playlist carries the raw iptv-org id with its quality suffix; the
        # bare id is listed too so a canonical reference also matches.
        ids=("VoATVPersian.us", "VoATVPersian.us@SD"),
        display_name="صدای آمریکا",
    ),
    LiveSource(
        label="farda://live/radiofarda.com/schedule/tv/97",
        base_url="https://www.radiofarda.com/schedule/tv/97",
        ids=("RadioFardaTV.us",),
        display_name="رادیو فردا",
    ),
)


def _urlopen(request, timeout):
    """Network seam patched by the tests, mirroring the other live sources."""
    return open_public_url(request, timeout)


def _page_url(source: LiveSource, day) -> str:
    # The site's own links use unpadded month and day (/2026/12/3).
    return f"{source.base_url}/{day.year}/{day.month}/{day.day}"


def _fetch_day(source: LiveSource, day) -> str:
    url = _page_url(source, day)
    request = Request(
        url,
        headers={
            "User-Agent": (
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
                "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126 Safari/537.36"
            ),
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


def _clean_title(raw: str) -> str:
    text = html_lib.unescape(_TAG.sub("", raw))
    return " ".join(text.split())


def _parse_day(page: str, day) -> list[tuple[str, datetime, datetime]]:
    """Parse one schedule page into (title, start, stop) rows in UTC."""
    rows: list[tuple[str, datetime, datetime]] = []
    parts = page.split(_TIME_SPLIT)
    for segment in parts[1:]:
        window_match = _TIME_VALUE.match(segment)
        if not window_match:
            continue
        window = _WINDOW.match(window_match.group(1).translate(_FA_DIGITS).strip())
        if not window:
            continue
        sh, sm, eh, em = (int(g) for g in window.groups())
        start = datetime(
            day.year, day.month, day.day, sh, sm, tzinfo=_TEHRAN
        )
        stop = datetime(day.year, day.month, day.day, eh, em, tzinfo=_TEHRAN)
        if stop <= start:  # window crossing midnight on the same page
            stop += timedelta(days=1)
        # The title heading follows the time span inside the same item.
        title_match = _TITLE.search(segment[:4000])
        if not title_match:
            continue
        title = _clean_title(title_match.group(1))
        if not title:
            continue
        rows.append((title, start.astimezone(timezone.utc), stop.astimezone(timezone.utc)))
    return rows


def _fetch_one(args):
    source, day = args
    try:
        page = _fetch_day(source, day)
    except Exception:  # one dead request must not lose the other day/site
        return []
    return _parse_day(page, day)


def xmltv_for(source: LiveSource, canonical_ids: set[str], now: datetime) -> bytes:
    """Build XMLTV for one broadcaster's requested ids from its public pages."""
    emit_ids = [i for i in source.ids if i in canonical_ids]
    if not emit_ids:
        raise ValueError(f"No requested {source.label} channels")
    tehran_now = now.astimezone(_TEHRAN)
    days = [
        (tehran_now + timedelta(days=offset)).date()
        for offset in range(_DAYS_AHEAD + 1)
    ]
    jobs = [(source, day) for day in days]
    rows: list[tuple[str, datetime, datetime]] = []
    with ThreadPoolExecutor(max_workers=min(4, len(jobs))) as pool:
        for day_rows in pool.map(_fetch_one, jobs):
            rows.extend(day_rows)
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
    if programmes == 0:
        raise ValueError(f"{source.label} returned no usable schedules")
    return ET.tostring(root, encoding="utf-8", xml_declaration=True)


def voa_xmltv(canonical_ids: set[str], now: datetime, aliases: dict[str, str]) -> bytes:
    """XMLTV for VOA Persian TV (the shared live-source builder contract)."""
    del aliases  # name-based sources do not need the telewebion slug table
    return xmltv_for(SOURCES[0], canonical_ids, now)


def farda_xmltv(canonical_ids: set[str], now: datetime, aliases: dict[str, str]) -> bytes:
    """XMLTV for Radio Farda TV (the shared live-source builder contract)."""
    del aliases  # name-based sources do not need the telewebion slug table
    return xmltv_for(SOURCES[1], canonical_ids, now)
