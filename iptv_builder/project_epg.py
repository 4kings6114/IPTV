"""Create a bounded XMLTV guide for published playlists, without inventing schedules.

Sources are public third-party guides; only exact or resolution-only feed IDs
are matched. The output goes to the Actions cache/Pages, never to Git history.
Alongside the plain XMLTV URLs, ``TELEWEBION_EPG_SOURCE`` is an in-process
source that renders real IRIB schedules from Telewebion's anonymous EPG API
(see telewebion_epg.py) and feeds them through the same validation pipeline.
"""

import argparse
import gzip
import hashlib
import json
import os
import re
import tempfile
import xml.etree.ElementTree as ET
import zlib
from concurrent.futures import ProcessPoolExecutor, ThreadPoolExecutor
from datetime import datetime, timedelta, timezone
from pathlib import Path
from urllib.request import Request

from . import telewebion_epg
from .epg import _XMLReader, xmltv_time
from .m3u import canonical_xmltv_ids, parse, stable_id
from .network_safety import open_public_url
from .storage import atomic_write, json_text, read_json

# In-process pseudo-source: telewebion_epg.xmltv() renders real IRIB
# schedules for the requested playlist ids from Telewebion's anonymous API.
TELEWEBION_EPG_SOURCE = "telewebion://gateway.telewebion.net/kandoo/channel/getChannelEpisodesByDate"

SOURCES = (
    "https://raw.githubusercontent.com/SandObserver/live-tv-guide/main/output/iranintl.xml",
    "https://raw.githubusercontent.com/kgkaku/IRIB-Live-Channels-Playlist/main/epg.xml",
    "https://raw.githubusercontent.com/Samhouston010/persiana-tv-epg/main/persiana.xml.gz",
    "https://fehmi.github.io/world-epg/guide.xml.gz",
    "https://raw.githubusercontent.com/TurboSpeedAlmighty/EPG/guides/us.xml.gz",
    "https://raw.githubusercontent.com/TurboSpeedAlmighty/EPG/guides/mx.xml.gz",
    "https://raw.githubusercontent.com/mosesmrima/tv-epg/data/guide.xml.gz",
    "https://raw.githubusercontent.com/marker718/iptv-guide/guide/guide.xml.gz",
    "https://agpulkit95.github.io/ccgtv-epg/guide_in.xml.gz",
    # Dedicated Indian EPG feeds for compact indian/guide.xml.gz and dashboard Now/Next.
    "https://raw.githubusercontent.com/mitthu786/tvepg/main/jiotv/epg.xml.gz",
    "https://epgshare01.online/epgshare01/epg_ripper_IN1.xml.gz",
    "https://epgshare01.online/epgshare01/epg_ripper_IN4.xml.gz",
    # Compact FAST channel guides (Pluto TV & Samsung TV+ matching jmp2.uk IDs via direct raw mirror).
    "https://raw.githubusercontent.com/matthuisman/i.mjh.nz/master/PlutoTV/us.xml.gz",
    "https://raw.githubusercontent.com/matthuisman/i.mjh.nz/master/PlutoTV/gb.xml.gz",
    "https://raw.githubusercontent.com/matthuisman/i.mjh.nz/master/PlutoTV/it.xml.gz",
    "https://raw.githubusercontent.com/matthuisman/i.mjh.nz/master/PlutoTV/ca.xml.gz",
    "https://raw.githubusercontent.com/matthuisman/i.mjh.nz/master/PlutoTV/es.xml.gz",
    "https://raw.githubusercontent.com/matthuisman/i.mjh.nz/master/SamsungTVPlus/us.xml.gz",
    "https://raw.githubusercontent.com/matthuisman/i.mjh.nz/master/SamsungTVPlus/gb.xml.gz",
    "https://raw.githubusercontent.com/matthuisman/i.mjh.nz/master/SamsungTVPlus/de.xml.gz",
    "https://raw.githubusercontent.com/matthuisman/i.mjh.nz/master/SamsungTVPlus/fr.xml.gz",
    "https://raw.githubusercontent.com/matthuisman/i.mjh.nz/master/SamsungTVPlus/it.xml.gz",
    "https://raw.githubusercontent.com/matthuisman/i.mjh.nz/master/SamsungTVPlus/es.xml.gz",
    # Lower-priority gap-fillers: existing verified channels keep their source.
    # East Asia regional guides feed the compact eastasia/guide.xml.gz; the main
    # and Indian playlists contain none of these ids, so they stay unaffected.
    "https://iptv-epg.org/files/epg-kr.xml.gz",
    "https://iptv-epg.org/files/epg-tw.xml.gz",
    "https://iptv-epg.org/files/epg-th.xml.gz",
    "https://iptv-epg.org/files/epg-hk.xml.gz",
    "https://iptv-epg.org/files/epg-cn.xml.gz",
    "https://iptv-epg.org/files/epg-jp.xml.gz",
    "https://epgshare01.online/epgshare01/epg_ripper_KR1.xml.gz",
    "https://epgshare01.online/epgshare01/epg_ripper_JP1.xml.gz",
    "https://epgshare01.online/epgshare01/epg_ripper_JP2.xml.gz",
    "https://epgshare01.online/epgshare01/epg_ripper_HK1.xml.gz",
    "https://epgshare01.online/epgshare01/epg_ripper_MN1.xml.gz",
    "https://raw.githubusercontent.com/wizakorhd/iptv/main/guide.xml.gz",
    "https://raw.githubusercontent.com/kozmali/sk-cz-epg/main/epg.xml.gz",
    "https://raw.githubusercontent.com/acidjesuz/epg-pl-pjm4h/main/pl_guide.xml.gz",
    "https://raw.githubusercontent.com/Brock92/ITVX-EPG/main/guide.xml.gz",
    "https://raw.githubusercontent.com/masonkarle/iptv/guide/guide.xml.gz",
    "https://raw.githubusercontent.com/hadjiboyhmc-bit/my-tv/playlists/guides/guide.xml.gz",
    # Live-verified epgshare01 country guides (runs 47565789411 & 47568832610).
    "https://epgshare01.online/epgshare01/epg_ripper_RO1.xml.gz",
    "https://epgshare01.online/epgshare01/epg_ripper_CL1.xml.gz",
    "https://epgshare01.online/epgshare01/epg_ripper_BR1.xml.gz",
    "https://epgshare01.online/epgshare01/epg_ripper_MX1.xml.gz",
    "https://epgshare01.online/epgshare01/epg_ripper_CO1.xml.gz",
    "https://epgshare01.online/epgshare01/epg_ripper_PE1.xml.gz",
    "https://epgshare01.online/epgshare01/epg_ripper_GR1.xml.gz",
    "https://epgshare01.online/epgshare01/epg_ripper_PT1.xml.gz",
    "https://epgshare01.online/epgshare01/epg_ripper_FI1.xml.gz",
    "https://epgshare01.online/epgshare01/epg_ripper_CH1.xml.gz",
    "https://epgshare01.online/epgshare01/epg_ripper_IE1.xml.gz",
    "https://epgshare01.online/epgshare01/epg_ripper_BE2.xml.gz",
    # --- Live-verified additional EPG feeds (58 sources, +418 marginal channels) ---
    # Fresh daily GitHub XMLTV guides using iptv-org channel IDs (5 sources).
    "https://raw.githubusercontent.com/asbirdsell/tivimate-epg/main/guide.xml.gz",
    "https://raw.githubusercontent.com/jason50021-eng/iptv-epg/guide/guide.xml.gz",
    "https://raw.githubusercontent.com/LITUATUI/M3UPT/main/EPG/epg-m3upt.xml.gz",
    "https://raw.githubusercontent.com/norbeex34/epg-argentina/main/epg/guia.xml.gz",
    "https://kaimandura.github.io/epg-de/DE-MASTER.xml.gz",
    # Additional Pluto TV FAST regions with exact hex24 channel IDs (2 sources).
    "https://raw.githubusercontent.com/matthuisman/i.mjh.nz/master/PlutoTV/ar.xml.gz",
    "https://raw.githubusercontent.com/matthuisman/i.mjh.nz/master/PlutoTV/se.xml.gz",
    # Open-EPG daily country guides — fetched server-side 2x/day (30 sources).
    "https://www.open-epg.com/files/hungary.xml.gz",
    "https://www.open-epg.com/files/russia.xml.gz",
    "https://www.open-epg.com/files/unitedstates.xml.gz",
    "https://www.open-epg.com/files/poland.xml.gz",
    "https://www.open-epg.com/files/italy.xml.gz",
    "https://www.open-epg.com/files/brazil.xml.gz",
    "https://www.open-epg.com/files/turkey.xml.gz",
    "https://www.open-epg.com/files/australia.xml.gz",
    "https://www.open-epg.com/files/spain.xml.gz",
    "https://www.open-epg.com/files/france.xml.gz",
    "https://www.open-epg.com/files/belgium.xml.gz",
    "https://www.open-epg.com/files/czech.xml.gz",
    "https://www.open-epg.com/files/mexico.xml.gz",
    "https://www.open-epg.com/files/ukraine.xml.gz",
    "https://www.open-epg.com/files/canada.xml.gz",
    "https://www.open-epg.com/files/germany.xml.gz",
    "https://www.open-epg.com/files/greece.xml.gz",
    "https://www.open-epg.com/files/denmark.xml.gz",
    "https://www.open-epg.com/files/switzerland.xml.gz",
    "https://www.open-epg.com/files/austria.xml.gz",
    "https://www.open-epg.com/files/chile.xml.gz",
    "https://www.open-epg.com/files/bulgaria.xml.gz",
    "https://www.open-epg.com/files/netherlands.xml.gz",
    "https://www.open-epg.com/files/unitedkingdom.xml.gz",
    "https://www.open-epg.com/files/argentina.xml.gz",
    "https://www.open-epg.com/files/romania.xml.gz",
    "https://www.open-epg.com/files/norway.xml.gz",
    "https://www.open-epg.com/files/finland.xml.gz",
    "https://www.open-epg.com/files/colombia.xml.gz",
    "https://www.open-epg.com/files/peru.xml.gz",
    # IPTV-EPG.org daily country guides (14 sources).
    "https://iptv-epg.org/files/epg-ua.xml.gz",
    "https://iptv-epg.org/files/epg-us.xml.gz",
    "https://iptv-epg.org/files/epg-es.xml.gz",
    "https://iptv-epg.org/files/epg-at.xml.gz",
    "https://iptv-epg.org/files/epg-br.xml.gz",
    "https://iptv-epg.org/files/epg-mx.xml.gz",
    "https://iptv-epg.org/files/epg-fi.xml.gz",
    "https://iptv-epg.org/files/epg-hu.xml.gz",
    "https://iptv-epg.org/files/epg-de.xml.gz",
    "https://iptv-epg.org/files/epg-ca.xml.gz",
    "https://iptv-epg.org/files/epg-dk.xml.gz",
    "https://iptv-epg.org/files/epg-gr.xml.gz",
    "https://iptv-epg.org/files/epg-ro.xml.gz",
    "https://iptv-epg.org/files/epg-it.xml.gz",
    # Iran country guide (4 channels incl. exact id RoyaTV.ir, verified from
    # runners 2026-12-24: 155 fresh programmes under the playlist's own id).
    "https://iptv-epg.org/files/epg-ir.xml.gz",
    # Additional epgshare01 country feeds matched via canonical XMLTV IDs (7 sources).
    "https://epgshare01.online/epgshare01/epg_ripper_ES1.xml.gz",
    "https://epgshare01.online/epgshare01/epg_ripper_RO2.xml.gz",
    "https://epgshare01.online/epgshare01/epg_ripper_HU1.xml.gz",
    "https://epgshare01.online/epgshare01/epg_ripper_IT1.xml.gz",
    "https://epgshare01.online/epgshare01/epg_ripper_TR3.xml.gz",
    "https://epgshare01.online/epgshare01/epg_ripper_PL1.xml.gz",
    "https://epgshare01.online/epgshare01/epg_ripper_AU1.xml.gz",
    # User-provided, lower-priority gap-fill candidates. Existing exact matches win;
    # every feed remains subject to the same size, XMLTV, freshness and ID checks.
    "https://epgshare01.online/epgshare01/epg_ripper_US2.xml.gz",
    "https://epgshare01.online/epgshare01/epg_ripper_UK1.xml.gz",
    "https://epg.lat/files/ae.xml.gz",
    "https://epgshare01.online/epgshare01/epg_ripper_CA2.xml.gz",
    "https://epgshare01.online/epgshare01/epg_ripper_DE1.xml.gz",
    "https://epgshare01.online/epgshare01/epg_ripper_FR1.xml.gz",
    "https://epg.lat/files/tr.xml.gz",
    "https://epg.lat/files/ua.xml.gz",
    "https://epg.lat/files/au.xml.gz",
    "https://epg.lat/files/br.xml.gz",
    "https://epg.lat/files/pl.xml.gz",
)

# Exact, verified 1-to-1 source-scoped XMLTV channel slug aliases (never name guessing,
# never applied across unrelated feeds, never collapses @Regional feeds).
_TELEWEBION_IRIB_ALIASES = telewebion_epg.TELEWEBION_IRIB_ALIASES

SOURCE_CHANNEL_ALIASES: dict[str, dict[str, str]] = {
    "https://raw.githubusercontent.com/kgkaku/IRIB-Live-Channels-Playlist/main/epg.xml": _TELEWEBION_IRIB_ALIASES,
}

MAX_DOWNLOAD = 64 * 1024 * 1024
MAX_EXPANDED = 512 * 1024 * 1024
MAX_PROGRAMMES = 2000000
MAX_OUTPUT = 384 * 1024 * 1024


def file_digest(path):
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        while chunk := stream.read(65536):
            digest.update(chunk)
    return digest.hexdigest()


def targets(paths):
    found = {}
    groups = {}
    counts = {}
    for label, path in paths.items():
        if not path.is_file():
            groups[label] = set()
            counts[label] = {"entries": 0, "without_id": 0, "available": False}
            continue
        channels = parse(path.read_text(encoding="utf-8"))
        groups[label] = set()
        counts[label] = {"entries": len(channels), "without_id": 0, "available": True}
        for channel in channels:
            output_id = channel.attrs.get("tvg-id", "").strip()
            if not output_id or len(output_id) > 256 or any(c in output_id for c in '\r\n\0"'):
                counts[label]["without_id"] += 1
                continue
            groups[label].add(output_id)
            item = found.setdefault(
                output_id, {"name": channel.name, "keys": set(), "canon": set(), "exact": set()}
            )
            item["keys"].add(stable_id(output_id))
            item["exact"].add(output_id.casefold())
            for canon_key, _ in canonical_xmltv_ids(output_id):
                item["canon"].add(canon_key)
            if channel.channel_id:
                item["keys"].add(stable_id(channel.channel_id))
                item["exact"].add(channel.channel_id.casefold())
                for canon_key, _ in canonical_xmltv_ids(channel.channel_id):
                    item["canon"].add(canon_key)
    return found, groups, counts


def urlopen(request, timeout):
    """Patchable test seam; production EPG downloads are public-IP pinned."""
    return open_public_url(request, timeout, follow_redirects=True)


def download(url, path):
    request = Request(url, headers={"User-Agent": "IPTV-Project-EPG/1.0"})
    total = 0
    with urlopen(request, timeout=45) as response, path.open("wb") as output:
        while True:
            chunk = response.read(65536)
            if not chunk:
                break
            total += len(chunk)
            if total > MAX_DOWNLOAD:
                raise ValueError("Guide download exceeds limit")
            output.write(chunk)
    if not total:
        raise ValueError("Empty guide")


def xml_events(path):
    with path.open("rb") as raw:
        signature = raw.read(2)
        raw.seek(0)
        with gzip.GzipFile(fileobj=raw) if signature == b"\x1f\x8b" else raw as stream:
            parser = ET.iterparse(_XMLReader(stream, MAX_EXPANDED), events=("start", "end"))
            try:
                _, root = next(parser)
            except StopIteration as exc:
                raise ValueError("Empty XMLTV") from exc
            if root.tag != "tv":
                raise ValueError("Invalid XMLTV root")
            for event, element in parser:
                if event == "end" and element.tag in ("channel", "programme"):
                    yield element
                    element.clear()
                    root.clear()


def programme_time(element, now):
    start, stop = xmltv_time(element.get("start", "")), xmltv_time(element.get("stop", ""))
    if not start or not stop or stop <= start or not element.findtext("title", "").strip():
        return None
    if stop <= now - timedelta(hours=12) or start > now + timedelta(hours=72):
        return None
    return start, stop


def _extract_source(source_path_str, spool_path_str, wanted_keys, wanted_canon, now, aliases=None):
    """Single-pass atomic XMLTV validation and candidate programme spooling.

    Parses the entire source stream once; any DTD, external entity, malformed
    XML, decompression error, or programme-count overflow raises before the
    caller accepts a single byte.
    """
    source_path = Path(source_path_str)
    spool_path = Path(spool_path_str)
    declared = set()
    live_ids = set()
    records = []
    match_cache = {}
    window_end = now + timedelta(hours=24)
    count = 0
    spool_bytes = 0
    max_spool = MAX_OUTPUT * 2
    try:
        with spool_path.open("wb") as spool:
            for element in xml_events(source_path):
                if element.tag == "channel":
                    declared.add(element.get("id", ""))
                    continue
                count += 1
                if count > MAX_PROGRAMMES:
                    raise ValueError("Too many programmes")
                raw_id = element.get("channel", "")
                if raw_id not in declared:
                    continue
                identifier = aliases.get(raw_id.casefold(), raw_id) if aliases else raw_id
                matched = match_cache.get(identifier)
                if matched is None:
                    matched = stable_id(identifier) in wanted_keys or any(
                        ck in wanted_canon
                        for ck, _ in canonical_xmltv_ids(identifier, allow_source_suffix=True)
                    )
                    match_cache[identifier] = matched
                if not matched:
                    continue
                window = programme_time(element, now)
                if not window:
                    continue
                if window[1] > now and window[0] <= window_end:
                    live_ids.add(identifier)
                if identifier != raw_id:
                    element.set("channel", identifier)
                body = ET.tostring(element, encoding="utf-8") + b"\n"
                pos = spool_bytes
                spool_bytes += len(body)
                if spool_bytes > max_spool:
                    raise ValueError("Guide spool exceeds limit")
                spool.write(body)
                records.append((identifier, pos, len(body)))
        if not live_ids:
            spool_path.unlink(missing_ok=True)
            records = []
        return sorted(live_ids), records
    except BaseException:
        spool_path.unlink(missing_ok=True)
        raise
    finally:
        source_path.unlink(missing_ok=True)


def _write_accepted(spool_path, records, id_to_targets, fragment):
    """Emit winning programmes in source document order with atomic MAX_OUTPUT check."""
    written = 0
    if not id_to_targets or not records:
        return 0
    current = fragment.tell()
    with spool_path.open("rb") as spool:
        for identifier, pos, length in records:
            targets_for_id = id_to_targets.get(identifier)
            if not targets_for_id:
                continue
            spool.seek(pos)
            raw_body = spool.read(length)
            parsed = None
            for target in targets_for_id:
                if target == identifier:
                    body = raw_body
                else:
                    if parsed is None:
                        parsed = ET.fromstring(raw_body)
                    parsed.set("channel", target)
                    body = ET.tostring(parsed, encoding="utf-8") + b"\n"
                if current + len(body) > MAX_OUTPUT:
                    raise ValueError("Guide output exceeds limit")
                fragment.write(body)
                current += len(body)
                written += 1
    return written


def _fetch_source(url, path, requested, now, fetch):
    """Fetch one source to `path`; the telewebion pseudo-source is in-process."""
    if url == TELEWEBION_EPG_SOURCE:
        path.write_bytes(
            telewebion_epg.xmltv(set(requested), now, _TELEWEBION_IRIB_ALIASES)
        )
    else:
        fetch(url, path)


def create(paths, destination, sources=SOURCES, now=None, fetch=download):
    """Publish only after complete validation, retaining previous output on failure."""
    now = now or datetime.now(timezone.utc)
    destination.mkdir(parents=True, exist_ok=True)
    requested, groups, counts = targets(paths)
    if not groups.get("main") or not requested:
        raise ValueError("Main playlist missing, empty or has no usable tvg-id")
    reverse = {}
    reverse_canon = {}
    for output_id, item in requested.items():
        for key in item["keys"]:
            reverse.setdefault(key, set()).add(output_id)
        for canon_key in item["canon"]:
            reverse_canon.setdefault(canon_key, set()).add(output_id)
    wanted_keys = frozenset(reverse)
    wanted_canon = frozenset(reverse_canon)
    selected, source_results = set(), []
    with tempfile.TemporaryDirectory(prefix="epg-", dir=destination) as temp:
        temp = Path(temp)
        fragments = temp / "programmes.xml"
        with fragments.open("wb") as fragment:
            parallel = fetch is download and len(sources) > 1
            dl_pool = ThreadPoolExecutor(max_workers=8) if parallel else None
            cpu_pool = None
            if parallel and os.name != "nt":
                try:
                    cpu_pool = ProcessPoolExecutor(max_workers=min(4, os.cpu_count() or 2))
                except (OSError, PermissionError):
                    cpu_pool = None

            def fetch_and_extract(idx, src_url):
                src_path = temp / f"source-{idx}"
                spool_path = temp / f"spool-{idx}"
                _fetch_source(src_url, src_path, requested, now, fetch)
                aliases = SOURCE_CHANNEL_ALIASES.get(src_url)
                if cpu_pool is not None:
                    return cpu_pool.submit(
                        _extract_source,
                        str(src_path),
                        str(spool_path),
                        wanted_keys,
                        wanted_canon,
                        now,
                        aliases,
                    ).result()
                return _extract_source(
                    str(src_path), str(spool_path), wanted_keys, wanted_canon, now, aliases
                )

            futures = (
                {idx: dl_pool.submit(fetch_and_extract, idx, u) for idx, u in enumerate(sources)}
                if dl_pool
                else {}
            )
            try:
                for index, url in enumerate(sources):
                    path = temp / f"source-{index}"
                    spool_path = temp / f"spool-{index}"
                    mark = fragment.tell()
                    try:
                        if dl_pool:
                            live_ids, records = futures[index].result()
                        else:
                            _fetch_source(url, path, requested, now, fetch)
                            live_ids, records = _extract_source(
                                str(path),
                                str(spool_path),
                                wanted_keys,
                                wanted_canon,
                                now,
                                SOURCE_CHANNEL_ALIASES.get(url),
                            )
                        choices = {}
                        for identifier in live_ids:
                            sid = stable_id(identifier)
                            id_fold = identifier.casefold()
                            for target in reverse.get(sid, set()) - selected:
                                tier = 0 if id_fold in requested[target]["exact"] else 1
                                rank = (tier, identifier)
                                if target not in choices or rank < choices[target][0]:
                                    choices[target] = (rank, identifier)
                            for canon_key, quality_stripped in canonical_xmltv_ids(
                                identifier, allow_source_suffix=True
                            ):
                                tier = 3 if quality_stripped else 2
                                rank = (tier, identifier)
                                for target in reverse_canon.get(canon_key, set()) - selected:
                                    if target not in choices or rank < choices[target][0]:
                                        choices[target] = (rank, identifier)
                        live = set(choices)
                        id_to_targets = {}
                        for target in sorted(live):
                            id_to_targets.setdefault(choices[target][1], []).append(target)
                        written = _write_accepted(spool_path, records, id_to_targets, fragment)
                        selected.update(live)
                        source_results.append(
                            {
                                "url": url,
                                "status": "ok",
                                "channels": len(live),
                                "programmes": written,
                            }
                        )
                    except (OSError, ValueError, ET.ParseError, EOFError, zlib.error) as exc:
                        fragment.seek(mark)
                        fragment.truncate()
                        source_results.append(
                            {"url": url, "status": "failed", "error": type(exc).__name__}
                        )
                    finally:
                        path.unlink(missing_ok=True)
                        spool_path.unlink(missing_ok=True)
            finally:
                if dl_pool:
                    dl_pool.shutdown(wait=True)
                if cpu_pool:
                    cpu_pool.shutdown(wait=True)
        if not selected:
            raise ValueError("No current schedules matched; previous guide preserved")
        old = read_json(destination / "coverage.json")
        previous_file = destination / "guide.xml.gz"
        previous = (
            old.get("covered", 0)
            if previous_file.is_file() and old.get("sha256") == file_digest(previous_file)
            else 0
        )
        if type(previous) is int and previous > 0 and len(selected) < previous * 0.7:
            raise ValueError("Guide coverage dropped by over 30%; previous guide preserved")
        report = {
            "generated_at": now.isoformat(),
            "channels_with_id": len(requested),
            "covered": len(selected),
            "playlists": {
                key: {
                    **counts[key],
                    "channels_with_id": len(ids),
                    "covered": len(ids & selected),
                    "missing_ids": sorted(ids - selected),
                }
                for key, ids in groups.items()
            },
            "sources": source_results,
            "matching": "exact channel id, resolution-only variant, explicit country/FCC-affiliate feed variant, or canonical xmltv id; no fuzzy name matching",
        }
        output = temp / "guide.xml.gz"
        with (
            output.open("wb") as raw,
            gzip.GzipFile(filename="", mode="wb", fileobj=raw, mtime=0) as guide,
        ):
            guide.write(
                b'<?xml version="1.0" encoding="UTF-8"?>\n<tv generator-info-name="IPTV Project EPG">\n'
            )
            for identifier in sorted(selected):
                channel = ET.Element("channel", {"id": identifier})
                ET.SubElement(channel, "display-name").text = requested[identifier]["name"]
                guide.write(ET.tostring(channel, encoding="utf-8") + b"\n")
            with fragments.open("rb") as fragment:
                while chunk := fragment.read(65536):
                    guide.write(chunk)
            guide.write(b"</tv>\n")
        # The digest lets staging detect a crash between the two atomic replacements.
        report["sha256"] = file_digest(output)
        # Also build compact region-only XMLTV guides when their channels matched.
        for region, generator in (
            ("indian", "IPTV Project Indian EPG"),
            ("eastasia", "IPTV Project East Asia EPG"),
        ):
            region_ids = groups.get(region, set()) & selected
            if not region_ids:
                continue
            region_out = temp / f"{region}-guide.xml.gz"
            with (
                region_out.open("wb") as raw_in,
                gzip.GzipFile(filename="", mode="wb", fileobj=raw_in, mtime=0) as region_guide,
                gzip.open(output, "rb") as src_guide,
            ):
                region_guide.write(
                    b'<?xml version="1.0" encoding="UTF-8"?>\n'
                    + f'<tv generator-info-name="{generator}">\n'.encode()
                )
                for identifier in sorted(region_ids):
                    channel = ET.Element("channel", {"id": identifier})
                    ET.SubElement(channel, "display-name").text = requested[identifier]["name"]
                    region_guide.write(ET.tostring(channel, encoding="utf-8") + b"\n")
                for _, elem in ET.iterparse(src_guide, events=("end",)):
                    if elem.tag == "programme":
                        if elem.attrib.get("channel") in region_ids:
                            region_guide.write(ET.tostring(elem, encoding="utf-8") + b"\n")
                        elem.clear()
                    elif elem.tag == "channel":
                        elem.clear()
                region_guide.write(b"</tv>\n")
            report[f"{region}_sha256"] = file_digest(region_out)
            report[f"{region}_covered"] = len(region_ids)
            os.replace(region_out, destination / f"{region}-guide.xml.gz")
        # Gzip is fully finalized before replacement; last known good survives failures.
        os.replace(output, destination / "guide.xml.gz")
        atomic_write(destination / "coverage.json", json_text(report))
    return report


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--main", type=Path, default=Path("playlist.m3u"))
    parser.add_argument("--indian", type=Path, default=Path("indian/playlist.m3u"))
    parser.add_argument("--eastasia", type=Path, default=Path("eastasia/playlist.m3u"))
    parser.add_argument("--output", type=Path, default=Path(".cache/iptv/project-epg"))
    args = parser.parse_args(argv)
    try:
        report = create(
            {"main": args.main, "indian": args.indian, "eastasia": args.eastasia},
            args.output,
            sources=SOURCES + (TELEWEBION_EPG_SOURCE,),
        )
        print(
            json.dumps(
                {
                    "covered": report["covered"],
                    "channels_with_id": report["channels_with_id"],
                    "playlists": {
                        k: {"covered": v["covered"], "channels_with_id": v["channels_with_id"]}
                        for k, v in report["playlists"].items()
                    },
                },
                ensure_ascii=False,
            )
        )
        return 0
    except (OSError, ValueError, ET.ParseError) as error:
        print(f"Project EPG not updated: {type(error).__name__}: {error}")
        return 1


_XMLTV_PROGRAMME_RE = re.compile(r"<programme\b.*?</programme>", re.DOTALL)
_XMLTV_START_RE = re.compile(r'\bstart="([^"]+)"')
_XMLTV_TIME_FORMATS = (
    "%Y%m%d%H%M%S %z",
    "%Y%m%d%H%M %z",
    "%Y%m%d%H%M%S",
    "%Y%m%d%H%M",
)


def _xmltv_utc_day(value: str) -> str | None:
    text = value.strip()
    parsed = None
    for fmt in _XMLTV_TIME_FORMATS:
        try:
            parsed = datetime.strptime(text, fmt)
            break
        except ValueError:
            continue
    if parsed is None:
        try:
            return datetime.strptime(text[:8], "%Y%m%d").date().isoformat()
        except ValueError:
            return None
    if parsed.tzinfo is None:
        parsed = parsed.replace(tzinfo=timezone.utc)
    return parsed.astimezone(timezone.utc).date().isoformat()


def split_xmltv_by_day(text: str) -> dict[str, str]:
    """Split one complete XMLTV document into per-day documents.

    Programmes are bucketed by the UTC calendar day of their ``start``
    attribute; programmes whose start cannot be parsed are included in every
    day file so clients never lose them. Each day document reuses the source
    header (declaration, ``<tv>`` attributes and all ``<channel>`` elements)
    verbatim, so day files parse exactly like the full guide.
    """
    head, separator, _rest = text.partition("<programme")
    if not separator:
        return {}
    buckets: dict[str, list[str]] = {}
    undated: list[str] = []
    for match in _XMLTV_PROGRAMME_RE.finditer(text):
        fragment = match.group(0)
        start_match = _XMLTV_START_RE.search(fragment, 0, 512)
        day = _xmltv_utc_day(start_match.group(1)) if start_match else None
        if day is None:
            undated.append(fragment)
        else:
            buckets.setdefault(day, []).append(fragment)
    if not buckets:
        return {}
    days = {}
    for day in sorted(buckets):
        days[day] = head + "\n".join([*buckets[day], *undated]) + "\n</tv>\n"
    return days


if __name__ == "__main__":
    raise SystemExit(main())
