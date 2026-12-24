"""Forward-looking IRIB schedules from the official Sepehr EPG API.

``sepehrapi.sepehrtv.ir`` is the API behind Sepehr, IRIB's own programme
guide service and official apps. Unlike every other public Persian source
investigated (Telewebion's kandoo API publishes only an aired log that
trails the broadcast by an hour or two; the community kgkaku feed is a
scrape that oscillates between healthy and nearly empty files), the Sepehr
``/epg/tvprogram`` endpoint returns the *published schedule* of a channel
for a requested date — today and the days ahead — with epoch-millisecond
start times and durations.

Authentication is OAuth1 HMAC-SHA1 with the consumer credentials that are
embedded in the publicly distributed Sepehr Android application (they are
public by construction, the app ships them to every device). The channel-id
table below was verified against live API responses by the public
Samhouston010/sepehr-irib-epg project (its discovered_ids.json records real
programme samples such as "صبح بخیر ایران" for channel 31 = tv1); ids are
mapped to playlist channel ids through the same verified slug table used
elsewhere in the project, so only exact ``.ir`` ids are ever produced.

Every call is best-effort: any channel or date that fails is skipped, and
when nothing at all can be fetched the caller keeps its previous guide.
"""

from __future__ import annotations

import base64
import hashlib
import hmac
import json
import secrets
import xml.etree.ElementTree as ET
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta, timezone
from urllib.parse import quote, urlencode
from urllib.request import Request

from .network_safety import open_public_url

API_BASE = "https://sepehrapi.sepehrtv.ir/beta/v0"
# Consumer credentials embedded in the public Sepehr Android application.
CONSUMER_KEY = "QKORpgyu9mpw3MZUUwu8Mm4qxYMsXq3L"
CONSUMER_SECRET = "jtroj3hkyjlU06j7MtJimJ1I3PTTpx39"
REQUEST_HEADERS = {
    "User-Agent": "okhttp/4.9.0",
    "Accept": "application/json, text/plain, */*",
    "Origin": "https://sepehrtv.ir",
    "Referer": "https://sepehrtv.ir/",
}
_TEHRAN = timezone(timedelta(hours=3, minutes=30))
_DAYS_AHEAD = 2
_REQUEST_TIMEOUT = 20
_MAX_CHANNELS = 80
_MAX_PROGRAMMES = 200000

# Telewebion/Sepehr channel slug -> Sepehr API channel_id, verified against
# live API responses (see module docstring). Joined with the project's own
# slug -> canonical playlist id table, so nothing here invents an id.
SEPEHR_CHANNEL_IDS: dict[str, int] = {
    "tv1": 31,
    "tv2": 32,
    "tv3": 39,
    "tv4": 37,
    "tehran": 38,
    "varzesh": 51,
    "ofogh": 53,
    "amouzesh": 72,
    "irinn": 42,
    "nasim": 61,
    "namayesh": 45,
    "mostanad": 44,
    "ifilm": 57,
    "quran": 46,
    "salamat": 15701,
    "pooya": 50,
    "omid": 59,
    "irinn2": 283884,
    "faratar": 196462,
    "abadan": 15676,
    "aftab": 15674,
    "atrak": 47,
    "eshragh": 15665,
    "esfahan": 15666,
    "alborz": 36,
    "ilam": 15667,
    "baran": 15705,
    "jahanbin": 40,
    "khorasanrazavi": 15679,
    "khalijefars": 15662,
    "dena": 15668,
    "zagros": 15675,
    "sabalan": 15708,
    "semnan": 54,
    "sahand": 15709,
    "fars": 15663,
    "qazvin": 15707,
    "mahabad": 15677,
    "hamoon": 15684,
    "sina": 15659,
    "kordestan": 15658,
    "taban": 15710,
    "sepehr": 49,
    "sabz": 15661,
    "makran": 350753,
    "golkhane": 279429,
    "labbayk": 15656,
    # Verified against the public /channels/tv list of the Sepehr API and the
    # real schedule rows each id returned (2026-12-23): تماشا and the rest of
    # the IRIB family the published playlists carry under raw iptv-org ids.
    "hdtest": 55,  # Tamasha.ir is published under the kgkaku-style id hdtest
    "tamasha": 55,
    "ara": 15704,
    "bushehr": 15670,
    "tv1plus": 350513,
    "kerman": 15664,
    "khoozestan": 43,
    "kish": 15678,
    "noor": 15706,
    "razavi": 181453,
    "velayat": 173931,
    "alalam": 70,
    "alalamnews": 70,
    "hispan": 15657,
    "presstv": 63,
    "ifilmarabic": 15671,
    "ifilmen": 60,
    "ifilm2": 15669,
    "alkosar": 65,
    "karoon": 350228,
    "habib": 30685,
    "aflak": 15675,
    "azarbayjangharbi": 15673,
    # Verified 2026-12-24 against the Sepehr /channels/tv census (probe run
    # 51564753878): uid rooyatv, name رویا — the Persian feed of Roya TV,
    # published in the playlists verbatim as RoyaTV.ir. Today's schedule is
    # the API's standard all-day placeholder, like many covered IRIB ids, so
    # this entry is the bounded fallback for the dedicated iptv-epg.org IR
    # guide; the exact census uid is the only evidence used.
    "rooyatv": 194387,
}


def urlopen(request, timeout):
    """Patchable seam; production calls are public-IP pinned like all EPG IO."""
    return open_public_url(request, timeout, follow_redirects=True)


def _percent(value: str) -> str:
    return quote(str(value), safe="~")


def _oauth_header(method: str, url: str) -> str:
    """Build an OAuth1 HMAC-SHA1 Authorization header (RFC 5849)."""
    base, _, query = url.partition("?")
    params = {}
    if query:
        for pair in query.split("&"):
            if "=" in pair:
                key, _, value = pair.partition("=")
                params[key] = value
    oauth = {
        "oauth_consumer_key": CONSUMER_KEY,
        "oauth_nonce": secrets.token_urlsafe(24)[:32],
        "oauth_signature_method": "HMAC-SHA1",
        "oauth_timestamp": str(int(datetime.now(timezone.utc).timestamp())),
        "oauth_token": "",
        "oauth_version": "1.0",
    }
    merged = {**params, **oauth}
    param_string = "&".join(
        f"{_percent(key)}={_percent(value)}" for key, value in sorted(merged.items())
    )
    base_string = "&".join((method.upper(), _percent(base), _percent(param_string)))
    signing_key = f"{_percent(CONSUMER_SECRET)}&"
    digest = hmac.new(signing_key.encode(), base_string.encode(), hashlib.sha1).digest()
    signature = base64.b64encode(digest).decode()
    oauth["oauth_signature"] = signature
    return "OAuth " + ", ".join(
        f'{_percent(key)}="{_percent(value)}"' for key, value in oauth.items()
    )


def _api_json(channel_id: int, date_str: str) -> list[dict]:
    url = API_BASE + "/epg/tvprogram?" + urlencode({"channel_id": channel_id, "date": date_str})
    headers = dict(REQUEST_HEADERS)
    headers["Authorization"] = _oauth_header("GET", url)
    request = Request(url, headers=headers)
    with urlopen(request, timeout=_REQUEST_TIMEOUT) as response:
        raw = response.read(8 * 1024 * 1024)
        if response.headers.get("Content-Encoding", "").lower() == "gzip" or raw[:2] == b"\x1f\x8b":
            import gzip

            raw = gzip.decompress(raw)
        payload = json.loads(raw.decode("utf-8"))
    if not isinstance(payload, dict):
        return []
    items = payload.get("list")
    return items if isinstance(items, list) else []


def _programme_rows(item) -> tuple[str, datetime, datetime] | None:
    """Validate one API row into (title, start, stop) or None."""
    if not isinstance(item, dict):
        return None
    title = str(item.get("title") or "").strip()
    start_ms = item.get("start")
    duration = item.get("duration")
    if not title or not isinstance(start_ms, (int, float)) or start_ms <= 0:
        return None
    if not isinstance(duration, (int, float)) or duration <= 0:
        duration = 30
    start = datetime.fromtimestamp(start_ms / 1000, tz=timezone.utc)
    stop = start + timedelta(minutes=float(duration))
    return title, start, stop


def _fetch_one(item):
    channel_id, canonical_id, dates = item
    rows = []
    for date_str in dates:
        try:
            items = _api_json(channel_id, date_str)
        except Exception:  # One dead request must not lose the other dates.
            continue
        for entry in items:
            row = _programme_rows(entry)
            if row is not None:
                rows.append(row)
    return channel_id, canonical_id, rows


def xmltv(canonical_ids: set[str], now: datetime, aliases: dict[str, str]) -> bytes:
    """Build bounded XMLTV for the requested IRIB ids from the live API.

    ``aliases`` maps telewebion channel slugs to canonical playlist ids; the
    request set is the intersection of the published playlists' tvg-ids with
    the verified slug and channel-id tables, so cost is bounded and no id is
    ever invented.
    """
    wanted: dict[int, str] = {}
    emit: dict[int, list[str]] = {}
    for slug, canonical_id in aliases.items():
        channel_id = SEPEHR_CHANNEL_IDS.get(slug)
        if not channel_id:
            continue
        # The playlist may reference the channel by its canonical id or by the
        # raw telewebion slug (kgkaku-style short ids); both are emitted under
        # the exact requested id so the playlist channel matches either way.
        # Several slugs can share one Sepehr channel (hdtest/tamasha, alalam/
        # alalamnews), so the emit list is a union, never an overwrite.
        emit_ids = [i for i in (canonical_id, slug) if i in canonical_ids]
        if emit_ids:
            wanted.setdefault(channel_id, canonical_id)
            bucket = emit.setdefault(channel_id, [])
            for emit_id in emit_ids:
                if emit_id not in bucket:
                    bucket.append(emit_id)
    if not wanted:
        raise ValueError("No requested Sepehr channels")
    if len(wanted) > _MAX_CHANNELS:
        wanted = dict(list(wanted.items())[:_MAX_CHANNELS])
    tehran_now = now.astimezone(_TEHRAN)
    dates = [
        (tehran_now + timedelta(days=offset)).date().isoformat()
        for offset in range(_DAYS_AHEAD + 1)
    ]
    items = [(cid, tid, dates) for cid, tid in wanted.items()]
    root = ET.Element("tv")
    programmes = 0
    covered: set[str] = set()
    with ThreadPoolExecutor(max_workers=min(6, len(items))) as pool:
        results = list(pool.map(_fetch_one, items))
    # Channel declarations must precede programmes in document order: the
    # extraction pipeline treats a programme as orphaned until its channel id
    # has been declared earlier in the stream.
    for channel_id, canonical_id, rows in results:
        if rows:
            covered.update(emit[channel_id])
    if not covered:
        raise ValueError("Sepehr returned no usable schedules")
    for emit_id in sorted(covered):
        channel = ET.SubElement(root, "channel", {"id": emit_id})
        ET.SubElement(channel, "display-name").text = emit_id
    for channel_id, canonical_id, rows in results:
        for title, start, stop in rows:
            if programmes >= _MAX_PROGRAMMES:
                break
            for emit_id in emit[channel_id]:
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
                programmes += 1
    return b'<?xml version="1.0" encoding="UTF-8"?>\n' + ET.tostring(root, encoding="utf-8")
