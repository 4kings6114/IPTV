"""Network-free category migration; never claims fresh health checks."""

import re
from collections import Counter
from datetime import datetime, timezone
from pathlib import Path

from .catalog import ORDER, SPLIT, normalize_group
from .icons import migrate_fallback_logo
from .m3u import Channel, parse, render_m3u, valid_source
from .privacy import public_data, sanitize_playlist
from .publication import archive_release, category_changes, verify_files
from .storage import build_lock, compact_json_text, publish_files, read_json


def _migrate_header(match):
    channel = Channel((match.group(0),), "")
    group = normalize_group(channel.group)
    if group != channel.group:
        channel = channel.with_group(group)
    return migrate_fallback_logo(channel).ext[0]


def _channel_m3u(channel):
    return "\n".join((*channel.ext, channel.url)) + "\n"


def _sync_report(report, channels, outputs):
    """Keep publication-facing counts/catalogue aligned without claiming new checks."""
    if not isinstance(report, dict):
        return
    previous_count = report.get("channels")
    try:
        previous_count = int(previous_count)
    except (TypeError, ValueError):
        previous_count = len(channels)

    by_identity = {channel.identity: channel for channel in channels}
    old_catalog = report.get("channel_catalog")
    old_rows = {}
    if isinstance(old_catalog, list):
        for row in old_catalog:
            if isinstance(row, dict) and isinstance(row.get("identity"), str):
                old_rows.setdefault(row["identity"], row)
    catalog = []
    for channel in channels:
        row = dict(old_rows.get(channel.identity, {}))
        row.update(
            {
                "identity": channel.identity,
                "name": channel.name,
                "group": channel.group,
            }
        )
        if "url" in row:
            row["url"] = channel.url
        if "logo" in row:
            row["logo"] = channel.attrs.get("tvg-logo", "")
        if "language" in row:
            row["language"] = row.get("language") or channel.attrs.get("tvg-language", "")
        else:
            row["language"] = channel.attrs.get("tvg-language", "")
        row.setdefault("status", "unchecked")
        catalog.append(row)
    report["channel_catalog"] = catalog
    report["channels"] = len(channels)
    counts = Counter(channel.group for channel in channels)
    report["groups"] = {group: counts[group] for group in (*ORDER, *sorted(set(counts) - set(ORDER))) if counts[group]}

    editor = report.get("editor")
    editor_rows = editor.get("channels") if isinstance(editor, dict) else None
    if isinstance(editor_rows, list):
        safe_rows = []
        for row in editor_rows:
            if not isinstance(row, dict):
                continue
            identity = row.get("identity")
            channel = by_identity.get(identity) if isinstance(identity, str) else None
            if channel is None:
                parsed = parse(row.get("m3u", "")) if isinstance(row.get("m3u"), str) else []
                channel = by_identity.get(parsed[0].identity) if len(parsed) == 1 else None
            if channel is None:
                continue
            row["identity"] = channel.identity
            row["name"] = channel.name
            row["group"] = channel.group
            row["m3u"] = _channel_m3u(channel)
            safe_rows.append(row)
        editor["channels"] = safe_rows

    personalization = report.get("personalization")
    if isinstance(personalization, dict):
        if "favorites.m3u" in outputs and "favorites" in personalization:
            personalization["favorites"] = len(parse(outputs["favorites.m3u"]))
        profiles = personalization.get("profiles")
        if isinstance(profiles, dict):
            for item in profiles.values():
                if not isinstance(item, dict):
                    continue
                filename = item.get("file")
                if isinstance(filename, str) and filename in outputs:
                    item["channels"] = len(parse(outputs[filename]))

    alternatives = report.get("alternatives")
    if isinstance(alternatives, dict) and "playlist-alternatives.m3u" in outputs:
        alternative_counts = Counter(
            channel.identity for channel in parse(outputs["playlist-alternatives.m3u"])
        )
        alternatives["channels_with_alternative"] = sum(
            count > 1 for count in alternative_counts.values()
        )
        alternatives["entries"] = sum(alternative_counts.values())

    epg = report.get("epg")
    if isinstance(epg, dict) and epg.get("enabled"):
        epg.setdefault("as_of_channels", previous_count)
        epg["stale"] = True
    report["publication_refresh"] = {
        "mode": "quick",
        "health_rechecked": False,
        "previous_report_channels": previous_count,
        "published_channels": len(channels),
    }


def _quick_stats(previous_text, channels):
    counts = Counter(channel.group for channel in channels)
    known = [group for group in ORDER if counts[group]]
    extra = sorted(set(counts) - set(known))
    group_lines = [f"  {group}: {counts[group]}" for group in (*known, *extra)]
    note = (
        "Quick refresh updated the published playlist offline; health, EPG, availability, "
        "and change figures are from the last full build (not rechecked)."
    )
    lines = previous_text.splitlines()
    updated = []
    for line in lines:
        if line == note or line.startswith("  "):
            continue
        if line.startswith("OK:"):
            line = f"OK: {len(channels)} channels"
        elif line.startswith("EPG:"):
            line = "Last full-build " + line
        updated.append(line)
    if not updated:
        updated = [f"OK: {len(channels)} channels"]
    published_index = next(
        (index for index, line in enumerate(updated) if line.startswith("Published:")),
        len(updated),
    )
    updated[published_index:published_index] = [note, *group_lines]
    return "\n".join(updated) + "\n"


def _seed_report(root, channels):
    """Build honest quick-mode metadata when a separate catalogue has no JSON report."""
    stats_path = root / "build_stats.txt"
    stats = stats_path.read_text(encoding="utf-8") if stats_path.is_file() else ""
    generated = re.search(r"(?m)^Published:\s*(.+)$", stats)
    channel_count = re.search(r"(?m)^OK:\s*(\d+)\s+channels", stats)
    epg_match = re.search(
        r"(?m)^EPG:\s*(\d+)/(\d+)\s+covered\b.*?Missing:\s*(\d+).*?Rewritten IDs:\s*(\d+)",
        stats,
    )
    epg = {"enabled": False}
    if epg_match:
        epg = {
            "enabled": True,
            "covered": int(epg_match[1]),
            "missing": int(epg_match[3]),
            "as_of_channels": int(epg_match[2]),
            "rewritten_ids": int(epg_match[4]),
            "stale": True,
        }
    return {
        "schema_version": 1,
        "generated_at": generated.group(1).strip() if generated else "",
        "channels": int(channel_count[1]) if channel_count else len(channels),
        "groups": dict(Counter(channel.group for channel in channels)),
        "channel_catalog": [
            {
                "identity": channel.identity,
                "name": channel.name,
                "group": channel.group,
                "url": channel.url,
                "language": channel.attrs.get("tvg-language", ""),
                "status": "unchecked",
                "epg": "unchecked",
            }
            for channel in channels
        ],
        "epg": epg,
        "personalization": {"managed_files": []},
    }


def refresh(
    root: Path,
    dry_run: bool = False,
    *,
    split_map: dict[str, set[str]] | None = None,
    protected_inputs: tuple[str, ...] = (),
    ensure_outputs: tuple[str, ...] = (),
) -> dict:
    """Normalize published category labels without running network checks.

    Isolated catalogues can reuse this operation without generating the main
    playlist's regional splits or touching their local source M3Us.
    """
    with build_lock(root):
        source_text = (root / "playlist.m3u").read_text(encoding="utf-8")
        source_channels = parse(source_text)
        original = sanitize_playlist(source_text)
        if not valid_source(original):
            raise ValueError("Quick mode requires a valid last-known-good playlist")
        previous = parse(original)
        outputs = {}
        excluded = {"manual.m3u", "playlist-backup.m3u", *protected_inputs}
        for path in root.glob("*.m3u"):
            if path.name in excluded:
                continue
            text = path.read_text(encoding="utf-8")
            first_line = next((line for line in text.lstrip("\ufeff").splitlines() if line.strip()), "")
            if not first_line.upper().startswith("#EXTM3U"):
                continue
            outputs[path.name] = re.sub(
                r"^#EXTINF:[^\r\n]*",
                _migrate_header,
                sanitize_playlist(text),
                flags=re.MULTILINE,
            )
        channels = parse(outputs["playlist.m3u"])
        # Keep the exact existing EPG header; no network or health-history mutation.
        header = original.splitlines()[0]
        for name, groups in (SPLIT if split_map is None else split_map).items():
            text = render_m3u([channel for channel in channels if channel.group in groups])
            outputs[name] = header + "\n" + text.partition("\n")[2]

        for name in ensure_outputs:
            if Path(name).name != name or not name.endswith(".m3u"):
                raise ValueError("Quick mode received an unsafe output filename")
            outputs.setdefault(name, header + "\n")

        def migrate(value):
            if isinstance(value, str):
                return normalize_group(value)
            if isinstance(value, list):
                return [migrate(item) for item in value]
            if isinstance(value, dict):
                result = {}
                for key, item in value.items():
                    key = normalize_group(key)
                    item = migrate(item)
                    if key in result and isinstance(item, int) and isinstance(result[key], int):
                        result[key] += item
                    else:
                        result[key] = item
                return result
            return value

        full_report = read_json(root / "build_report.json")
        summary = read_json(root / "build_summary.json")
        full_report = migrate(full_report) if isinstance(full_report, dict) else {}
        summary = migrate(summary) if isinstance(summary, dict) else {}
        if not full_report and summary:
            # Older output directories may only have the compact summary.
            full_report = migrate(summary)
        elif not full_report:
            full_report = _seed_report(root, source_channels)
        if not summary:
            from .reporting import summary_report

            summary = summary_report(full_report)
        _sync_report(full_report, channels, outputs)
        _sync_report(summary, channels, outputs)
        for report in (summary, full_report):
            personalization = report.get("personalization")
            if not isinstance(personalization, dict):
                personalization = {}
                report["personalization"] = personalization
            personalization.setdefault("managed_files", [])
        stats_path = root / "build_stats.txt"
        old_stats = stats_path.read_text(encoding="utf-8") if stats_path.is_file() else ""
        outputs["build_stats.txt"] = _quick_stats(old_stats, channels)
        # Do not let a cached full report leak credentials in ordinary URL fields.
        # Editor M3U strings have already been rebuilt from public playlist entries.
        outputs["build_summary.json"] = compact_json_text(public_data(summary))
        outputs["build_report.json"] = compact_json_text(public_data(full_report))
        verify_files(outputs)
        runtime = {
            "mode": "quick",
            "health_rechecked": False,
            "generated_at": datetime.now(timezone.utc).isoformat(),
            "category_changes": category_changes(previous, channels),
            "channels": len(channels),
            "status": "dry_run" if dry_run else "published",
        }
        if not dry_run:
            runtime["changed_files"] = publish_files(root, outputs)
            archive_release(root)
            publish_files(root / ".cache/iptv", {"last_run.json": compact_json_text(runtime)})
        return runtime
