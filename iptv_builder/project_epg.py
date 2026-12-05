"""Create a bounded XMLTV guide for published playlists, without inventing schedules.

Sources are public third-party guides; only exact or resolution-only feed IDs
are matched. The output goes to the Actions cache/Pages, never to Git history.
"""

import argparse
import gzip
import hashlib
import json
import os
import tempfile
import xml.etree.ElementTree as ET
import zlib
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta, timezone
from pathlib import Path
from urllib.request import Request, urlopen

from .epg import _XMLReader, xmltv_time
from .m3u import parse, stable_id
from .storage import atomic_write, json_text, read_json

SOURCES = (
    "https://raw.githubusercontent.com/SandObserver/live-tv-guide/main/output/iranintl.xml",
    "https://raw.githubusercontent.com/Samhouston010/sepehr-irib-epg/main/sepehr.xml.gz",
    "https://raw.githubusercontent.com/Samhouston010/persiana-tv-epg/main/persiana.xml.gz",
    "https://fehmi.github.io/world-epg/guide.xml.gz",
    "https://raw.githubusercontent.com/TurboSpeedAlmighty/EPG/guides/us.xml.gz",
    "https://raw.githubusercontent.com/TurboSpeedAlmighty/EPG/guides/mx.xml.gz",
    "https://raw.githubusercontent.com/mosesmrima/tv-epg/data/guide.xml.gz",
    "https://raw.githubusercontent.com/marker718/iptv-guide/guide/guide.xml.gz",
    "https://agpulkit95.github.io/ccgtv-epg/guide_in.xml.gz",
    # Lower-priority gap-fillers: existing verified channels keep their source.
    "https://raw.githubusercontent.com/Kaimandura/epg-de/main/epg/de.xml.gz",
    "https://raw.githubusercontent.com/Kaimandura/epg-de/main/epg/usa.xml.gz",
    "https://raw.githubusercontent.com/Kaimandura/epg-de/main/epg/usa-fast.xml.gz",
    "https://raw.githubusercontent.com/Kaimandura/epg-de/main/epg/usa-local.xml.gz",
    "https://raw.githubusercontent.com/wizakorhd/iptv/main/guide.xml.gz",
    "https://raw.githubusercontent.com/kozmali/sk-cz-epg/main/epg.xml.gz",
    "https://raw.githubusercontent.com/acidjesuz/epg-pl-pjm4h/main/pl_guide.xml.gz",
    "https://raw.githubusercontent.com/Brock92/ITVX-EPG/main/guide.xml.gz",
    "https://raw.githubusercontent.com/masonkarle/iptv/guide/guide.xml.gz",
    "https://raw.githubusercontent.com/hadjiboyhmc-bit/my-tv/playlists/guides/guide.xml.gz",
)
MAX_DOWNLOAD = 64 * 1024 * 1024
MAX_EXPANDED = 512 * 1024 * 1024
MAX_PROGRAMMES = 2000000
MAX_OUTPUT = 256 * 1024 * 1024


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
                output_id, {"name": channel.name, "keys": set(), "exact": set()}
            )
            item["keys"].add(stable_id(output_id))
            item["exact"].add(output_id.casefold())
            if channel.channel_id:
                item["keys"].add(stable_id(channel.channel_id))
                item["exact"].add(channel.channel_id.casefold())
    return found, groups, counts


def download(url, path):
    request = Request(url, headers={"User-Agent": "IPTV-Project-EPG/1.0"})
    total = 0
    with urlopen(request, timeout=25) as response, path.open("wb") as output:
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


def create(paths, destination, sources=SOURCES, now=None, fetch=download):
    """Publish only after complete validation, retaining previous output on failure."""
    now = now or datetime.now(timezone.utc)
    destination.mkdir(parents=True, exist_ok=True)
    requested, groups, counts = targets(paths)
    if not groups.get("main") or not requested:
        raise ValueError("Main playlist missing, empty or has no usable tvg-id")
    reverse = {}
    for output_id, item in requested.items():
        for key in item["keys"]:
            reverse.setdefault(key, set()).add(output_id)
    selected, source_results = set(), []
    with tempfile.TemporaryDirectory(prefix="epg-", dir=destination) as temp:
        temp = Path(temp)
        fragments = temp / "programmes.xml"
        with fragments.open("wb") as fragment:
            parallel = fetch is download and len(sources) > 1
            pool = ThreadPoolExecutor(max_workers=6) if parallel else None
            futures = (
                {
                    idx: pool.submit(fetch, src_url, temp / f"source-{idx}")
                    for idx, src_url in enumerate(sources)
                }
                if pool
                else {}
            )
            try:
                for index, url in enumerate(sources):
                    path = temp / f"source-{index}"
                    mark = fragment.tell()
                    try:
                        if pool:
                            futures[index].result()
                        else:
                            fetch(url, path)
                        declared, choices = set(), {}
                        count = 0
                        for element in xml_events(path):
                            if element.tag == "channel":
                                declared.add(element.get("id", ""))
                            else:
                                count += 1
                                if count > MAX_PROGRAMMES:
                                    raise ValueError("Too many programmes")
                                identifier = element.get("channel", "")
                                window = programme_time(element, now)
                                if (
                                    identifier in declared
                                    and window
                                    and window[1] > now
                                    and window[0] <= now + timedelta(hours=24)
                                ):
                                    for target in (
                                        reverse.get(stable_id(identifier), set()) - selected
                                    ):
                                        rank = (
                                            identifier.casefold() not in requested[target]["exact"],
                                            identifier,
                                        )
                                        if target not in choices or rank < choices[target][0]:
                                            choices[target] = (rank, identifier)
                        live = set(choices)
                        written = 0
                        if live:
                            # A complete first pass is required before any source data is accepted.
                            source_file = temp / f"accepted-{index}"
                            with source_file.open("wb") as output:
                                for element in xml_events(path):
                                    if element.tag != "programme" or not programme_time(
                                        element, now
                                    ):
                                        continue
                                    identifier = element.get("channel", "")
                                    if identifier not in declared:
                                        continue
                                    for target in sorted(
                                        reverse.get(stable_id(identifier), set()) & live
                                    ):
                                        if choices[target][1] != identifier:
                                            continue
                                        element.set("channel", target)
                                        body = ET.tostring(element, encoding="utf-8") + b"\n"
                                        if fragment.tell() + output.tell() + len(body) > MAX_OUTPUT:
                                            raise ValueError("Guide output exceeds limit")
                                        output.write(body)
                                        written += 1
                            with source_file.open("rb") as accepted:
                                while chunk := accepted.read(65536):
                                    fragment.write(chunk)
                            source_file.unlink(missing_ok=True)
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
            finally:
                if pool:
                    pool.shutdown(wait=True)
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
            "matching": "exact channel id or resolution-only feed variant; no fuzzy name matching",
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
        # Gzip is fully finalized before replacement; last known good survives failures.
        os.replace(output, destination / "guide.xml.gz")
        atomic_write(destination / "coverage.json", json_text(report))
    return report


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--main", type=Path, default=Path("playlist.m3u"))
    parser.add_argument("--indian", type=Path, default=Path("indian/playlist.m3u"))
    parser.add_argument("--output", type=Path, default=Path(".cache/iptv/project-epg"))
    args = parser.parse_args(argv)
    try:
        report = create({"main": args.main, "indian": args.indian}, args.output)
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


if __name__ == "__main__":
    raise SystemExit(main())
