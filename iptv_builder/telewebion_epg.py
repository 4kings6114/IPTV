"""Real IRIB programme schedules from Telewebion's anonymous EPG API.

Persian EPG coverage has always been the weakest part of the playlist: the
published guides either use short feed ids that do not match the playlist,
carry no fresh programmes, or oscillate between good and nearly empty
scrapes. Telewebion — IRIB's own streaming platform — exposes the real
schedule of its national and provincial channels through an anonymous,
unauthenticated JSON API that two independent public projects already build
on in production (kgkaku/IRIB-Live-Channels-Playlist and
Samhouston010/persian-tv, both auto-updated as of December 2026).

This module turns that API into a bounded XMLTV document for exactly the
channel ids the published playlists use (``IRIB1.ir``, ``VarzeshTV.ir`` …).
Times returned by the API are Tehran wall-clock times (+03:30), verified
against named news bulletins (\"اخبار ساعت ۲:۰۰\" starts at 02:00 API time, so
the values cannot be UTC); they are emitted with an explicit +0330 offset
so every absolute instant is correct. The output still passes through the
regular ``project_epg`` extraction pipeline, which re-validates channel ids,
time windows and size limits before anything is published.
"""

from __future__ import annotations

import json
import xml.etree.ElementTree as ET
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta, timezone
from urllib.parse import urlencode
from urllib.request import Request

from .network_safety import open_public_url

API_URL = "https://gateway.telewebion.net/kandoo/channel/getChannelEpisodesByDate/"
# The gateway serves the Android TV application; these headers identify it.
API_HEADERS = {
    "User-Agent": "Telewebion-AndroidTV-2.3.5(135)-TELEWEBION_TV-_release",
    "X-APP-VERSION": "135",
    "X-OS": "AndroidTV",
}
_TEHRAN = timezone(timedelta(hours=3, minutes=30))
_MAX_EPISODES_PER_CHANNEL = 300
_MAX_CHANNELS = 80
_MAX_PROGRAMMES = 200000

# Verified telewebion/kandoo channel slug -> canonical playlist id
# (the same table drives the kgkaku feed's source-scoped aliases).
TELEWEBION_IRIB_ALIASES: dict[str, str] = {
    "tv1": "IRIB1.ir",
    "tv1plus": "IRIB1Plus.ir",
    "tv2": "IRIB2.ir",
    "tv3": "IRIB3.ir",
    "tv4": "IRIB4.ir",
    "irinn": "IRINN.ir",
    "irinn2": "IRINN2.ir",
    "nasim": "Nasim.ir",
    "varzesh": "VarzeshTV.ir",
    "hdtest": "Tamasha.ir",
    "pooya": "PooyaTV.ir",
    "ifilm": "iFilmPersian.ir",
    "namayesh": "NamayeshTV.ir",
    "tehran": "TehranTV.ir",
    "mostanad": "IRIBMostanad.ir",
    "quran": "QuranTV.ir",
    "amouzesh": "AmouzeshTV.ir",
    "salamat": "SalamatTV.ir",
    "ofogh": "OfoghTV.ir",
    "omid": "IRIBOmid.ir",
    "faratar": "IRIBUHD.ir",
    "sport1": "TelewebionSport1.ir",
    "sport2": "TelewebionSport2.ir",
    "sport3": "TelewebionSport3.ir",
    "abadan": "AbadanTV.ir",
    "aflak": "AflakTV.ir",
    "aftab": "AftabTV.ir",
    "alborz": "AlborzTV.ir",
    "atrak": "AtrakTV.ir",
    "azarbayjangharbi": "WestAzerbaijanTV.ir",
    "baran": "BaranTV.ir",
    "bushehr": "BoushehrTV.ir",
    "dena": "DenaTV.ir",
    "esfahan": "IsfahanTV.ir",
    "eshragh": "EshraghNetwork.ir",
    "fars": "FarsTV.ir",
    "golkhane": "GolkhaneTv.ir",
    "hamoon": "HamoonTV.ir",
    "ilam": "IlamTV.ir",
    "jahanbin": "JahanbinTV.ir",
    "karoon": "KaroonTV.ir",
    "kerman": "KermanTV.ir",
    "khalijefars": "KhalijeFarsTV.ir",
    "khavaran": "KhavaranTV.ir",
    "khoozestan": "KhozestanTV.ir",
    "khorasanrazavi": "KhorasanRazaviTV.ir",
    "kish": "KishTV.ir",
    "kordestan": "KordestanTV.ir",
    "labbayk": "LabbaykTV.ir",
    "mahabad": "MahabadTV.ir",
    "makran": "MakranTV.ir",
    "noor": "NoorTV.ir",
    "qazvin": "QazvinTV.ir",
    "razavi": "RazaviTV.ir",
    "sabalan": "SabalanTV.ir",
    "sabz": "SabzTV.ir",
    "sahand": "SahandTV.ir",
    "semnan": "SemnanTV.ir",
    "sina": "HamedanTV.ir",
    "taban": "YazdTV.ir",
    "tabarestan": "TabarestanTV.ir",
    "zagros": "ZagrosTV.ir",
    # Added 2026-12-23 after verifying the Sepehr /channels/tv list and real
    # schedule rows for every id; each canonical id below is present verbatim
    # in the published playlists (including raw iptv-org ids with suffixes).
    "tamasha": "Tamasha.ir",
    "ara": "AraTV.ir",
    "velayat": "VelayatTV.ir",
    "alalam": "AlAlam.ir",
    "alalamnews": "AlalamNewsChannel.ir",
    "hispan": "HispanTV.ir",
    "presstv": "PressTV.ir@SD",
    "ifilmarabic": "iFilmArabic.ir@SD",
    "ifilmen": "iFilmEnglish.ir@SD",
    "ifilm2": "iFilm2.ir@SD",
    "alkosar": "AlKawtharTV.ir",
    "habib": "HabibTV.ir",
    # Verified 2026-12-24 against the Sepehr /channels/tv census: uid rooyatv
    # (id 194387, name رویا) is the Persian feed of Roya TV that the published
    # playlist carries verbatim as RoyaTV.ir (iptv-org database: country IR,
    # languages fas, Asia/Tehran). The exact uid is the only evidence used.
    "rooyatv": "RoyaTV.ir",
}



def urlopen(request, timeout):
    """Patchable seam; production calls are public-IP pinned like all EPG IO."""
    return open_public_url(request, timeout, follow_redirects=True)


def _api_json(slug: str, from_date: str, to_date: str) -> list[dict]:
    query = urlencode(
        {
            "ChannelDescriptor": slug,
            "IsClip": "false",
            "FromDate": from_date,
            "ToDate": to_date,
            "First": _MAX_EPISODES_PER_CHANNEL,
            "Offset": 0,
        }
    )
    request = Request(API_URL + "?" + query, headers=API_HEADERS)
    with urlopen(request, timeout=30) as response:
        payload = json.loads(response.read(4 * 1024 * 1024).decode("utf-8"))
    body = payload.get("body", {}) if isinstance(payload, dict) else {}
    channel_rows = body.get("queryChannel") if isinstance(body, dict) else None
    if not isinstance(channel_rows, list) or not channel_rows:
        return []
    episodes = channel_rows[0].get("episodes") if isinstance(channel_rows[0], dict) else None
    return episodes if isinstance(episodes, list) else []


def _tehran_time(raw: object) -> datetime | None:
    """Parse an API timestamp (Tehran wall clock, no offset) to aware time."""
    if not isinstance(raw, str) or len(raw) < 19:
        return None
    try:
        naive = datetime.strptime(raw[:19], "%Y-%m-%dT%H:%M:%S")
    except ValueError:
        return None
    return naive.replace(tzinfo=_TEHRAN)


def _episode_rows(episode: dict) -> tuple[str, datetime, datetime, str] | None:
    """Validate one API episode into (title, start, stop, sub_title) or None."""
    if not isinstance(episode, dict):
        return None
    start = _tehran_time(episode.get("started_at"))
    stop = _tehran_time(episode.get("ended_at"))
    if start is None or stop is None or stop <= start:
        return None
    program = episode.get("program") if isinstance(episode.get("program"), dict) else {}
    title = str(program.get("title") or "").strip() or str(episode.get("title") or "").strip()
    if not title:
        return None
    sub_title = str(episode.get("title") or "").strip()
    if sub_title == title:
        sub_title = ""
    return title, start, stop, sub_title


def _fetch_one(item):
    slug, canonical_id, from_date, to_date = item
    try:
        episodes = _api_json(slug, from_date, to_date)
    except Exception:  # One dead slug must not lose the other channels.
        return slug, []
    rows = []
    for episode in episodes[:_MAX_EPISODES_PER_CHANNEL]:
        row = _episode_rows(episode)
        if row is not None:
            rows.append(row)
    return slug, rows


def xmltv(canonical_ids: set[str], now: datetime, aliases: dict[str, str]) -> bytes:
    """Build bounded XMLTV for the requested IRIB ids from the live API.

    ``aliases`` maps telewebion channel slugs to canonical playlist ids (the
    same verified table used for the kgkaku feed). Only requested ids are
    fetched, so the cost is bounded by what the published playlists contain.
    """
    wanted = {}
    emit = {}
    for slug, canonical_id in aliases.items():
        if not (slug and canonical_id):
            continue
        # The playlist may reference the channel by its canonical id or by the
        # raw telewebion slug (kgkaku-style short ids); both are emitted under
        # the exact requested id so the playlist channel matches either way.
        emit_ids = [i for i in (canonical_id, slug) if i in canonical_ids]
        if emit_ids:
            wanted.setdefault(slug, canonical_id)
            emit[slug] = emit_ids
    if not wanted:
        raise ValueError("No requested Telewebion channels")
    if len(wanted) > _MAX_CHANNELS:
        wanted = dict(list(wanted.items())[:_MAX_CHANNELS])
    tehran_now = now.astimezone(_TEHRAN)
    from_date = (tehran_now - timedelta(days=2)).date().isoformat()
    to_date = (tehran_now + timedelta(days=1)).date().isoformat()
    items = [(slug, cid, from_date, to_date) for slug, cid in wanted.items()]
    root = ET.Element("tv")
    programmes = 0
    with ThreadPoolExecutor(max_workers=min(6, len(items))) as pool:
        results = list(pool.map(_fetch_one, items))
    # Channel declarations must precede programmes in document order: the
    # extraction pipeline treats a programme as orphaned until its channel id
    # has been declared earlier in the stream.
    covered_emit = set()
    for slug, rows in results:
        if rows:
            covered_emit.update(emit[slug])
    if not covered_emit:
        raise ValueError("Telewebion returned no usable schedules")
    for emit_id in sorted(covered_emit):
        channel = ET.SubElement(root, "channel", {"id": emit_id})
        ET.SubElement(channel, "display-name").text = emit_id
    for slug, rows in results:
        for title, start, stop, sub_title in rows:
            if programmes >= _MAX_PROGRAMMES:
                break
            for emit_id in emit[slug]:
                programme = ET.SubElement(
                    root,
                    "programme",
                    {
                        "start": start.strftime("%Y%m%d%H%M%S +0330"),
                        "stop": stop.strftime("%Y%m%d%H%M%S +0330"),
                        "channel": emit_id,
                    },
                )
                ET.SubElement(programme, "title", {"lang": "fa"}).text = title
                if sub_title:
                    ET.SubElement(programme, "sub-title", {"lang": "fa"}).text = sub_title
                programmes += 1
    return b'<?xml version="1.0" encoding="UTF-8"?>\n' + ET.tostring(root, encoding="utf-8")
