"""Optional, non-destructive public export formats for already published M3U files.

Every exporter filters strictly through privacy.exportable_channel so private
URLs, tokens, credentials or DRM license directives are never written.
"""

import argparse
import csv
import io
import json
import re
import xml.etree.ElementTree as ET
from collections import defaultdict
from dataclasses import replace
from pathlib import Path
from urllib.parse import parse_qsl, urlencode, urlsplit

from .catalog import ENGLISH_GROUPS, normalize_group
from .m3u import Channel, attributes, parse, render_m3u, res_of, validate_output
from .privacy import exportable_channel, sensitive_url
from .storage import atomic_write, json_text, read_json

_VLC_HEADER_MAP = {
    "http-user-agent": "User-Agent",
    "http-referrer": "Referer",
    "http-origin": "Origin",
}
_SAFE_PIPE_KEYS = {
    "user-agent": "User-Agent",
    "referer": "Referer",
    "origin": "Origin",
}
_CSV_FORMULA_PREFIX = ("=", "+", "-", "@", "\t", "\r")
_CSV_COLUMNS = (
    "name",
    "tvg_id",
    "group",
    "country",
    "language",
    "resolution",
    "bitrate",
    "protocol",
    "drm",
    "vod",
    "epg",
    "logo",
    "url",
)


def _clean_text(value: str) -> str:
    return " ".join(str(value).replace("\x00", "").split())


def _safe_logo(url: str, *, https_only: bool = False) -> str:
    if not url or sensitive_url(url):
        return ""
    try:
        parsed = urlsplit(url)
    except ValueError:
        return ""
    if parsed.username is not None or parsed.password is not None:
        return ""
    scheme = parsed.scheme.lower()
    if https_only:
        if scheme != "https" or parsed.query or parsed.fragment:
            return ""
    elif scheme not in {"http", "https"}:
        return ""
    return url if parsed.hostname else ""


def _safe_csv_cell(value: object) -> str:
    if isinstance(value, bool):
        return "true" if value else "false"
    text = str(value).replace("\r", " ").replace("\n", " ").replace("\x00", "")
    if text.startswith(_CSV_FORMULA_PREFIX):
        return "'" + text
    return text


def _safe_guides(text: str) -> tuple[str, ...]:
    header = next(iter(text.splitlines()), "")
    return tuple(
        url
        for url in attributes(header).get("url-tvg", "").split(",")
        if url and not sensitive_url(url)
    )


def _exportable_channels(text: str) -> list[Channel]:
    channels = [item for item in parse(text) if exportable_channel(item)]
    if not channels:
        raise ValueError("Input playlist has no exportable channels")
    return channels


def _catalog_index(catalog_rows: list[dict] | None) -> dict[str, dict]:
    index: dict[str, dict] = {}
    for row in catalog_rows or ():
        if isinstance(row, dict) and isinstance(row.get("identity"), str):
            index.setdefault(row["identity"], row)
    return index


def _channel_records(
    channels: list[Channel], catalog_rows: list[dict] | None = None
) -> list[dict]:
    meta_by_id = _catalog_index(catalog_rows)
    records = []
    for item in channels:
        if not exportable_channel(item):
            continue
        meta = meta_by_id.get(item.identity, {})
        resolution = meta.get("resolution")
        if type(resolution) is not int or resolution < 0:
            resolution = res_of(item.name)
        bitrate = meta.get("bitrate")
        if type(bitrate) is not int or bitrate < 0:
            bitrate = 0
        protocol = meta.get("protocol") if isinstance(meta.get("protocol"), str) else ""
        drm = bool(meta.get("drm", False))
        vod = bool(meta.get("vod", False))
        epg = meta.get("epg") if isinstance(meta.get("epg"), str) else ""
        headers = {
            _SAFE_PIPE_KEYS[k]: v for k, v in sorted(item.headers.items()) if k in _SAFE_PIPE_KEYS
        }
        records.append(
            {
                "identity": item.identity,
                "tvg_id": item.attrs.get("tvg-id", ""),
                "name": item.name,
                "group": item.group,
                "country": item.attrs.get("tvg-country", "") or str(meta.get("country", "")),
                "language": item.attrs.get("tvg-language", "") or str(meta.get("language", "")),
                "logo": _safe_logo(item.attrs.get("tvg-logo", "")),
                "url": item.request_url,
                "headers": headers,
                "resolution": resolution,
                "bitrate": bitrate,
                "protocol": protocol,
                "drm": drm,
                "vod": vod,
                "epg": epg,
            }
        )
    if not records:
        raise ValueError("Input playlist has no exportable channels")
    return records


def to_m3u8(text: str) -> tuple[str, int]:
    """Produce a UTF-8 .m3u8 playlist containing only exportable channels."""
    channels = _exportable_channels(text)
    rendered = render_m3u(channels, _safe_guides(text))
    validate_output(rendered, len(channels))
    return rendered, len(channels)


def to_english_groups_m3u(text: str) -> tuple[str, int]:
    """Produce a public M3U with LTR English group-title labels for Smart TVs."""
    channels = [
        item.with_group(ENGLISH_GROUPS.get(normalize_group(item.group), item.group))
        for item in _exportable_channels(text)
    ]
    rendered = render_m3u(channels, _safe_guides(text))
    validate_output(rendered, len(channels))
    return rendered, len(channels)


def to_pipe_m3u(text: str) -> tuple[str, int]:
    """Translate #EXTVLCOPT HTTP header directives into URL|Header=Value syntax."""
    channels = _exportable_channels(text)
    converted = []
    for item in channels:
        pipe_headers: dict[str, str] = {}
        kept_ext = [item.ext[0]]
        for line in item.ext[1:]:
            if line.upper().startswith("#EXTVLCOPT:"):
                key, _, value = line.split(":", 1)[1].partition("=")
                mapped = _VLC_HEADER_MAP.get(key.strip().lower())
                if mapped and value and not any(ch in value for ch in "\r\n"):
                    pipe_headers[mapped] = value
                    continue
            kept_ext.append(line)
        base_url = item.request_url
        if "|" in item.url:
            for key, value in parse_qsl(item.url.split("|", 1)[1], keep_blank_values=False):
                canonical = _SAFE_PIPE_KEYS.get(key.lower(), key)
                pipe_headers[canonical] = value
        new_url = f"{base_url}|{urlencode(pipe_headers)}" if pipe_headers else base_url
        updated = replace(item, ext=tuple(kept_ext), url=new_url)
        if not exportable_channel(updated):
            continue
        converted.append(updated)
    if not converted:
        raise ValueError("Input playlist has no exportable channels")
    rendered = render_m3u(converted, _safe_guides(text))
    validate_output(rendered, len(converted))
    return rendered, len(converted)


def to_channels_json(
    channels: list[Channel],
    catalog_rows: list[dict] | None = None,
    generated_at: str = "",
) -> tuple[str, int]:
    """Build a compact, public JSON channel catalog."""
    records = _channel_records(channels, catalog_rows)
    payload = {
        "schema_version": 1,
        "generated_at": generated_at,
        "count": len(records),
        "channels": records,
    }
    return json.dumps(payload, ensure_ascii=False, separators=(",", ":")) + "\n", len(records)


def to_channels_csv(
    channels: list[Channel], catalog_rows: list[dict] | None = None
) -> tuple[str, int]:
    """Build a spreadsheet-safe UTF-8 (BOM) CSV channel table."""
    records = _channel_records(channels, catalog_rows)
    buffer = io.StringIO()
    buffer.write("\ufeff")
    writer = csv.writer(buffer, lineterminator="\n")
    writer.writerow(_CSV_COLUMNS)
    for row in records:
        writer.writerow([_safe_csv_cell(row[col]) for col in _CSV_COLUMNS])
    return buffer.getvalue(), len(records)


def to_xspf(channels: list[Channel], title: str = "IPTV Playlist") -> tuple[str, int]:
    """Build an XSPF 1.0 XML playlist (for VLC, PotPlayer, etc.)."""
    exportable = [item for item in channels if exportable_channel(item)]
    if not exportable:
        raise ValueError("Input playlist has no exportable channels")
    root = ET.Element("playlist", {"version": "1", "xmlns": "http://xspf.org/ns/0/"})
    ET.SubElement(root, "title").text = _clean_text(title)
    track_list = ET.SubElement(root, "trackList")
    for item in exportable:
        track = ET.SubElement(track_list, "track")
        ET.SubElement(track, "title").text = _clean_text(item.name)
        ET.SubElement(track, "location").text = item.request_url
        if item.group:
            ET.SubElement(track, "album").text = _clean_text(item.group)
        logo = _safe_logo(item.attrs.get("tvg-logo", ""), https_only=True)
        if logo:
            ET.SubElement(track, "image").text = logo
        notes = [
            part
            for part in (
                item.attrs.get("tvg-id", ""),
                item.attrs.get("tvg-country", ""),
                item.attrs.get("tvg-language", ""),
            )
            if part
        ]
        if notes:
            ET.SubElement(track, "annotation").text = " | ".join(_clean_text(n) for n in notes)
    body = ET.tostring(root, encoding="unicode", xml_declaration=True)
    return body + "\n", len(exportable)


def to_tvbox_txt(channels: list[Channel]) -> tuple[str, int]:
    """Build a grouped #genre# text playlist (TVBox / simple Android TV clients)."""
    exportable = [item for item in channels if exportable_channel(item)]
    if not exportable:
        raise ValueError("Input playlist has no exportable channels")
    groups: dict[str, list[Channel]] = defaultdict(list)
    for item in exportable:
        label = _clean_text(item.group or "سایر").replace(",", " ")
        groups[label].append(item)
    lines: list[str] = []
    for label, items in groups.items():
        if lines:
            lines.append("")
        lines.append(f"{label},#genre#")
        for item in items:
            safe_name = _clean_text(item.name).replace(",", " ")
            lines.append(f"{safe_name},{item.request_url}")
    return "\n".join(lines) + "\n", len(exportable)


def _write_new(source: Path, destination: Path, content: str) -> None:
    if (
        source.resolve() == destination.resolve()
        or destination.exists()
        or destination.is_symlink()
    ):
        raise ValueError(f"Output must be a new path distinct from the input: {destination.name}")
    atomic_write(destination, content)


def _safe_attr(value: str) -> str:
    return (value or "").replace('"', "'").replace("\r", " ").replace("\n", " ").strip()


def to_dvr_m3u(channels: list[Channel], *, epg_url: str = "epg/guide.xml.gz") -> tuple[str, int]:
    """Render an M3U with channel-id/tvg-chno/tvc-guide-stationid for Jellyfin/Plex/Emby/DVR."""
    lines = [f'#EXTM3U x-tvg-url="{_safe_attr(epg_url)}" url-tvg="{_safe_attr(epg_url)}"\n']
    count = 0
    for ch in channels:
        if not exportable_channel(ch) or sensitive_url(ch.request_url):
            continue
        count += 1
        chno = _safe_attr(ch.attrs.get("tvg-chno") or str(count))
        tvg_id = _safe_attr(ch.attrs.get("tvg-id", "") or ch.identity)
        tvg_name = _safe_attr(ch.attrs.get("tvg-name", "") or ch.name)
        logo = _safe_attr(ch.attrs.get("tvg-logo", ""))
        group = _safe_attr(ch.group)
        parts = [
            f'channel-id="{tvg_id}"',
            f'channel-number="{chno}"',
            f'tvg-chno="{chno}"',
            f'tvg-id="{tvg_id}"',
            f'tvg-name="{tvg_name}"',
            f'tvc-guide-stationid="{tvg_id}"',
        ]
        if logo and not sensitive_url(logo):
            parts.append(f'tvg-logo="{logo}"')
        if group:
            parts.append(f'group-title="{group}"')
        lines.append(f"#EXTINF:-1 {' '.join(parts)},{ch.name}\n{ch.url}\n")
    return "".join(lines), count


_URL_HD_PATH_RE = re.compile(
    r"(?:^|[/_.-])(?:(?:2160|1440|1080|720)(?:50|60)?p|uhd|4k)(?:$|[/_.-])", re.I
)


def _is_hd_channel(ch: Channel, meta_resolution: int = 0) -> bool:
    if meta_resolution >= 720 or res_of(ch.name) >= 720:
        return True
    path = urlsplit(ch.request_url).path
    return bool(path and _URL_HD_PATH_RE.search(path))


def _guide_sort_key(row: dict) -> tuple[int, int, str]:
    num = str(row.get("GuideNumber", ""))
    if num.isdigit():
        return (0, int(num), row.get("GuideName", ""))
    return (1, 0, num)


def to_lineup_json(
    channels: list[Channel], catalog_rows: list[dict] | None = None
) -> tuple[str, int]:
    """Render an HDHomeRun-style lineup.json sorted numerically by GuideNumber."""
    res_by_id: dict[str, int] = {}
    for row in catalog_rows or ():
        if not isinstance(row, dict):
            continue
        ident = row.get("identity")
        res = row.get("resolution")
        if isinstance(ident, str) and type(res) is int and res > 0:
            res_by_id[ident] = res
    rows = []
    for ch in channels:
        if not exportable_channel(ch) or sensitive_url(ch.request_url):
            continue
        chno = ch.attrs.get("tvg-chno") or str(len(rows) + 1)
        rows.append(
            {
                "GuideNumber": str(chno),
                "GuideName": ch.name,
                "URL": ch.url,
                "HD": 1 if _is_hd_channel(ch, res_by_id.get(ch.identity, 0)) else 0,
                "Favorite": 1 if str(chno).isdigit() and 1 <= int(chno) < 100 else 0,
                "Tags": [ch.group] if ch.group else [],
                "TvgId": ch.attrs.get("tvg-id", ""),
            }
        )
    rows.sort(key=_guide_sort_key)
    return json.dumps(rows, ensure_ascii=False, separators=(",", ":")) + "\n", len(rows)


def export_all(
    source: Path,
    directory: Path,
    *,
    prefix: str = "",
    catalog_rows: list[dict] | None = None,
    generated_at: str = "",
    title: str = "IPTV Playlist",
) -> dict[str, int]:
    """Write all optional public formats next to `directory` and return entry counts."""
    if source.is_symlink() or not source.is_file():
        raise ValueError("Source playlist must be a regular file")
    text = source.read_text(encoding="utf-8-sig")
    channels = _exportable_channels(text)
    directory.mkdir(parents=True, exist_ok=True)
    epg_ref = "indian/guide.xml.gz" if prefix == "indian/" else "epg/guide.xml.gz"
    builders = (
        ("playlist.m3u8", lambda: to_m3u8(text)),
        ("playlist-en-groups.m3u", lambda: to_english_groups_m3u(text)),
        ("playlist-pipe.m3u", lambda: to_pipe_m3u(text)),
        ("channels.json", lambda: to_channels_json(channels, catalog_rows, generated_at)),
        ("channels.csv", lambda: to_channels_csv(channels, catalog_rows)),
        ("playlist.xspf", lambda: to_xspf(channels, title=title)),
        ("playlist-tvbox.txt", lambda: to_tvbox_txt(channels)),
        ("playlist-dvr.m3u", lambda: to_dvr_m3u(channels, epg_url=epg_ref)),
        ("lineup.json", lambda: to_lineup_json(channels, catalog_rows)),
    )
    written: dict[str, int] = {}
    for filename, build in builders:
        content, count = build()
        _write_new(source, directory / filename, content)
        written[f"{prefix}{filename}"] = count
    return written


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("--output-dir", type=Path, required=True)
    parser.add_argument("--report", type=Path, default=None)
    parser.add_argument("--title", default="IPTV Playlist")
    args = parser.parse_args(argv)
    try:
        report_data = read_json(args.report) if args.report else {}
        summary = export_all(
            args.source,
            args.output_dir,
            catalog_rows=report_data.get("channel_catalog"),
            generated_at=str(report_data.get("generated_at", "")),
            title=args.title,
        )
        print(json_text(summary))
        return 0
    except (OSError, UnicodeError, ValueError) as error:
        print(f"Format export failed: {type(error).__name__}: {error}")
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
